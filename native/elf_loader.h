#ifndef MAPK_ELF_LOADER_H
#define MAPK_ELF_LOADER_H

#include <stddef.h>

typedef struct ElfModule ElfModule;

typedef struct {
    const char *name;
    void *addr;
} ElfExport;

ElfModule *elf_load(const char *so_path, const char *search_dir, char *err_buf, size_t err_size);
void *elf_lookup_symbol(ElfModule *mod, const char *name);
void *elf_lookup_global(const char *name);
int elf_collect_java_exports(ElfModule *mod, ElfExport *out, int max_out);
int elf_iterate_phdr(int (*cb)(void *info, size_t size, void *data), void *data);
void *bionic_resolve_gl_symbol(const char *name);
void *mapk_unwrap_jni_env_ptr(void *env_in);
void *mapk_get_real_jvm_ptr(void);

#endif
