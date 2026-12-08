#include "elf_loader.h"
#include "bionic_shim.h"

#include <errno.h>
#include <libkern/OSCacheControl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

//elf64 definitions (macos does not provide <elf.h>)
#define EI_NIDENT 16
#define ELFCLASS64 2
#define ELFDATA2LSB 1
#define ET_DYN 3
#define EM_AARCH64 183

#define PT_LOAD 1
#define PT_DYNAMIC 2

#define PF_X 1
#define PF_W 2
#define PF_R 4

#define SHT_DYNSYM 11

#define STB_WEAK 2
#define SHN_UNDEF 0

#define DT_NULL 0
#define DT_NEEDED 1
#define DT_PLTRELSZ 2
#define DT_HASH 4
#define DT_STRTAB 5
#define DT_SYMTAB 6
#define DT_RELA 7
#define DT_RELASZ 8
#define DT_INIT 12
#define DT_JMPREL 23
#define DT_INIT_ARRAY 25
#define DT_INIT_ARRAYSZ 27
#define DT_RELR 36
#define DT_RELRSZ 35
#define DT_GNU_HASH 0x6ffffef5U
#define DT_ANDROID_REL 0x6000000fU
#define DT_ANDROID_RELSZ 0x60000010U
#define DT_ANDROID_RELA 0x60000011U
#define DT_ANDROID_RELASZ 0x60000012U

#define R_AARCH64_ABS64 257
#define R_AARCH64_GLOB_DAT 1025
#define R_AARCH64_JUMP_SLOT 1026
#define R_AARCH64_RELATIVE 1027
#define R_AARCH64_IRELATIVE 1032

typedef struct {
    unsigned char e_ident[EI_NIDENT];
    uint16_t e_type;
    uint16_t e_machine;
    uint32_t e_version;
    uint64_t e_entry;
    uint64_t e_phoff;
    uint64_t e_shoff;
    uint32_t e_flags;
    uint16_t e_ehsize;
    uint16_t e_phentsize;
    uint16_t e_phnum;
    uint16_t e_shentsize;
    uint16_t e_shnum;
    uint16_t e_shstrndx;
} Elf64_Ehdr;

typedef struct {
    uint32_t p_type;
    uint32_t p_flags;
    uint64_t p_offset;
    uint64_t p_vaddr;
    uint64_t p_paddr;
    uint64_t p_filesz;
    uint64_t p_memsz;
    uint64_t p_align;
} Elf64_Phdr;

typedef struct {
    uint32_t sh_name;
    uint32_t sh_type;
    uint64_t sh_flags;
    uint64_t sh_addr;
    uint64_t sh_offset;
    uint64_t sh_size;
    uint32_t sh_link;
    uint32_t sh_info;
    uint64_t sh_addralign;
    uint64_t sh_entsize;
} Elf64_Shdr;

typedef struct {
    int64_t d_tag;
    uint64_t d_val;
} Elf64_Dyn;

typedef struct {
    uint32_t st_name;
    unsigned char st_info;
    unsigned char st_other;
    uint16_t st_shndx;
    uint64_t st_value;
    uint64_t st_size;
} Elf64_Sym;

typedef struct {
    uint64_t r_offset;
    uint64_t r_info;
    int64_t r_addend;
} Elf64_Rela;

struct ElfModule {
    char *path;
    char *soname;
    uint8_t *base;
    size_t span;
    uintptr_t load_bias;
    const Elf64_Sym *dynsym;
    size_t dynsym_count;
    const char *dynstr;
    Elf64_Phdr *phdrs;
    uint16_t phnum;
    struct ElfModule *next;
};

static pthread_mutex_t g_mod_lock = PTHREAD_MUTEX_INITIALIZER;
static ElfModule *g_modules = NULL;
static int g_resolver_registered = 0;

static const char *path_basename(const char *p) {
    if(p == NULL) {
        return "";
    }
    const char *slash = strrchr(p, '/');
    return slash != NULL ? slash + 1 : p;
}

static int is_android_system_lib(const char *soname) {
    static const char *const sys_libs[] = {
        "libc.so", "libm.so", "libdl.so", "liblog.so", "libandroid.so",
        "libz.so", "libjnigraphics.so", "libOpenSLES.so", "libGLESv1_CM.so",
        "libGLESv2.so", "libGLESv3.so", "libEGL.so", "libvulkan.so",
        "libmediandk.so", "libcamera2ndk.so", "libstdc++.so", NULL
    };
    const char *base = path_basename(soname);
    for(int i = 0; sys_libs[i] != NULL; i++) {
        if(strcmp(base, sys_libs[i]) == 0) {
            return 1;
        }
    }
    return 0;
}

static ElfModule *find_loaded_module(const char *name) {
    const char *base = path_basename(name);
    for(ElfModule *m = g_modules; m != NULL; m = m->next) {
        if(strcmp(m->path, name) == 0 || strcmp(m->soname, base) == 0) {
            return m;
        }
    }
    return NULL;
}

static void *elf_dlopen_bridge(const char *name, int flags) {
    (void)flags;
    if(name == NULL) {
        return NULL;
    }
    pthread_mutex_lock(&g_mod_lock);
    ElfModule *m = find_loaded_module(name);
    pthread_mutex_unlock(&g_mod_lock);
    if(m != NULL) {
        return m;
    }
    char err[256];
    return elf_load(name, NULL, err, sizeof(err));
}

static void *elf_dlsym_bridge(void *handle, const char *name) {
    return elf_lookup_symbol((ElfModule *)handle, name);
}

void *elf_lookup_symbol(ElfModule *mod, const char *name) {
    if(mod == NULL || name == NULL || mod->dynsym == NULL || mod->dynstr == NULL) {
        return NULL;
    }
    for(size_t i = 1; i < mod->dynsym_count; i++) {
        const Elf64_Sym *sym = &mod->dynsym[i];
        if(sym->st_shndx == SHN_UNDEF || sym->st_name == 0) {
            continue;
        }
        const char *sname = mod->dynstr + sym->st_name;
        if(strcmp(sname, name) == 0) {
            return (void *)(mod->load_bias + sym->st_value);
        }
    }
    return NULL;
}

void *elf_lookup_global(const char *name) {
    if(name == NULL) {
        return NULL;
    }
    for(ElfModule *m = g_modules; m != NULL; m = m->next) {
        void *addr = elf_lookup_symbol(m, name);
        if(addr != NULL) {
            return addr;
        }
    }
    return NULL;
}

int elf_collect_java_exports(ElfModule *mod, ElfExport *out, int max_out) {
    if(mod == NULL || out == NULL || max_out < 1 || mod->dynsym == NULL || mod->dynstr == NULL) {
        return 0;
    }
    int count = 0;
    for(size_t i = 1; i < mod->dynsym_count && count < max_out; i++) {
        const Elf64_Sym *sym = &mod->dynsym[i];
        if(sym->st_shndx == SHN_UNDEF || sym->st_name == 0) {
            continue;
        }
        const char *sname = mod->dynstr + sym->st_name;
        if(strncmp(sname, "Java_", 5) == 0) {
            out[count].name = sname;
            out[count].addr = (void *)(mod->load_bias + sym->st_value);
            count++;
        }
    }
    return count;
}

static uint8_t *read_file_bytes(const char *path, size_t *out_size) {
    FILE *fp = fopen(path, "rb");
    if(fp == NULL) {
        return NULL;
    }
    if(fseek(fp, 0, SEEK_END) != 0) {
        fclose(fp);
        return NULL;
    }
    long len = ftell(fp);
    if(len <= 0) {
        fclose(fp);
        return NULL;
    }
    rewind(fp);
    uint8_t *buf = (uint8_t *)malloc((size_t)len);
    if(buf == NULL) {
        fclose(fp);
        return NULL;
    }
    size_t got = fread(buf, 1, (size_t)len, fp);
    fclose(fp);
    if(got != (size_t)len) {
        free(buf);
        return NULL;
    }
    *out_size = (size_t)len;
    return buf;
}

static size_t count_dynsym_from_gnu_hash(const uint32_t *g) {
    if(g == NULL) {
        return 0;
    }
    uint32_t nbuckets = g[0];
    uint32_t symoffset = g[1];
    uint32_t bloom_size = g[2];
    const uint64_t *bloom = (const uint64_t *)(g + 4);
    const uint32_t *buckets = (const uint32_t *)(bloom + bloom_size);
    const uint32_t *chains = buckets + nbuckets;
    uint32_t max_sym = symoffset;
    for(uint32_t i = 0; i < nbuckets; i++) {
        if(buckets[i] > max_sym) {
            max_sym = buckets[i];
        }
    }
    if(max_sym < symoffset) {
        return symoffset;
    }
    while(1) {
        uint32_t h = chains[max_sym - symoffset];
        max_sym++;
        if((h & 1U) != 0) {
            break;
        }
    }
    return (size_t)max_sym;
}

static void apply_one_rela(ElfModule *mod, uint64_t r_offset, uint64_t r_info,
        int64_t r_addend, int do_irelative) {
    uint32_t r_type = (uint32_t)(r_info & 0xFFFFFFFFU);
    uint32_t sym_idx = (uint32_t)(r_info >> 32);
    uint64_t *target = (uint64_t *)(mod->load_bias + r_offset);

    if(do_irelative) {
        if(r_type == R_AARCH64_IRELATIVE) {
            uint64_t (*resolver)(void) = (uint64_t (*)(void))(mod->load_bias + r_addend);
            *target = resolver();
        }
        return;
    }

    switch(r_type) {
        case R_AARCH64_RELATIVE:
            *target = (uint64_t)(mod->load_bias + r_addend);
            break;
        case R_AARCH64_ABS64:
        case R_AARCH64_GLOB_DAT:
        case R_AARCH64_JUMP_SLOT: {
            uintptr_t sym_addr = 0;
            if(sym_idx > 0 && sym_idx < mod->dynsym_count) {
                const Elf64_Sym *sym = &mod->dynsym[sym_idx];
                if(sym->st_shndx != SHN_UNDEF) {
                    sym_addr = mod->load_bias + sym->st_value;
                } else {
                    const char *sname = mod->dynstr + sym->st_name;
                    unsigned char bind = sym->st_info >> 4;
                    if(bind == STB_WEAK) {
                        void *g = elf_lookup_global(sname);
                        sym_addr = (uintptr_t)g;
                    } else {
                        sym_addr = (uintptr_t)bionic_resolve_symbol(sname);
                    }
                }
            }
            *target = (uint64_t)(sym_addr + r_addend);
            break;
        }
        case R_AARCH64_IRELATIVE:
            //deferred until after mprotect
            break;
        default:
            break;
    }
}

static int apply_rela_table(ElfModule *mod, const Elf64_Rela *rela, size_t rela_sz, int do_irelative) {
    if(rela == NULL || rela_sz == 0) {
        return 0;
    }
    size_t count = rela_sz / sizeof(Elf64_Rela);
    for(size_t i = 0; i < count; i++) {
        apply_one_rela(mod, rela[i].r_offset, rela[i].r_info, rela[i].r_addend, do_irelative);
    }
    return 0;
}

static int64_t read_sleb128(const uint8_t **pp, const uint8_t *end) {
    uint64_t result = 0;
    unsigned shift = 0;
    uint8_t byte = 0;
    while(*pp < end) {
        byte = *(*pp)++;
        if(shift < 64) {
            result |= ((uint64_t)(byte & 0x7FU)) << shift;
        }
        shift += 7;
        if((byte & 0x80U) == 0) {
            break;
        }
    }
    if(shift < 64 && (byte & 0x40U) != 0) {
        result |= (~0ULL) << shift;
    }
    return (int64_t)result;
}

static void apply_android_rela_table(ElfModule *mod, const uint8_t *buf, size_t sz, int do_irelative) {
    if(buf == NULL || sz < 4 || memcmp(buf, "APS2", 4) != 0) {
        return;
    }
    const uint8_t *p = buf + 4;
    const uint8_t *end = buf + sz;
    int64_t remaining = read_sleb128(&p, end);
    uint64_t r_offset = (uint64_t)read_sleb128(&p, end);
    uint64_t r_info = 0;
    int64_t r_addend = 0;
    while(remaining > 0 && p < end) {
        int64_t group_size = read_sleb128(&p, end);
        int64_t group_flags = read_sleb128(&p, end);
        int64_t group_delta = (group_flags & 2) != 0 ? read_sleb128(&p, end) : 0;
        if((group_flags & 1) != 0) {
            r_info = (uint64_t)read_sleb128(&p, end);
        }
        if((group_flags & 8) != 0 && (group_flags & 4) != 0) {
            r_addend += read_sleb128(&p, end);
        } else if((group_flags & 8) == 0) {
            r_addend = 0;
        }
        for(int64_t i = 0; i < group_size && p <= end; i++) {
            r_offset += (uint64_t)((group_flags & 2) != 0 ? group_delta : read_sleb128(&p, end));
            if((group_flags & 1) == 0) {
                r_info = (uint64_t)read_sleb128(&p, end);
            }
            if((group_flags & 8) != 0 && (group_flags & 4) == 0) {
                r_addend += read_sleb128(&p, end);
            }
            apply_one_rela(mod, r_offset, r_info, r_addend, do_irelative);
        }
        remaining -= group_size;
    }
}

static void apply_relr_table(ElfModule *mod, const uint64_t *relr, size_t relr_sz) {
    if(relr == NULL || relr_sz == 0) {
        return;
    }
    size_t count = relr_sz / sizeof(uint64_t);
    uint64_t *where = NULL;
    for(size_t i = 0; i < count; i++) {
        uint64_t entry = relr[i];
        if((entry & 1ULL) == 0) {
            where = (uint64_t *)(mod->load_bias + entry);
            *where += (uint64_t)mod->load_bias;
            where++;
        } else {
            for(int b = 1; b < 64; b++) {
                if(entry & (1ULL << b)) {
                    where[b - 1] += (uint64_t)mod->load_bias;
                }
            }
            where += 63;
        }
    }
}

ElfModule *elf_load(const char *so_path, const char *search_dir, char *err_buf, size_t err_size) {
    if(so_path == NULL) {
        snprintf(err_buf, err_size, "Null .so path");
        return NULL;
    }

    pthread_mutex_lock(&g_mod_lock);
    if(!g_resolver_registered) {
        bionic_register_elf_resolver(elf_lookup_global, elf_dlopen_bridge, elf_dlsym_bridge);
        g_resolver_registered = 1;
    }
    ElfModule *existing = find_loaded_module(so_path);
    pthread_mutex_unlock(&g_mod_lock);
    if(existing != NULL) {
        return existing;
    }

    size_t file_size = 0;
    uint8_t *raw = read_file_bytes(so_path, &file_size);
    if(raw == NULL || file_size < sizeof(Elf64_Ehdr)) {
        free(raw);
        snprintf(err_buf, err_size, "Cannot read ELF file: %s", so_path);
        return NULL;
    }

    const Elf64_Ehdr *eh = (const Elf64_Ehdr *)raw;
    if(eh->e_ident[0] != 0x7f || eh->e_ident[1] != 'E' || eh->e_ident[2] != 'L' || eh->e_ident[3] != 'F'
            || eh->e_ident[4] != ELFCLASS64 || eh->e_ident[5] != ELFDATA2LSB
            || eh->e_type != ET_DYN || eh->e_machine != EM_AARCH64) {
        free(raw);
        snprintf(err_buf, err_size, "Not an arm64 ELF64 shared object: %s", so_path);
        return NULL;
    }

    if(eh->e_phoff + (uint64_t)eh->e_phnum * eh->e_phentsize > file_size) {
        free(raw);
        snprintf(err_buf, err_size, "Corrupt ELF program headers: %s", so_path);
        return NULL;
    }

    size_t dynsym_sh_count = 0;
    if(eh->e_shoff > 0 && eh->e_shoff + (uint64_t)eh->e_shnum * eh->e_shentsize <= file_size) {
        for(uint16_t i = 0; i < eh->e_shnum; i++) {
            const Elf64_Shdr *sh = (const Elf64_Shdr *)(raw + eh->e_shoff + (size_t)i * eh->e_shentsize);
            if(sh->sh_type == SHT_DYNSYM && sh->sh_entsize > 0) {
                dynsym_sh_count = (size_t)(sh->sh_size / sh->sh_entsize);
                break;
            }
        }
    }

    size_t pagesize = (size_t)getpagesize();
    uintptr_t min_vaddr = UINTPTR_MAX;
    uintptr_t max_vaddr = 0;
    const Elf64_Phdr *dyn_phdr = NULL;

    for(uint16_t i = 0; i < eh->e_phnum; i++) {
        const Elf64_Phdr *ph = (const Elf64_Phdr *)(raw + eh->e_phoff + (size_t)i * eh->e_phentsize);
        if(ph->p_type == PT_LOAD) {
            uintptr_t seg_start = (uintptr_t)(ph->p_vaddr & ~(uint64_t)(pagesize - 1));
            uintptr_t seg_end = (uintptr_t)((ph->p_vaddr + ph->p_memsz + pagesize - 1) & ~(uint64_t)(pagesize - 1));
            if(seg_start < min_vaddr) {
                min_vaddr = seg_start;
            }
            if(seg_end > max_vaddr) {
                max_vaddr = seg_end;
            }
        } else if(ph->p_type == PT_DYNAMIC) {
            dyn_phdr = ph;
        }
    }

    if(min_vaddr >= max_vaddr) {
        free(raw);
        snprintf(err_buf, err_size, "No PT_LOAD segments in %s", so_path);
        return NULL;
    }

    size_t span = (size_t)(max_vaddr - min_vaddr);
    size_t total_span = pagesize + span + pagesize;
    uint8_t *alloc_base = (uint8_t *)mmap(NULL, total_span, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON, -1, 0);
    if(alloc_base == MAP_FAILED) {
        free(raw);
        snprintf(err_buf, err_size, "mmap(%zu) failed: %s", total_span, strerror(errno));
        return NULL;
    }
    uint8_t *base = alloc_base + pagesize;

    //populate bionic-compatible stack canary (+40) in both bounding tls pages
    uint64_t *tls_before = (uint64_t *)alloc_base;
    uint64_t *tls_after = (uint64_t *)(base + span);
    tls_before[5] = 0x005441434B534146ULL;
    tls_after[5] = 0x005441434B534146ULL;

    size_t num_pages = span / pagesize;
    int *page_perms = (int *)calloc(num_pages, sizeof(int));
    uintptr_t load_bias = (uintptr_t)base - min_vaddr;

    for(uint16_t i = 0; i < eh->e_phnum; i++) {
        const Elf64_Phdr *ph = (const Elf64_Phdr *)(raw + eh->e_phoff + (size_t)i * eh->e_phentsize);
        if(ph->p_type != PT_LOAD) {
            continue;
        }
        if(ph->p_filesz > 0 && ph->p_offset + ph->p_filesz <= file_size) {
            memcpy((void *)(load_bias + ph->p_vaddr), raw + ph->p_offset, (size_t)ph->p_filesz);
        }
        int prot = 0;
        if(ph->p_flags & PF_R) prot |= PROT_READ;
        if(ph->p_flags & PF_W) prot |= PROT_WRITE;
        if(ph->p_flags & PF_X) prot |= PROT_EXEC;
        if((ph->p_flags & PF_X) && ph->p_filesz >= 4) {
            uint32_t *code = (uint32_t *)(load_bias + ph->p_vaddr);
            size_t insn_count = (size_t)(ph->p_filesz / 4);
            for(size_t k = 0; k < insn_count; k++) {
                uint32_t insn = code[k];
                if((insn & 0xFFFFFFE0U) == 0xD53BD040U) {
                    uint32_t rt = insn & 0x1FU;
                    uintptr_t pc_page = ((uintptr_t)&code[k]) & ~(uintptr_t)0xFFFU;
                    uintptr_t tls_page = (uintptr_t)tls_before;
                    intptr_t page_delta = (intptr_t)((int64_t)(tls_page - pc_page) >> 12);
                    if(page_delta >= -1048576 && page_delta <= 1048575) {
                        uint32_t immlo = (uint32_t)page_delta & 0x3U;
                        uint32_t immhi = (uint32_t)(page_delta >> 2) & 0x7FFFFU;
                        code[k] = 0x90000000U | (immlo << 29) | (immhi << 5) | rt;
                    }
                }
            }
        }
        uintptr_t p0 = (uintptr_t)((ph->p_vaddr & ~(uint64_t)(pagesize - 1)) - min_vaddr) / pagesize;
        uintptr_t p1 = (uintptr_t)(((ph->p_vaddr + ph->p_memsz + pagesize - 1) & ~(uint64_t)(pagesize - 1)) - min_vaddr) / pagesize;
        for(uintptr_t p = p0; p < p1 && p < num_pages; p++) {
            page_perms[p] |= prot;
        }
    }

    Elf64_Phdr *phdrs_copy = NULL;
    uint16_t phnum_copy = eh->e_phnum;
    if(phnum_copy > 0 && eh->e_phentsize >= sizeof(Elf64_Phdr)) {
        phdrs_copy = (Elf64_Phdr *)calloc(phnum_copy, sizeof(Elf64_Phdr));
        if(phdrs_copy != NULL) {
            for(uint16_t i = 0; i < phnum_copy; i++) {
                memcpy(&phdrs_copy[i], raw + eh->e_phoff + (size_t)i * eh->e_phentsize, sizeof(Elf64_Phdr));
            }
        } else {
            phnum_copy = 0;
        }
    } else {
        phnum_copy = 0;
    }

    free(raw);

    ElfModule *mod = (ElfModule *)calloc(1, sizeof(ElfModule));
    mod->path = strdup(so_path);
    mod->soname = strdup(path_basename(so_path));
    mod->base = base;
    mod->span = span;
    mod->load_bias = load_bias;
    mod->phdrs = phdrs_copy;
    mod->phnum = phnum_copy;

    const Elf64_Rela *rela = NULL;
    size_t rela_sz = 0;
    const Elf64_Rela *jmprel = NULL;
    size_t jmprel_sz = 0;
    const uint64_t *relr = NULL;
    size_t relr_sz = 0;
    const uint8_t *android_rela = NULL;
    size_t android_rela_sz = 0;
    const uint32_t *dt_hash = NULL;
    const uint32_t *dt_gnu_hash = NULL;
    uintptr_t dt_init = 0;
    const uintptr_t *dt_init_array = NULL;
    size_t dt_init_arraysz = 0;
    uint64_t needed_offsets[64];
    int needed_count = 0;

    if(dyn_phdr != NULL) {
        const Elf64_Dyn *dyn = (const Elf64_Dyn *)(load_bias + dyn_phdr->p_vaddr);
        for(; dyn->d_tag != DT_NULL; dyn++) {
            switch(dyn->d_tag) {
                case DT_STRTAB:
                    mod->dynstr = (const char *)(load_bias + dyn->d_val);
                    break;
                case DT_SYMTAB:
                    mod->dynsym = (const Elf64_Sym *)(load_bias + dyn->d_val);
                    break;
                case DT_HASH:
                    dt_hash = (const uint32_t *)(load_bias + dyn->d_val);
                    break;
                case DT_GNU_HASH:
                    dt_gnu_hash = (const uint32_t *)(load_bias + dyn->d_val);
                    break;
                case DT_RELA:
                    rela = (const Elf64_Rela *)(load_bias + dyn->d_val);
                    break;
                case DT_RELASZ:
                    rela_sz = (size_t)dyn->d_val;
                    break;
                case DT_JMPREL:
                    jmprel = (const Elf64_Rela *)(load_bias + dyn->d_val);
                    break;
                case DT_PLTRELSZ:
                    jmprel_sz = (size_t)dyn->d_val;
                    break;
                case DT_RELR:
                    relr = (const uint64_t *)(load_bias + dyn->d_val);
                    break;
                case DT_RELRSZ:
                    relr_sz = (size_t)dyn->d_val;
                    break;
                case DT_ANDROID_RELA:
                    android_rela = (const uint8_t *)(load_bias + dyn->d_val);
                    break;
                case DT_ANDROID_RELASZ:
                    android_rela_sz = (size_t)dyn->d_val;
                    break;
                case DT_INIT:
                    dt_init = load_bias + dyn->d_val;
                    break;
                case DT_INIT_ARRAY:
                    dt_init_array = (const uintptr_t *)(load_bias + dyn->d_val);
                    break;
                case DT_INIT_ARRAYSZ:
                    dt_init_arraysz = (size_t)dyn->d_val;
                    break;
                case DT_NEEDED:
                    if(needed_count < 64) {
                        needed_offsets[needed_count++] = dyn->d_val;
                    }
                    break;
                default:
                    break;
            }
        }
    }

    if(dynsym_sh_count > 0) {
        mod->dynsym_count = dynsym_sh_count;
    } else if(dt_hash != NULL) {
        mod->dynsym_count = dt_hash[1];
    } else if(dt_gnu_hash != NULL) {
        mod->dynsym_count = count_dynsym_from_gnu_hash(dt_gnu_hash);
    }

    if(mod->dynstr != NULL && search_dir != NULL) {
        for(int i = 0; i < needed_count; i++) {
            const char *dep = mod->dynstr + needed_offsets[i];
            if(is_android_system_lib(dep)) {
                continue;
            }
            char dep_path[1024];
            snprintf(dep_path, sizeof(dep_path), "%s/%s", search_dir, path_basename(dep));
            if(access(dep_path, R_OK) == 0) {
                char dep_err[256];
                elf_load(dep_path, search_dir, dep_err, sizeof(dep_err));
            }
        }
    }

    pthread_mutex_lock(&g_mod_lock);
    mod->next = g_modules;
    g_modules = mod;
    pthread_mutex_unlock(&g_mod_lock);

    apply_relr_table(mod, relr, relr_sz);
    apply_android_rela_table(mod, android_rela, android_rela_sz, 0);
    apply_rela_table(mod, rela, rela_sz, 0);
    apply_rela_table(mod, jmprel, jmprel_sz, 0);

    mprotect(alloc_base, pagesize, PROT_READ);
    mprotect(base + span, pagesize, PROT_READ);
    for(size_t p = 0; p < num_pages; p++) {
        int perm = page_perms[p] ? page_perms[p] : PROT_READ;
        if(mprotect(base + p * pagesize, pagesize, perm) != 0) {
            //fallback on tight boundary page if rwx denied
            mprotect(base + p * pagesize, pagesize, perm & ~PROT_WRITE);
        }
    }
    free(page_perms);

    sys_icache_invalidate(base, span);

    apply_android_rela_table(mod, android_rela, android_rela_sz, 1);
    apply_rela_table(mod, rela, rela_sz, 1);
    apply_rela_table(mod, jmprel, jmprel_sz, 1);

    if(dt_init != 0) {
        ((void (*)(void))dt_init)();
    }
    if(dt_init_array != NULL && dt_init_arraysz > 0) {
        size_t init_count = dt_init_arraysz / sizeof(uintptr_t);
        for(size_t i = 0; i < init_count; i++) {
            uintptr_t fn = dt_init_array[i];
            if(fn != 0 && fn != (uintptr_t)-1) {
                ((void (*)(void))fn)();
            }
        }
    }

    return mod;
}

typedef struct {
    uint64_t dlpi_addr;
    const char *dlpi_name;
    const Elf64_Phdr *dlpi_phdr;
    uint16_t dlpi_phnum;
    uint64_t dlpi_adds;
    uint64_t dlpi_subs;
    size_t dlpi_tls_modid;
    void *dlpi_tls_data;
} bionic_dl_phdr_info;

int elf_iterate_phdr(int (*cb)(void *info, size_t size, void *data), void *data) {
    if(cb == NULL) {
        return 0;
    }
    ElfModule *mods[128];
    int count = 0;
    pthread_mutex_lock(&g_mod_lock);
    for(ElfModule *m = g_modules; m != NULL && count < 128; m = m->next) {
        mods[count++] = m;
    }
    pthread_mutex_unlock(&g_mod_lock);

    for(int i = 0; i < count; i++) {
        ElfModule *m = mods[i];
        if(m->phdrs == NULL || m->phnum == 0) {
            continue;
        }
        bionic_dl_phdr_info info;
        memset(&info, 0, sizeof(info));
        info.dlpi_addr = (uint64_t)m->load_bias;
        info.dlpi_name = m->path != NULL ? m->path : "";
        info.dlpi_phdr = m->phdrs;
        info.dlpi_phnum = m->phnum;
        info.dlpi_adds = (uint64_t)count;
        int rc = cb(&info, sizeof(info), data);
        if(rc != 0) {
            return rc;
        }
    }
    return 0;
}
