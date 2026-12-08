#include "bionic_shim.h"
#include "elf_loader.h"

#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <math.h>
#include <poll.h>
#include <pthread.h>
#include <stdarg.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/event.h>
#include <sys/mman.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/sysctl.h>
#include <sys/time.h>
#include <time.h>
#include <unistd.h>

static bionic_elf_lookup_fn g_elf_lookup = NULL;
static bionic_dlopen_fn g_elf_dlopen = NULL;
static bionic_dlsym_fn g_elf_dlsym = NULL;

void bionic_register_elf_resolver(bionic_elf_lookup_fn lookup_fn,
        bionic_dlopen_fn dlopen_fn, bionic_dlsym_fn dlsym_fn) {
    g_elf_lookup = lookup_fn;
    g_elf_dlopen = dlopen_fn;
    g_elf_dlsym = dlsym_fn;
}

//linux aarch64 va_list layout (32 bytes, passed by pointer on aapcs64 when > 16 bytes)
typedef struct {
    void *__stack;
    void *__gr_top;
    void *__vr_top;
    int __gr_offs;
    int __vr_offs;
} linux_va_list;

typedef struct {
    double val;
    double pad;
} vr_slot;

static uint64_t lva_next_gp(linux_va_list *ap) {
    if(ap->__gr_offs < 0) {
        uint64_t v = *(uint64_t *)((char *)ap->__gr_top + ap->__gr_offs);
        ap->__gr_offs += 8;
        return v;
    }
    uint64_t v = *(uint64_t *)ap->__stack;
    ap->__stack = (char *)ap->__stack + 8;
    return v;
}

static double lva_next_fp(linux_va_list *ap) {
    if(ap->__vr_offs < 0) {
        double v = *(double *)((char *)ap->__vr_top + ap->__vr_offs);
        ap->__vr_offs += 16;
        return v;
    }
    double v = *(double *)ap->__stack;
    ap->__stack = (char *)ap->__stack + 8;
    return v;
}

static void append_ch(char *out, size_t cap, size_t *pos, char ch) {
    if(cap > 0 && *pos + 1 < cap) {
        out[*pos] = ch;
    }
    (*pos)++;
}

static void append_str(char *out, size_t cap, size_t *pos, const char *s, size_t len) {
    for(size_t i = 0; i < len; i++) {
        append_ch(out, cap, pos, s[i]);
    }
}

static int bionic_format_va(char *out, size_t cap, const char *fmt, linux_va_list *ap) {
    if(fmt == NULL) {
        if(cap > 0) {
            out[0] = '\0';
        }
        return 0;
    }
    linux_va_list local = *ap;
    size_t pos = 0;
    const char *p = fmt;

    while(*p != '\0') {
        if(*p != '%') {
            append_ch(out, cap, &pos, *p++);
            continue;
        }
        p++;
        if(*p == '%') {
            append_ch(out, cap, &pos, '%');
            p++;
            continue;
        }

        char spec[64];
        size_t si = 0;
        spec[si++] = '%';

        //flags
        while(*p == '-' || *p == '+' || *p == ' ' || *p == '#' || *p == '0') {
            if(si + 2 < sizeof(spec)) {
                spec[si++] = *p;
            }
            p++;
        }

        //width
        int dyn_w = 0;
        int has_dyn_w = 0;
        if(*p == '*') {
            dyn_w = (int)lva_next_gp(&local);
            has_dyn_w = 1;
            if(si + 2 < sizeof(spec)) {
                spec[si++] = '*';
            }
            p++;
        } else {
            while(*p >= '0' && *p <= '9') {
                if(si + 2 < sizeof(spec)) {
                    spec[si++] = *p;
                }
                p++;
            }
        }

        //precision
        int dyn_p = 0;
        int has_dyn_p = 0;
        if(*p == '.') {
            if(si + 2 < sizeof(spec)) {
                spec[si++] = '.';
            }
            p++;
            if(*p == '*') {
                dyn_p = (int)lva_next_gp(&local);
                has_dyn_p = 1;
                if(si + 2 < sizeof(spec)) {
                    spec[si++] = '*';
                }
                p++;
            } else {
                while(*p >= '0' && *p <= '9') {
                    if(si + 2 < sizeof(spec)) {
                        spec[si++] = *p;
                    }
                    p++;
                }
            }
        }

        //length modifier
        int is_long = 0;
        int is_long_long = 0;
        if(*p == 'h') {
            if(si + 2 < sizeof(spec)) {
                spec[si++] = *p;
            }
            p++;
            if(*p == 'h') {
                if(si + 2 < sizeof(spec)) {
                    spec[si++] = *p;
                }
                p++;
            }
        } else if(*p == 'l') {
            if(si + 2 < sizeof(spec)) {
                spec[si++] = *p;
            }
            p++;
            is_long = 1;
            if(*p == 'l') {
                if(si + 2 < sizeof(spec)) {
                    spec[si++] = *p;
                }
                p++;
                is_long_long = 1;
            }
        } else if(*p == 'z' || *p == 'j' || *p == 't') {
            if(si + 2 < sizeof(spec)) {
                spec[si++] = *p;
            }
            p++;
            is_long = 1;
        } else if(*p == 'L') {
            if(si + 2 < sizeof(spec)) {
                spec[si++] = *p;
            }
            p++;
        }

        char conv = *p;
        if(conv == '\0') {
            break;
        }
        p++;
        if(si + 2 < sizeof(spec)) {
            spec[si++] = conv;
        }
        spec[si] = '\0';

        char tmp[1024];
        int n = 0;
        switch(conv) {
            case 'd':
            case 'i': {
                int64_t val = (is_long || is_long_long)
                    ? (int64_t)lva_next_gp(&local)
                    : (int64_t)(int32_t)lva_next_gp(&local);
                if(has_dyn_w && has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, dyn_p, val);
                } else if(has_dyn_w) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, val);
                } else if(has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_p, val);
                } else {
                    n = snprintf(tmp, sizeof(tmp), spec, val);
                }
                break;
            }
            case 'u':
            case 'x':
            case 'X':
            case 'o': {
                uint64_t val = (is_long || is_long_long)
                    ? lva_next_gp(&local)
                    : (uint64_t)(uint32_t)lva_next_gp(&local);
                if(has_dyn_w && has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, dyn_p, val);
                } else if(has_dyn_w) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, val);
                } else if(has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_p, val);
                } else {
                    n = snprintf(tmp, sizeof(tmp), spec, val);
                }
                break;
            }
            case 'p': {
                void *val = (void *)(uintptr_t)lva_next_gp(&local);
                if(has_dyn_w && has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, dyn_p, val);
                } else if(has_dyn_w) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, val);
                } else if(has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_p, val);
                } else {
                    n = snprintf(tmp, sizeof(tmp), spec, val);
                }
                break;
            }
            case 'c': {
                int val = (int)lva_next_gp(&local);
                if(has_dyn_w) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, val);
                } else {
                    n = snprintf(tmp, sizeof(tmp), spec, val);
                }
                break;
            }
            case 's': {
                const char *val = (const char *)(uintptr_t)lva_next_gp(&local);
                if(val == NULL) {
                    val = "(null)";
                }
                if(has_dyn_w && has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, dyn_p, val);
                } else if(has_dyn_w) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, val);
                } else if(has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_p, val);
                } else {
                    n = snprintf(tmp, sizeof(tmp), spec, val);
                }
                break;
            }
            case 'f':
            case 'F':
            case 'e':
            case 'E':
            case 'g':
            case 'G':
            case 'a':
            case 'A': {
                double val = lva_next_fp(&local);
                if(has_dyn_w && has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, dyn_p, val);
                } else if(has_dyn_w) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_w, val);
                } else if(has_dyn_p) {
                    n = snprintf(tmp, sizeof(tmp), spec, dyn_p, val);
                } else {
                    n = snprintf(tmp, sizeof(tmp), spec, val);
                }
                break;
            }
            case 'n': {
                int *ptr = (int *)(uintptr_t)lva_next_gp(&local);
                if(ptr != NULL) {
                    *ptr = (int)pos;
                }
                n = 0;
                break;
            }
            default:
                tmp[0] = conv;
                n = 1;
                break;
        }
        if(n > 0) {
            size_t copy_n = (size_t)n < sizeof(tmp) ? (size_t)n : sizeof(tmp) - 1;
            append_str(out, cap, &pos, tmp, copy_n);
        }
    }

    if(cap > 0) {
        size_t term = pos < cap ? pos : cap - 1;
        out[term] = '\0';
    }
    return (int)pos;
}

static void init_lva_from_regs(linux_va_list *ap, uint64_t *gp, int gp_count, vr_slot *vr) {
    ap->__stack = NULL;
    ap->__gr_top = gp + gp_count;
    ap->__gr_offs = -(gp_count * 8);
    ap->__vr_top = vr + 8;
    ap->__vr_offs = -(8 * 16);
}

//bionic __sF stdio table (152 bytes per FILE in LP64 bionic)
#define BIONIC_FILE_SIZE 152
static unsigned char bionic_sF[3 * BIONIC_FILE_SIZE];

static FILE *unwrap_file(void *p) {
    if(p == NULL) {
        return NULL;
    }
    uintptr_t addr = (uintptr_t)p;
    uintptr_t base = (uintptr_t)bionic_sF;
    if(addr >= base && addr < base + sizeof(bionic_sF)) {
        uintptr_t off = addr - base;
        if(off < BIONIC_FILE_SIZE) {
            return stdin;
        }
        if(off < 2 * BIONIC_FILE_SIZE) {
            return stdout;
        }
        return stderr;
    }
    return (FILE *)p;
}

static int bionic_vsnprintf(char *buf, size_t n, const char *fmt, linux_va_list *ap) {
    return bionic_format_va(buf, n, fmt, ap);
}

static int bionic_snprintf(char *buf, size_t n, const char *fmt,
        uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        uint64_t s0, uint64_t s1, uint64_t s2,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    uint64_t gp[8] = {x3, x4, x5, x6, x7, s0, s1, s2};
    vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
    linux_va_list ap;
    init_lva_from_regs(&ap, gp, 8, vr);
    return bionic_format_va(buf, n, fmt, &ap);
}

static int bionic_sprintf(char *buf, const char *fmt,
        uint64_t x2, uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        uint64_t s0, uint64_t s1,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    uint64_t gp[8] = {x2, x3, x4, x5, x6, x7, s0, s1};
    vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
    linux_va_list ap;
    init_lva_from_regs(&ap, gp, 8, vr);
    return bionic_format_va(buf, 65536, fmt, &ap);
}

static int bionic_vfprintf(void *fp, const char *fmt, linux_va_list *ap) {
    char buf[4096];
    int n = bionic_format_va(buf, sizeof(buf), fmt, ap);
    FILE *real = unwrap_file(fp);
    if(real != NULL && n > 0) {
        size_t w = (size_t)n < sizeof(buf) ? (size_t)n : sizeof(buf) - 1;
        fwrite(buf, 1, w, real);
    }
    return n;
}

static int bionic_fprintf(void *fp, const char *fmt,
        uint64_t x2, uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        uint64_t s0, uint64_t s1,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    uint64_t gp[8] = {x2, x3, x4, x5, x6, x7, s0, s1};
    vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
    linux_va_list ap;
    init_lva_from_regs(&ap, gp, 8, vr);
    return bionic_vfprintf(fp, fmt, &ap);
}

static int bionic_printf(const char *fmt,
        uint64_t x1, uint64_t x2, uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    uint64_t gp[7] = {x1, x2, x3, x4, x5, x6, x7};
    vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
    linux_va_list ap;
    init_lva_from_regs(&ap, gp, 7, vr);
    return bionic_vfprintf(stdout, fmt, &ap);
}

static int bionic_vasprintf(char **ret, const char *fmt, linux_va_list *ap) {
    char stack_buf[4096];
    int n = bionic_format_va(stack_buf, sizeof(stack_buf), fmt, ap);
    if(n < 0 || ret == NULL) {
        return -1;
    }
    size_t len = (size_t)n;
    char *heap = (char *)malloc(len + 1);
    if(heap == NULL) {
        return -1;
    }
    if(len < sizeof(stack_buf)) {
        memcpy(heap, stack_buf, len + 1);
    } else {
        bionic_format_va(heap, len + 1, fmt, ap);
    }
    *ret = heap;
    return n;
}

static int bionic_asprintf(char **ret, const char *fmt,
        uint64_t x2, uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    uint64_t gp[6] = {x2, x3, x4, x5, x6, x7};
    vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
    linux_va_list ap;
    init_lva_from_regs(&ap, gp, 6, vr);
    return bionic_vasprintf(ret, fmt, &ap);
}

static int bionic_sscanf(const char *str, const char *fmt,
        uint64_t a0, uint64_t a1, uint64_t a2, uint64_t a3, uint64_t a4, uint64_t a5) {
    if(str == NULL || fmt == NULL) {
        return -1;
    }
    return sscanf(str, fmt, (void *)(uintptr_t)a0, (void *)(uintptr_t)a1,
        (void *)(uintptr_t)a2, (void *)(uintptr_t)a3,
        (void *)(uintptr_t)a4, (void *)(uintptr_t)a5);
}

static int bionic_android_log_print(int prio, const char *tag, const char *fmt,
        uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    char buf[2048];
    uint64_t gp[5] = {x3, x4, x5, x6, x7};
    vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
    linux_va_list ap;
    init_lva_from_regs(&ap, gp, 5, vr);
    bionic_format_va(buf, sizeof(buf), fmt, &ap);
    if(prio >= 5) {
        fprintf(stderr, "[NDK/%s] %s\n", tag ? tag : "?", buf);
    }
    return 0;
}

static int bionic_android_log_vprint(int prio, const char *tag, const char *fmt, linux_va_list *ap) {
    char buf[2048];
    bionic_format_va(buf, sizeof(buf), fmt, ap);
    if(prio >= 5) {
        fprintf(stderr, "[NDK/%s] %s\n", tag ? tag : "?", buf);
    }
    return 0;
}

static int bionic_android_log_write(int prio, const char *tag, const char *msg) {
    if(prio >= 5 && msg != NULL) {
        fprintf(stderr, "[NDK/%s] %s\n", tag ? tag : "?", msg);
    }
    return 0;
}

static void bionic_syslog(int prio, const char *fmt,
        uint64_t x2, uint64_t x3, uint64_t x4, uint64_t x5, uint64_t x6, uint64_t x7,
        double d0, double d1, double d2, double d3, double d4, double d5, double d6, double d7) {
    if(prio <= 3) {
        char buf[1024];
        uint64_t gp[6] = {x2, x3, x4, x5, x6, x7};
        vr_slot vr[8] = {{d0, 0}, {d1, 0}, {d2, 0}, {d3, 0}, {d4, 0}, {d5, 0}, {d6, 0}, {d7, 0}};
        linux_va_list ap;
        init_lva_from_regs(&ap, gp, 6, vr);
        bionic_format_va(buf, sizeof(buf), fmt, &ap);
        fprintf(stderr, "[NDK/syslog] %s\n", buf);
    }
}

//bionic FILE* wrappers
static void *bionic_fopen(const char *path, const char *mode) {
    return (void *)fopen(path, mode);
}

static void *bionic_fdopen(int fd, const char *mode) {
    return (void *)fdopen(fd, mode);
}

static int bionic_fclose(void *fp) {
    FILE *real = unwrap_file(fp);
    if(real == NULL || real == stdin || real == stdout || real == stderr) {
        return 0;
    }
    return fclose(real);
}

static size_t bionic_fread(void *ptr, size_t size, size_t nmemb, void *fp) {
    return fread(ptr, size, nmemb, unwrap_file(fp));
}

static size_t bionic_fwrite(const void *ptr, size_t size, size_t nmemb, void *fp) {
    return fwrite(ptr, size, nmemb, unwrap_file(fp));
}

static int bionic_fseek(void *fp, long offset, int whence) {
    return fseek(unwrap_file(fp), offset, whence);
}

static int bionic_fseeko(void *fp, off_t offset, int whence) {
    return fseeko(unwrap_file(fp), offset, whence);
}

static long bionic_ftell(void *fp) {
    return ftell(unwrap_file(fp));
}

static off_t bionic_ftello(void *fp) {
    return ftello(unwrap_file(fp));
}

static int bionic_fflush(void *fp) {
    return fflush(fp ? unwrap_file(fp) : NULL);
}

static int bionic_fileno(void *fp) {
    return fileno(unwrap_file(fp));
}

static void bionic_clearerr(void *fp) {
    clearerr(unwrap_file(fp));
}

static int bionic_feof(void *fp) {
    return feof(unwrap_file(fp));
}

static int bionic_ferror(void *fp) {
    return ferror(unwrap_file(fp));
}

static int bionic_fputs(const char *s, void *fp) {
    return fputs(s, unwrap_file(fp));
}

static int bionic_fputc(int c, void *fp) {
    return fputc(c, unwrap_file(fp));
}

static char *bionic_fgets(char *s, int size, void *fp) {
    return fgets(s, size, unwrap_file(fp));
}

static int bionic_fgetc(void *fp) {
    return fgetc(unwrap_file(fp));
}

static int bionic_ungetc(int c, void *fp) {
    return ungetc(c, unwrap_file(fp));
}

//bionic errno translation
static _Thread_local int tls_linux_errno = 0;

static int darwin_to_linux_errno(int e) {
    switch(e) {
        case 0: return 0;
        case EAGAIN: return 11;
        case EDEADLK: return 35;
        case ENAMETOOLONG: return 36;
        case ENOLCK: return 37;
        case ENOSYS: return 38;
        case ENOTEMPTY: return 39;
        case ELOOP: return 40;
        case ETIMEDOUT: return 110;
        case ECONNREFUSED: return 111;
        case EHOSTUNREACH: return 113;
        case EALREADY: return 114;
        case EINPROGRESS: return 115;
        case EOPNOTSUPP: return 95;
        case EADDRINUSE: return 98;
        case ECONNRESET: return 104;
        case ENOBUFS: return 105;
        case EISCONN: return 106;
        case ENOTCONN: return 107;
        default: return e;
    }
}

static int linux_to_darwin_errno(int e) {
    switch(e) {
        case 11: return EAGAIN;
        case 35: return EDEADLK;
        case 36: return ENAMETOOLONG;
        case 37: return ENOLCK;
        case 38: return ENOSYS;
        case 39: return ENOTEMPTY;
        case 40: return ELOOP;
        case 110: return ETIMEDOUT;
        case 111: return ECONNREFUSED;
        case 113: return EHOSTUNREACH;
        case 114: return EALREADY;
        case 115: return EINPROGRESS;
        case 95: return EOPNOTSUPP;
        case 98: return EADDRINUSE;
        case 104: return ECONNRESET;
        case 105: return ENOBUFS;
        case 106: return EISCONN;
        case 107: return ENOTCONN;
        default: return e;
    }
}

static int *bionic_errno_fn(void) {
    tls_linux_errno = darwin_to_linux_errno(errno);
    return &tls_linux_errno;
}

static void sync_bionic_errno(void) {
    tls_linux_errno = darwin_to_linux_errno(errno);
}

static void set_bionic_errno(int darwin_err) {
    errno = darwin_err;
    tls_linux_errno = darwin_to_linux_errno(darwin_err);
}

static int bionic_strerror_r(int errnum, char *buf, size_t buflen) {
    return strerror_r(linux_to_darwin_errno(errnum), buf, buflen);
}

static char *bionic_strerror(int errnum) {
    return strerror(linux_to_darwin_errno(errnum));
}

//bionic pthread wrappers using 4-byte-aligned magic + split pointer inside bionic struct slots
#define MAGIC_MUTEX  0x4D555458U
#define MAGIC_COND   0x434F4E44U
#define MAGIC_RWLOCK 0x52574C4BU

typedef struct {
    uint32_t magic;
    uint32_t ptr_lo;
    uint32_t ptr_hi;
} bionic_sync_box;

static inline void *sync_box_get_ptr(const bionic_sync_box *box) {
    uintptr_t v = ((uintptr_t)box->ptr_hi << 32) | (uintptr_t)box->ptr_lo;
    return (void *)v;
}

static inline void sync_box_set_ptr(bionic_sync_box *box, void *p) {
    uintptr_t v = (uintptr_t)p;
    box->ptr_lo = (uint32_t)(v & 0xFFFFFFFFULL);
    box->ptr_hi = (uint32_t)((v >> 32) & 0xFFFFFFFFULL);
}

static pthread_mutex_t g_sync_init_lock = PTHREAD_MUTEX_INITIALIZER;

static int bionic_pthread_mutexattr_init(void *attr) {
    if(attr != NULL) {
        *(int32_t *)attr = 0;
    }
    return 0;
}

static int bionic_pthread_mutexattr_destroy(void *attr) {
    (void)attr;
    return 0;
}

static int bionic_pthread_mutexattr_settype(void *attr, int type) {
    if(attr != NULL) {
        *(int32_t *)attr = type;
    }
    return 0;
}

static pthread_mutex_t *ensure_mutex(void *bm) {
    if(bm == NULL) {
        return NULL;
    }
    bionic_sync_box *box = (bionic_sync_box *)bm;
    if(__atomic_load_n(&box->magic, __ATOMIC_ACQUIRE) == MAGIC_MUTEX) {
        return (pthread_mutex_t *)sync_box_get_ptr(box);
    }
    pthread_mutex_lock(&g_sync_init_lock);
    if(box->magic != MAGIC_MUTEX) {
        uint32_t raw_state = *(uint32_t *)bm;
        pthread_mutex_t *m = (pthread_mutex_t *)calloc(1, sizeof(pthread_mutex_t));
        pthread_mutexattr_t attr;
        pthread_mutexattr_init(&attr);
        if((raw_state & 0xC000) == 0x4000) {
            pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_RECURSIVE);
        } else if((raw_state & 0xC000) == 0x8000) {
            pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_ERRORCHECK);
        }
        pthread_mutex_init(m, &attr);
        pthread_mutexattr_destroy(&attr);
        sync_box_set_ptr(box, m);
        __atomic_store_n(&box->magic, MAGIC_MUTEX, __ATOMIC_RELEASE);
    }
    pthread_mutex_unlock(&g_sync_init_lock);
    return (pthread_mutex_t *)sync_box_get_ptr(box);
}

static int bionic_pthread_mutex_init(void *bm, const void *battr) {
    if(bm == NULL) {
        return EINVAL;
    }
    bionic_sync_box *box = (bionic_sync_box *)bm;
    pthread_mutex_t *m = (pthread_mutex_t *)calloc(1, sizeof(pthread_mutex_t));
    pthread_mutexattr_t attr;
    pthread_mutexattr_init(&attr);
    if(battr != NULL) {
        int btype = *(const int32_t *)battr;
        if(btype == 1) {
            pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_RECURSIVE);
        } else if(btype == 2) {
            pthread_mutexattr_settype(&attr, PTHREAD_MUTEX_ERRORCHECK);
        }
    }
    int rc = pthread_mutex_init(m, &attr);
    pthread_mutexattr_destroy(&attr);
    sync_box_set_ptr(box, m);
    __atomic_store_n(&box->magic, MAGIC_MUTEX, __ATOMIC_RELEASE);
    return darwin_to_linux_errno(rc);
}

static int bionic_pthread_mutex_destroy(void *bm) {
    if(bm == NULL) {
        return EINVAL;
    }
    bionic_sync_box *box = (bionic_sync_box *)bm;
    void *real = sync_box_get_ptr(box);
    if(box->magic == MAGIC_MUTEX && real != NULL) {
        pthread_mutex_destroy((pthread_mutex_t *)real);
        free(real);
        sync_box_set_ptr(box, NULL);
        box->magic = 0;
    }
    return 0;
}

static int bionic_pthread_mutex_lock(void *bm) {
    pthread_mutex_t *m = ensure_mutex(bm);
    return m ? darwin_to_linux_errno(pthread_mutex_lock(m)) : EINVAL;
}

static int bionic_pthread_mutex_trylock(void *bm) {
    pthread_mutex_t *m = ensure_mutex(bm);
    return m ? darwin_to_linux_errno(pthread_mutex_trylock(m)) : EINVAL;
}

static int bionic_pthread_mutex_unlock(void *bm) {
    pthread_mutex_t *m = ensure_mutex(bm);
    return m ? darwin_to_linux_errno(pthread_mutex_unlock(m)) : EINVAL;
}

static pthread_cond_t *ensure_cond(void *bc) {
    if(bc == NULL) {
        return NULL;
    }
    bionic_sync_box *box = (bionic_sync_box *)bc;
    if(__atomic_load_n(&box->magic, __ATOMIC_ACQUIRE) == MAGIC_COND) {
        return (pthread_cond_t *)sync_box_get_ptr(box);
    }
    pthread_mutex_lock(&g_sync_init_lock);
    if(box->magic != MAGIC_COND) {
        pthread_cond_t *c = (pthread_cond_t *)calloc(1, sizeof(pthread_cond_t));
        pthread_cond_init(c, NULL);
        sync_box_set_ptr(box, c);
        __atomic_store_n(&box->magic, MAGIC_COND, __ATOMIC_RELEASE);
    }
    pthread_mutex_unlock(&g_sync_init_lock);
    return (pthread_cond_t *)sync_box_get_ptr(box);
}

static int bionic_pthread_cond_init(void *bc, const void *attr) {
    (void)attr;
    if(bc == NULL) {
        return EINVAL;
    }
    bionic_sync_box *box = (bionic_sync_box *)bc;
    pthread_cond_t *c = (pthread_cond_t *)calloc(1, sizeof(pthread_cond_t));
    int rc = pthread_cond_init(c, NULL);
    sync_box_set_ptr(box, c);
    __atomic_store_n(&box->magic, MAGIC_COND, __ATOMIC_RELEASE);
    return darwin_to_linux_errno(rc);
}

static int bionic_pthread_cond_destroy(void *bc) {
    if(bc == NULL) {
        return EINVAL;
    }
    bionic_sync_box *box = (bionic_sync_box *)bc;
    void *real = sync_box_get_ptr(box);
    if(box->magic == MAGIC_COND && real != NULL) {
        pthread_cond_destroy((pthread_cond_t *)real);
        free(real);
        sync_box_set_ptr(box, NULL);
        box->magic = 0;
    }
    return 0;
}

static int bionic_pthread_cond_wait(void *bc, void *bm) {
    pthread_cond_t *c = ensure_cond(bc);
    pthread_mutex_t *m = ensure_mutex(bm);
    return (c && m) ? darwin_to_linux_errno(pthread_cond_wait(c, m)) : EINVAL;
}

static int bionic_pthread_cond_timedwait(void *bc, void *bm, const struct timespec *abstime) {
    pthread_cond_t *c = ensure_cond(bc);
    pthread_mutex_t *m = ensure_mutex(bm);
    return (c && m) ? darwin_to_linux_errno(pthread_cond_timedwait(c, m, abstime)) : EINVAL;
}

static int bionic_pthread_cond_signal(void *bc) {
    pthread_cond_t *c = ensure_cond(bc);
    return c ? darwin_to_linux_errno(pthread_cond_signal(c)) : EINVAL;
}

static int bionic_pthread_cond_broadcast(void *bc) {
    pthread_cond_t *c = ensure_cond(bc);
    return c ? darwin_to_linux_errno(pthread_cond_broadcast(c)) : EINVAL;
}

static pthread_rwlock_t *ensure_rwlock(void *brw) {
    if(brw == NULL) {
        return NULL;
    }
    bionic_sync_box *box = (bionic_sync_box *)brw;
    if(__atomic_load_n(&box->magic, __ATOMIC_ACQUIRE) == MAGIC_RWLOCK) {
        return (pthread_rwlock_t *)sync_box_get_ptr(box);
    }
    pthread_mutex_lock(&g_sync_init_lock);
    if(box->magic != MAGIC_RWLOCK) {
        pthread_rwlock_t *rw = (pthread_rwlock_t *)calloc(1, sizeof(pthread_rwlock_t));
        pthread_rwlock_init(rw, NULL);
        sync_box_set_ptr(box, rw);
        __atomic_store_n(&box->magic, MAGIC_RWLOCK, __ATOMIC_RELEASE);
    }
    pthread_mutex_unlock(&g_sync_init_lock);
    return (pthread_rwlock_t *)sync_box_get_ptr(box);
}

static int bionic_pthread_rwlock_init(void *brw, const void *attr) {
    (void)attr;
    if(brw == NULL) {
        return EINVAL;
    }
    bionic_sync_box *box = (bionic_sync_box *)brw;
    pthread_rwlock_t *rw = (pthread_rwlock_t *)calloc(1, sizeof(pthread_rwlock_t));
    int rc = pthread_rwlock_init(rw, NULL);
    sync_box_set_ptr(box, rw);
    __atomic_store_n(&box->magic, MAGIC_RWLOCK, __ATOMIC_RELEASE);
    return darwin_to_linux_errno(rc);
}

static int bionic_pthread_rwlock_destroy(void *brw) {
    if(brw == NULL) {
        return EINVAL;
    }
    bionic_sync_box *box = (bionic_sync_box *)brw;
    void *real = sync_box_get_ptr(box);
    if(box->magic == MAGIC_RWLOCK && real != NULL) {
        pthread_rwlock_destroy((pthread_rwlock_t *)real);
        free(real);
        sync_box_set_ptr(box, NULL);
        box->magic = 0;
    }
    return 0;
}

static int bionic_pthread_rwlock_rdlock(void *brw) {
    pthread_rwlock_t *rw = ensure_rwlock(brw);
    return rw ? darwin_to_linux_errno(pthread_rwlock_rdlock(rw)) : EINVAL;
}

static int bionic_pthread_rwlock_tryrdlock(void *brw) {
    pthread_rwlock_t *rw = ensure_rwlock(brw);
    return rw ? darwin_to_linux_errno(pthread_rwlock_tryrdlock(rw)) : EINVAL;
}

static int bionic_pthread_rwlock_wrlock(void *brw) {
    pthread_rwlock_t *rw = ensure_rwlock(brw);
    return rw ? darwin_to_linux_errno(pthread_rwlock_wrlock(rw)) : EINVAL;
}

static int bionic_pthread_rwlock_trywrlock(void *brw) {
    pthread_rwlock_t *rw = ensure_rwlock(brw);
    return rw ? darwin_to_linux_errno(pthread_rwlock_trywrlock(rw)) : EINVAL;
}

static int bionic_pthread_rwlock_unlock(void *brw) {
    pthread_rwlock_t *rw = ensure_rwlock(brw);
    return rw ? darwin_to_linux_errno(pthread_rwlock_unlock(rw)) : EINVAL;
}

static pthread_mutex_t g_once_lock = PTHREAD_MUTEX_INITIALIZER;

static int bionic_pthread_once(int *once_control, void (*init_routine)(void)) {
    if(once_control == NULL || init_routine == NULL) {
        return EINVAL;
    }
    if(__atomic_load_n(once_control, __ATOMIC_ACQUIRE) == 1) {
        return 0;
    }
    pthread_mutex_lock(&g_once_lock);
    if(*once_control == 0) {
        init_routine();
        __atomic_store_n(once_control, 1, __ATOMIC_RELEASE);
    }
    pthread_mutex_unlock(&g_once_lock);
    return 0;
}

#define MAX_BIONIC_KEYS 1024
static pthread_mutex_t g_key_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_key_t g_keys[MAX_BIONIC_KEYS];
static int g_key_used[MAX_BIONIC_KEYS];

static int bionic_pthread_key_create(int *key, void (*destructor)(void *)) {
    if(key == NULL) {
        return EINVAL;
    }
    pthread_mutex_lock(&g_key_lock);
    for(int i = 1; i < MAX_BIONIC_KEYS; i++) {
        if(!g_key_used[i]) {
            int rc = pthread_key_create(&g_keys[i], destructor);
            if(rc == 0) {
                g_key_used[i] = 1;
                *key = i;
            }
            pthread_mutex_unlock(&g_key_lock);
            return darwin_to_linux_errno(rc);
        }
    }
    pthread_mutex_unlock(&g_key_lock);
    return EAGAIN;
}

static int bionic_pthread_key_delete(int key) {
    if(key <= 0 || key >= MAX_BIONIC_KEYS) {
        return EINVAL;
    }
    pthread_mutex_lock(&g_key_lock);
    int rc = EINVAL;
    if(g_key_used[key]) {
        rc = pthread_key_delete(g_keys[key]);
        g_key_used[key] = 0;
    }
    pthread_mutex_unlock(&g_key_lock);
    return darwin_to_linux_errno(rc);
}

static void *bionic_pthread_getspecific(int key) {
    if(key <= 0 || key >= MAX_BIONIC_KEYS || !g_key_used[key]) {
        return NULL;
    }
    return pthread_getspecific(g_keys[key]);
}

static int bionic_pthread_setspecific(int key, const void *value) {
    if(key <= 0 || key >= MAX_BIONIC_KEYS || !g_key_used[key]) {
        return EINVAL;
    }
    return darwin_to_linux_errno(pthread_setspecific(g_keys[key], value));
}

static int bionic_pthread_create(pthread_t *thread, const void *battr,
        void *(*start_routine)(void *), void *arg) {
    pthread_attr_t attr;
    pthread_attr_t *attr_ptr = NULL;
    if(battr != NULL) {
        uint32_t flags = *(const uint32_t *)battr;
        pthread_attr_init(&attr);
        if(flags & 0x1) {
            pthread_attr_setdetachstate(&attr, PTHREAD_CREATE_DETACHED);
        }
        attr_ptr = &attr;
    }
    int rc = pthread_create(thread, attr_ptr, start_routine, arg);
    if(attr_ptr != NULL) {
        pthread_attr_destroy(&attr);
    }
    return darwin_to_linux_errno(rc);
}

static int bionic_pthread_attr_init(void *battr) {
    if(battr != NULL) {
        memset(battr, 0, 64);
    }
    return 0;
}

static int bionic_pthread_attr_destroy(void *battr) {
    (void)battr;
    return 0;
}

static int bionic_pthread_attr_setdetachstate(void *battr, int state) {
    if(battr != NULL) {
        uint32_t *flags = (uint32_t *)battr;
        if(state != 0) {
            *flags |= 0x1;
        } else {
            *flags &= ~0x1U;
        }
    }
    return 0;
}

//bionic syscall, file descriptor, and system shims
static int translate_linux_open_flags(int lflags) {
    int acc = lflags & 0x3;
    int dflags = acc;
    if(lflags & 0100) dflags |= O_CREAT;
    if(lflags & 0200) dflags |= O_EXCL;
    if(lflags & 01000) dflags |= O_TRUNC;
    if(lflags & 02000) dflags |= O_APPEND;
    if(lflags & 04000) dflags |= O_NONBLOCK;
    if(lflags & 02000000) dflags |= O_CLOEXEC;
    if(lflags & 040000) dflags |= O_DIRECTORY;
    return dflags;
}

static int translate_darwin_to_linux_open_flags(int dflags) {
    int lflags = dflags & O_ACCMODE;
    if(dflags & O_CREAT) lflags |= 0100;
    if(dflags & O_EXCL) lflags |= 0200;
    if(dflags & O_TRUNC) lflags |= 01000;
    if(dflags & O_APPEND) lflags |= 02000;
    if(dflags & O_NONBLOCK) lflags |= 04000;
    if(dflags & O_CLOEXEC) lflags |= 02000000;
    if(dflags & O_DIRECTORY) lflags |= 040000;
    return lflags;
}

typedef struct {
    int16_t l_type;
    int16_t l_whence;
    int32_t _pad;
    int64_t l_start;
    int64_t l_len;
    int32_t l_pid;
    int32_t _pad2;
} linux_flock;

_Static_assert(sizeof(linux_flock) == 32, "linux_flock size mismatch");

static int16_t linux_to_darwin_flock_type(int16_t t) {
    switch(t) {
        case 0: return F_RDLCK;
        case 1: return F_WRLCK;
        case 2: return F_UNLCK;
        default: return t;
    }
}

static int16_t darwin_to_linux_flock_type(int16_t t) {
    switch(t) {
        case F_RDLCK: return 0;
        case F_WRLCK: return 1;
        case F_UNLCK: return 2;
        default: return t;
    }
}

static int bionic_fcntl(int fd, int cmd, uintptr_t arg) {
    int r;
    switch(cmd) {
        case 0:
            r = fcntl(fd, F_DUPFD, (int)arg);
            break;
        case 1:
            r = fcntl(fd, F_GETFD);
            break;
        case 2:
            r = fcntl(fd, F_SETFD, (int)arg);
            break;
        case 3:
            r = fcntl(fd, F_GETFL);
            if(r >= 0) {
                return translate_darwin_to_linux_open_flags(r);
            }
            break;
        case 4:
            r = fcntl(fd, F_SETFL, translate_linux_open_flags((int)arg));
            break;
        case 5:
        case 6:
        case 7: {
            if(arg == 0) {
                set_bionic_errno(EFAULT);
                return -1;
            }
            linux_flock *lf = (linux_flock *)arg;
            struct flock df;
            memset(&df, 0, sizeof(df));
            df.l_type = linux_to_darwin_flock_type(lf->l_type);
            df.l_whence = lf->l_whence;
            df.l_start = (off_t)lf->l_start;
            df.l_len = (off_t)lf->l_len;
            df.l_pid = (pid_t)lf->l_pid;
            int dcmd = (cmd == 5) ? F_GETLK : ((cmd == 6) ? F_SETLK : F_SETLKW);
            r = fcntl(fd, dcmd, &df);
            if(r < 0) {
                sync_bionic_errno();
                return -1;
            }
            if(cmd == 5) {
                lf->l_type = darwin_to_linux_flock_type(df.l_type);
                lf->l_whence = (int16_t)df.l_whence;
                lf->l_start = (int64_t)df.l_start;
                lf->l_len = (int64_t)df.l_len;
                lf->l_pid = (int32_t)df.l_pid;
            }
            return r;
        }
        case 1030:
            r = fcntl(fd, F_DUPFD_CLOEXEC, (int)arg);
            break;
        default:
            return 0;
    }
    if(r < 0) {
        sync_bionic_errno();
    }
    return r;
}

static int bionic_open(const char *path, int lflags, int mode) {
    int dflags = translate_linux_open_flags(lflags);
    int fd = open(path, dflags, mode);
    if(fd < 0) {
        sync_bionic_errno();
    }
    return fd;
}

static int bionic_openat(int dirfd, const char *path, int lflags, int mode) {
    int dflags = translate_linux_open_flags(lflags);
    int real_dirfd = (dirfd == -100) ? AT_FDCWD : dirfd;
    int fd = openat(real_dirfd, path, dflags, mode);
    if(fd < 0) {
        sync_bionic_errno();
    }
    return fd;
}

static int bionic_clock_gettime(int clk_id, struct timespec *tp) {
    clockid_t dclk = CLOCK_REALTIME;
    if(clk_id == 1 || clk_id == 4 || clk_id == 6) {
        dclk = CLOCK_MONOTONIC;
    } else if(clk_id == 7) {
        dclk = CLOCK_UPTIME_RAW;
    }
    return clock_gettime(dclk, tp);
}

static int bionic_prctl(int op, uint64_t a2, uint64_t a3, uint64_t a4, uint64_t a5) {
    (void)op;
    (void)a2;
    (void)a3;
    (void)a4;
    (void)a5;
    return 0;
}

static int bionic_sched_getaffinity(int pid, size_t cpusetsize, void *mask) {
    (void)pid;
    if(mask == NULL || cpusetsize == 0) {
        return -1;
    }
    memset(mask, 0, cpusetsize);
    long ncpu = sysconf(_SC_NPROCESSORS_ONLN);
    if(ncpu < 1) {
        ncpu = 1;
    }
    unsigned char *bytes = (unsigned char *)mask;
    for(long i = 0; i < ncpu && (size_t)(i / 8) < cpusetsize; i++) {
        bytes[i / 8] |= (unsigned char)(1U << (i % 8));
    }
    return 0;
}

static int bionic_sched_cpucount(size_t setsize, const void *set) {
    if(set == NULL) {
        return 0;
    }
    const unsigned char *bytes = (const unsigned char *)set;
    int cnt = 0;
    for(size_t i = 0; i < setsize; i++) {
        cnt += __builtin_popcount((unsigned int)bytes[i]);
    }
    return cnt;
}

static unsigned long bionic_getauxval(unsigned long type) {
    if(type == 6) {
        return (unsigned long)getpagesize();
    }
    if(type == 16) {
        //AT_HWCAP: FP + ASIMD
        return 0x3UL;
    }
    return 0UL;
}

static int bionic_system_property_get(const char *name, char *value) {
    if(value == NULL) {
        return 0;
    }
    if(name != NULL && strcmp(name, "ro.build.version.sdk") == 0) {
        strcpy(value, "33");
        return 2;
    }
    if(name != NULL && strcmp(name, "ro.product.cpu.abi") == 0) {
        strcpy(value, "arm64-v8a");
        return 9;
    }
    value[0] = '\0';
    return 0;
}

static long bionic_syscall(long num, uint64_t a1, uint64_t a2, uint64_t a3,
        uint64_t a4, uint64_t a5, uint64_t a6) {
    (void)a3;
    (void)a4;
    (void)a5;
    (void)a6;
    if(num == 178) {
        //linux arm64 SYS_gettid
        uint64_t tid = 0;
        pthread_threadid_np(NULL, &tid);
        return (long)tid;
    }
    if(num == 278) {
        //linux arm64 SYS_getrandom
        void *buf = (void *)(uintptr_t)a1;
        size_t len = (size_t)a2;
        if(buf != NULL && len > 0) {
            arc4random_buf(buf, len);
            return (long)len;
        }
        return 0;
    }
    errno = ENOSYS;
    return -1;
}

static int bionic_cxa_atexit(void (*fn)(void *), void *arg, void *dso) {
    (void)fn;
    (void)arg;
    (void)dso;
    return 0;
}

static void bionic_cxa_finalize(void *dso) {
    (void)dso;
}

static int bionic_register_atfork(void (*prepare)(void), void (*parent)(void),
        void (*child)(void), void *dso) {
    (void)prepare;
    (void)parent;
    (void)child;
    (void)dso;
    return 0;
}

static int bionic_dl_iterate_phdr(int (*cb)(void *, size_t, void *), void *data) {
    return elf_iterate_phdr(cb, data);
}

static void bionic_openlog(const char *ident, int option, int facility) {
    (void)ident;
    (void)option;
    (void)facility;
}

static void bionic_closelog(void) {
}

static void bionic_android_set_abort_message(const char *msg) {
    if(msg != NULL) {
        fprintf(stderr, "[NDK abort] %s\n", msg);
    }
}

static void bionic_stack_chk_fail(void) {
    fprintf(stderr, "[NDK] __stack_chk_fail triggered\n");
    abort();
}

static void *bionic_dlopen(const char *filename, int flags) {
    if(filename == NULL) {
        return (void *)(uintptr_t)1;
    }
    if(strcmp(filename, "libc.so") == 0 || strcmp(filename, "libm.so") == 0
            || strcmp(filename, "libdl.so") == 0 || strcmp(filename, "liblog.so") == 0
            || strcmp(filename, "libandroid.so") == 0 || strcmp(filename, "libEGL.so") == 0
            || strcmp(filename, "libGLESv2.so") == 0 || strcmp(filename, "libGLESv3.so") == 0
            || strcmp(filename, "libGLESv1_CM.so") == 0) {
        return (void *)(uintptr_t)1;
    }
    if(g_elf_dlopen != NULL) {
        void *mod = g_elf_dlopen(filename, flags);
        if(mod != NULL) {
            return mod;
        }
    }
    return dlopen(filename, flags);
}

static void *bionic_dlsym(void *handle, const char *symbol) {
    if(symbol == NULL) {
        return NULL;
    }
    if(handle == NULL || handle == (void *)(uintptr_t)1 || handle == RTLD_DEFAULT) {
        return bionic_resolve_symbol(symbol);
    }
    if(g_elf_dlsym != NULL) {
        void *sym = g_elf_dlsym(handle, symbol);
        if(sym != NULL) {
            return sym;
        }
    }
    return dlsym(handle, symbol);
}

static int bionic_dlclose(void *handle) {
    (void)handle;
    return 0;
}

static const char *bionic_dlerror(void) {
    return dlerror();
}

static intptr_t bionic_unresolved_stub(void) {
    return 0;
}

static int64_t bionic_lseek64(int fd, int64_t off, int whence) {
    return (int64_t)lseek(fd, (off_t)off, whence);
}

static size_t bionic_strlen_chk(const char *s, size_t max) {
    (void)max;
    return strlen(s);
}

static size_t bionic_ctype_get_mb_cur_max(void) {
    return (size_t)MB_CUR_MAX;
}

static int bionic_open_2(const char *path, int lflags) {
    return bionic_open(path, lflags, 0);
}

static ssize_t bionic_read(int fd, void *buf, size_t count);

static ssize_t bionic_read_chk(int fd, void *buf, size_t n, size_t buflen) {
    (void)buflen;
    return bionic_read(fd, buf, n);
}

static void bionic_sincos(double x, double *s, double *c) {
    if(s != NULL) {
        *s = sin(x);
    }
    if(c != NULL) {
        *c = cos(x);
    }
}

static void bionic_sincosf(float x, float *s, float *c) {
    if(s != NULL) {
        *s = sinf(x);
    }
    if(c != NULL) {
        *c = cosf(x);
    }
}

static ssize_t bionic_readlink(const char *path, char *buf, size_t bufsiz) {
    if(path != NULL && buf != NULL && strncmp(path, "/proc/", 6) == 0) {
        const char *fd_part = strstr(path + 6, "/fd/");
        if(fd_part != NULL) {
            char *endp = NULL;
            long fd = strtol(fd_part + 4, &endp, 10);
            if(endp != fd_part + 4 && *endp == '\0' && fd >= 0) {
                char resolved[PATH_MAX];
                if(fcntl((int)fd, F_GETPATH, resolved) == 0) {
                    size_t len = strlen(resolved);
                    size_t copy = len < bufsiz ? len : bufsiz;
                    if(copy > 0) {
                        memcpy(buf, resolved, copy);
                    }
                    return (ssize_t)copy;
                }
                sync_bionic_errno();
                return -1;
            }
        }
    }
    ssize_t n = readlink(path, buf, bufsiz);
    if(n < 0) {
        sync_bionic_errno();
    }
    return n;
}

static ssize_t bionic_readlink_chk(const char *path, char *buf, size_t len, size_t buflen) {
    return bionic_readlink(path, buf, len < buflen ? len : buflen);
}

static void *bionic_mremap(void *old_addr, size_t old_size, size_t new_size, int flags) {
    (void)old_addr;
    (void)old_size;
    (void)new_size;
    (void)flags;
    set_bionic_errno(ENOSYS);
    return MAP_FAILED;
}

static int bionic_enosys_neg1(void) {
    set_bionic_errno(ENOSYS);
    return -1;
}

#define MAX_EVENTFDS 64
typedef struct {
    int in_use;
    int rfd;
    int wfd;
    uint64_t counter;
    int nonblock;
} bionic_efd_entry;

static bionic_efd_entry g_efds[MAX_EVENTFDS];
static pthread_mutex_t g_efd_lock = PTHREAD_MUTEX_INITIALIZER;
static volatile int g_eventfd_active = 0;

static int bionic_eventfd(unsigned int initval, int flags) {
    int pfd[2];
    if(pipe(pfd) != 0) {
        sync_bionic_errno();
        return -1;
    }
    fcntl(pfd[0], F_SETFD, FD_CLOEXEC);
    fcntl(pfd[1], F_SETFD, FD_CLOEXEC);
    int rfl = fcntl(pfd[0], F_GETFL, 0);
    if(rfl >= 0) {
        fcntl(pfd[0], F_SETFL, rfl | O_NONBLOCK);
    }
    int wfl = fcntl(pfd[1], F_GETFL, 0);
    if(wfl >= 0) {
        fcntl(pfd[1], F_SETFL, wfl | O_NONBLOCK);
    }
    int nonblock = (flags & 04000) != 0;

    pthread_mutex_lock(&g_efd_lock);
    int slot = -1;
    for(int i = 0; i < MAX_EVENTFDS; i++) {
        if(!g_efds[i].in_use) {
            slot = i;
            break;
        }
    }
    if(slot < 0) {
        pthread_mutex_unlock(&g_efd_lock);
        close(pfd[0]);
        close(pfd[1]);
        set_bionic_errno(EMFILE);
        return -1;
    }
    g_efds[slot].in_use = 1;
    g_efds[slot].rfd = pfd[0];
    g_efds[slot].wfd = pfd[1];
    g_efds[slot].counter = (uint64_t)initval;
    g_efds[slot].nonblock = nonblock;
    g_eventfd_active++;
    if(initval > 0) {
        uint8_t b = 1;
        ssize_t ignored = write(pfd[1], &b, 1);
        (void)ignored;
    }
    pthread_mutex_unlock(&g_efd_lock);
    return pfd[0];
}

static int find_efd_slot_locked(int fd) {
    for(int i = 0; i < MAX_EVENTFDS; i++) {
        if(g_efds[i].in_use && g_efds[i].rfd == fd) {
            return i;
        }
    }
    return -1;
}

static ssize_t bionic_read(int fd, void *buf, size_t count) {
    if(g_eventfd_active == 0) {
        ssize_t r = read(fd, buf, count);
        if(r < 0) {
            sync_bionic_errno();
        }
        return r;
    }
    for(;;) {
        pthread_mutex_lock(&g_efd_lock);
        int slot = find_efd_slot_locked(fd);
        if(slot < 0) {
            pthread_mutex_unlock(&g_efd_lock);
            ssize_t r = read(fd, buf, count);
            if(r < 0) {
                sync_bionic_errno();
            }
            return r;
        }
        if(count < 8 || buf == NULL) {
            pthread_mutex_unlock(&g_efd_lock);
            set_bionic_errno(EINVAL);
            return -1;
        }
        if(g_efds[slot].counter > 0) {
            uint64_t val = g_efds[slot].counter;
            g_efds[slot].counter = 0;
            uint8_t drain[64];
            while(read(g_efds[slot].rfd, drain, sizeof(drain)) > 0) {
            }
            pthread_mutex_unlock(&g_efd_lock);
            memcpy(buf, &val, 8);
            return 8;
        }
        int nonblock = g_efds[slot].nonblock;
        pthread_mutex_unlock(&g_efd_lock);
        if(nonblock) {
            set_bionic_errno(EAGAIN);
            return -1;
        }
        struct pollfd pfd;
        pfd.fd = fd;
        pfd.events = POLLIN;
        pfd.revents = 0;
        if(poll(&pfd, 1, -1) < 0 && errno != EINTR) {
            sync_bionic_errno();
            return -1;
        }
    }
}

static ssize_t bionic_write(int fd, const void *buf, size_t count) {
    if(g_eventfd_active == 0) {
        ssize_t w = write(fd, buf, count);
        if(w < 0) {
            sync_bionic_errno();
        }
        return w;
    }
    pthread_mutex_lock(&g_efd_lock);
    int slot = find_efd_slot_locked(fd);
    if(slot < 0) {
        pthread_mutex_unlock(&g_efd_lock);
        ssize_t w = write(fd, buf, count);
        if(w < 0) {
            sync_bionic_errno();
        }
        return w;
    }
    if(count < 8 || buf == NULL) {
        pthread_mutex_unlock(&g_efd_lock);
        set_bionic_errno(EINVAL);
        return -1;
    }
    uint64_t add = 0;
    memcpy(&add, buf, 8);
    uint64_t prev = g_efds[slot].counter;
    g_efds[slot].counter += add;
    if(prev == 0 && add > 0) {
        uint8_t b = 1;
        ssize_t ignored = write(g_efds[slot].wfd, &b, 1);
        (void)ignored;
    }
    pthread_mutex_unlock(&g_efd_lock);
    return 8;
}

static int bionic_close(int fd) {
    if(g_eventfd_active > 0) {
        pthread_mutex_lock(&g_efd_lock);
        int slot = find_efd_slot_locked(fd);
        if(slot >= 0) {
            int wfd = g_efds[slot].wfd;
            g_efds[slot].in_use = 0;
            g_eventfd_active--;
            pthread_mutex_unlock(&g_efd_lock);
            close(wfd);
            int rc = close(fd);
            if(rc < 0) {
                sync_bionic_errno();
            }
            return rc;
        }
        pthread_mutex_unlock(&g_efd_lock);
    }
    int rc = close(fd);
    if(rc < 0) {
        sync_bionic_errno();
    }
    return rc;
}

//linux aarch64 struct epoll_event layout (16 bytes, data at offset 8)
typedef struct {
    uint32_t events;
    uint32_t _pad;
    uint64_t data;
} linux_epoll_event;

#define LINUX_EPOLLIN 0x001U
#define LINUX_EPOLLOUT 0x004U
#define LINUX_EPOLLERR 0x008U
#define LINUX_EPOLLHUP 0x010U
#define LINUX_EPOLLRDHUP 0x2000U
#define LINUX_EPOLLONESHOT 0x40000000U
#define LINUX_EPOLLET 0x80000000U
#define LINUX_EPOLL_CTL_ADD 1
#define LINUX_EPOLL_CTL_DEL 2
#define LINUX_EPOLL_CTL_MOD 3

static int bionic_epoll_create(int size) {
    (void)size;
    int kq = kqueue();
    if(kq >= 0) {
        fcntl(kq, F_SETFD, FD_CLOEXEC);
    } else {
        sync_bionic_errno();
    }
    return kq;
}

static int bionic_epoll_create1(int flags) {
    (void)flags;
    return bionic_epoll_create(1);
}

static int bionic_epoll_ctl(int epfd, int op, int fd, linux_epoll_event *ev) {
    struct kevent kev;
    if(op == LINUX_EPOLL_CTL_DEL) {
        EV_SET(&kev, fd, EVFILT_READ, EV_DELETE, 0, 0, NULL);
        kevent(epfd, &kev, 1, NULL, 0, NULL);
        EV_SET(&kev, fd, EVFILT_WRITE, EV_DELETE, 0, 0, NULL);
        kevent(epfd, &kev, 1, NULL, 0, NULL);
        return 0;
    }
    if((op == LINUX_EPOLL_CTL_ADD || op == LINUX_EPOLL_CTL_MOD) && ev != NULL) {
        uint16_t extra = 0;
        if(ev->events & LINUX_EPOLLET) {
            extra |= EV_CLEAR;
        }
        if(ev->events & LINUX_EPOLLONESHOT) {
            extra |= EV_ONESHOT;
        }
        void *udata = (void *)(uintptr_t)ev->data;
        if(ev->events & LINUX_EPOLLIN) {
            EV_SET(&kev, fd, EVFILT_READ, EV_ADD | EV_ENABLE | extra, 0, 0, udata);
            kevent(epfd, &kev, 1, NULL, 0, NULL);
        } else if(op == LINUX_EPOLL_CTL_MOD) {
            EV_SET(&kev, fd, EVFILT_READ, EV_DELETE, 0, 0, NULL);
            kevent(epfd, &kev, 1, NULL, 0, NULL);
        }
        if(ev->events & LINUX_EPOLLOUT) {
            EV_SET(&kev, fd, EVFILT_WRITE, EV_ADD | EV_ENABLE | extra, 0, 0, udata);
            kevent(epfd, &kev, 1, NULL, 0, NULL);
        } else if(op == LINUX_EPOLL_CTL_MOD) {
            EV_SET(&kev, fd, EVFILT_WRITE, EV_DELETE, 0, 0, NULL);
            kevent(epfd, &kev, 1, NULL, 0, NULL);
        }
        return 0;
    }
    set_bionic_errno(EINVAL);
    return -1;
}

static int bionic_epoll_wait(int epfd, linux_epoll_event *events, int maxevents, int timeout_ms) {
    if(events == NULL || maxevents < 1) {
        set_bionic_errno(EINVAL);
        return -1;
    }
    int cap = maxevents > 128 ? 128 : maxevents;
    struct kevent kevs[128];
    struct timespec ts;
    struct timespec *tsp = NULL;
    if(timeout_ms >= 0) {
        ts.tv_sec = timeout_ms / 1000;
        ts.tv_nsec = (long)(timeout_ms % 1000) * 1000000L;
        tsp = &ts;
    }
    int n = kevent(epfd, NULL, 0, kevs, cap, tsp);
    if(n < 0) {
        sync_bionic_errno();
        return -1;
    }
    for(int i = 0; i < n; i++) {
        uint32_t evmask = 0;
        if(kevs[i].filter == EVFILT_READ) {
            evmask |= LINUX_EPOLLIN;
        } else if(kevs[i].filter == EVFILT_WRITE) {
            evmask |= LINUX_EPOLLOUT;
        }
        if(kevs[i].flags & EV_EOF) {
            evmask |= LINUX_EPOLLHUP | LINUX_EPOLLRDHUP;
        }
        if(kevs[i].flags & EV_ERROR) {
            evmask |= LINUX_EPOLLERR;
        }
        events[i].events = evmask;
        events[i]._pad = 0;
        events[i].data = (uint64_t)(uintptr_t)kevs[i].udata;
    }
    return n;
}

typedef struct {
    uint64_t st_dev;
    uint64_t st_ino;
    uint32_t st_mode;
    uint32_t st_nlink;
    uint32_t st_uid;
    uint32_t st_gid;
    uint64_t st_rdev;
    uint64_t __pad1;
    int64_t st_size;
    int32_t st_blksize;
    int32_t __pad2;
    int64_t st_blocks;
    int64_t st_atime_sec;
    int64_t st_atime_nsec;
    int64_t st_mtime_sec;
    int64_t st_mtime_nsec;
    int64_t st_ctime_sec;
    int64_t st_ctime_nsec;
    uint32_t __unused4;
    uint32_t __unused5;
} bionic_stat;

_Static_assert(sizeof(bionic_stat) == 128, "bionic_stat size mismatch");

static void copy_darwin_to_bionic_stat(const struct stat *src, bionic_stat *dst) {
    memset(dst, 0, sizeof(*dst));
    dst->st_dev = (uint64_t)src->st_dev;
    dst->st_ino = (uint64_t)src->st_ino;
    dst->st_mode = (uint32_t)src->st_mode;
    dst->st_nlink = (uint32_t)src->st_nlink;
    dst->st_uid = (uint32_t)src->st_uid;
    dst->st_gid = (uint32_t)src->st_gid;
    dst->st_rdev = (uint64_t)src->st_rdev;
    dst->st_size = (int64_t)src->st_size;
    dst->st_blksize = (int32_t)src->st_blksize;
    dst->st_blocks = (int64_t)src->st_blocks;
    dst->st_atime_sec = (int64_t)src->st_atimespec.tv_sec;
    dst->st_atime_nsec = (int64_t)src->st_atimespec.tv_nsec;
    dst->st_mtime_sec = (int64_t)src->st_mtimespec.tv_sec;
    dst->st_mtime_nsec = (int64_t)src->st_mtimespec.tv_nsec;
    dst->st_ctime_sec = (int64_t)src->st_ctimespec.tv_sec;
    dst->st_ctime_nsec = (int64_t)src->st_ctimespec.tv_nsec;
}

static int bionic_stat_fn(const char *path, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct stat st;
    if(stat(path, &st) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_stat(&st, (bionic_stat *)buf);
    return 0;
}

static int bionic_fstat_fn(int fd, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct stat st;
    if(fstat(fd, &st) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_stat(&st, (bionic_stat *)buf);
    return 0;
}

static int bionic_lstat_fn(const char *path, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct stat st;
    if(lstat(path, &st) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_stat(&st, (bionic_stat *)buf);
    return 0;
}

static int bionic_fstatat_fn(int dirfd, const char *path, void *buf, int flags) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    int darwin_dirfd = (dirfd == -100) ? AT_FDCWD : dirfd;
    int darwin_flags = 0;
    if(flags & 0x100) {
        darwin_flags |= AT_SYMLINK_NOFOLLOW;
    }
    struct stat st;
    if(fstatat(darwin_dirfd, path, &st, darwin_flags) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_stat(&st, (bionic_stat *)buf);
    return 0;
}

typedef struct {
    uint64_t f_type;
    uint64_t f_bsize;
    uint64_t f_blocks;
    uint64_t f_bfree;
    uint64_t f_bavail;
    uint64_t f_files;
    uint64_t f_ffree;
    int32_t f_fsid[2];
    uint64_t f_namelen;
    uint64_t f_frsize;
    uint64_t f_flags;
    uint64_t f_spare[4];
} bionic_statfs;

_Static_assert(sizeof(bionic_statfs) == 120, "bionic_statfs size mismatch");

static void copy_darwin_to_bionic_statfs(const struct statfs *src, bionic_statfs *dst) {
    memset(dst, 0, sizeof(*dst));
    dst->f_type = (uint64_t)src->f_type;
    dst->f_bsize = (uint64_t)src->f_bsize;
    dst->f_blocks = (uint64_t)src->f_blocks;
    dst->f_bfree = (uint64_t)src->f_bfree;
    dst->f_bavail = (uint64_t)src->f_bavail;
    dst->f_files = (uint64_t)src->f_files;
    dst->f_ffree = (uint64_t)src->f_ffree;
    dst->f_fsid[0] = src->f_fsid.val[0];
    dst->f_fsid[1] = src->f_fsid.val[1];
    dst->f_namelen = 255;
    dst->f_frsize = (uint64_t)src->f_bsize;
    dst->f_flags = (uint64_t)src->f_flags;
}

static int bionic_statfs_fn(const char *path, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct statfs sf;
    if(statfs(path, &sf) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_statfs(&sf, (bionic_statfs *)buf);
    return 0;
}

static int bionic_fstatfs_fn(int fd, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct statfs sf;
    if(fstatfs(fd, &sf) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_statfs(&sf, (bionic_statfs *)buf);
    return 0;
}

typedef struct {
    uint64_t f_bsize;
    uint64_t f_frsize;
    uint64_t f_blocks;
    uint64_t f_bfree;
    uint64_t f_bavail;
    uint64_t f_files;
    uint64_t f_ffree;
    uint64_t f_favail;
    uint64_t f_fsid;
    uint64_t f_flag;
    uint64_t f_namemax;
    uint32_t __f_reserved[6];
} bionic_statvfs;

_Static_assert(sizeof(bionic_statvfs) == 112, "bionic_statvfs size mismatch");

static void copy_darwin_to_bionic_statvfs(const struct statvfs *src, bionic_statvfs *dst) {
    memset(dst, 0, sizeof(*dst));
    dst->f_bsize = (uint64_t)src->f_bsize;
    dst->f_frsize = (uint64_t)src->f_frsize;
    dst->f_blocks = (uint64_t)src->f_blocks;
    dst->f_bfree = (uint64_t)src->f_bfree;
    dst->f_bavail = (uint64_t)src->f_bavail;
    dst->f_files = (uint64_t)src->f_files;
    dst->f_ffree = (uint64_t)src->f_ffree;
    dst->f_favail = (uint64_t)src->f_favail;
    dst->f_fsid = (uint64_t)src->f_fsid;
    dst->f_flag = (uint64_t)src->f_flag;
    dst->f_namemax = (uint64_t)src->f_namemax;
}

static int bionic_statvfs_fn(const char *path, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct statvfs sv;
    if(statvfs(path, &sv) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_statvfs(&sv, (bionic_statvfs *)buf);
    return 0;
}

static int bionic_fstatvfs_fn(int fd, void *buf) {
    if(buf == NULL) {
        set_bionic_errno(EFAULT);
        return -1;
    }
    struct statvfs sv;
    if(fstatvfs(fd, &sv) != 0) {
        sync_bionic_errno();
        return -1;
    }
    copy_darwin_to_bionic_statvfs(&sv, (bionic_statvfs *)buf);
    return 0;
}

typedef struct {
    uint64_t d_ino;
    int64_t d_off;
    uint16_t d_reclen;
    uint8_t d_type;
    char d_name[256];
} bionic_dirent;

_Static_assert(offsetof(bionic_dirent, d_name) == 19, "bionic_dirent d_name offset mismatch");
_Static_assert(sizeof(bionic_dirent) == 280, "bionic_dirent size mismatch");

typedef struct {
    DIR *real;
    bionic_dirent ent;
} bionic_dir;

static void *bionic_opendir(const char *name) {
    DIR *d = opendir(name);
    if(d == NULL) {
        sync_bionic_errno();
        return NULL;
    }
    bionic_dir *bd = (bionic_dir *)calloc(1, sizeof(bionic_dir));
    if(bd == NULL) {
        closedir(d);
        set_bionic_errno(ENOMEM);
        return NULL;
    }
    bd->real = d;
    return bd;
}

static void *bionic_fdopendir(int fd) {
    DIR *d = fdopendir(fd);
    if(d == NULL) {
        sync_bionic_errno();
        return NULL;
    }
    bionic_dir *bd = (bionic_dir *)calloc(1, sizeof(bionic_dir));
    if(bd == NULL) {
        closedir(d);
        set_bionic_errno(ENOMEM);
        return NULL;
    }
    bd->real = d;
    return bd;
}

static void *bionic_readdir(void *dirp) {
    if(dirp == NULL) {
        set_bionic_errno(EBADF);
        return NULL;
    }
    bionic_dir *bd = (bionic_dir *)dirp;
    errno = 0;
    struct dirent *de = readdir(bd->real);
    if(de == NULL) {
        if(errno != 0) {
            sync_bionic_errno();
        }
        return NULL;
    }
    memset(&bd->ent, 0, sizeof(bd->ent));
    bd->ent.d_ino = (uint64_t)de->d_ino;
    bd->ent.d_off = 0;
    bd->ent.d_reclen = (uint16_t)sizeof(bionic_dirent);
    bd->ent.d_type = (uint8_t)de->d_type;
    size_t nlen = strlen(de->d_name);
    if(nlen >= sizeof(bd->ent.d_name)) {
        nlen = sizeof(bd->ent.d_name) - 1;
    }
    memcpy(bd->ent.d_name, de->d_name, nlen);
    bd->ent.d_name[nlen] = '\0';
    return &bd->ent;
}

static int bionic_closedir(void *dirp) {
    if(dirp == NULL) {
        set_bionic_errno(EBADF);
        return -1;
    }
    bionic_dir *bd = (bionic_dir *)dirp;
    int rc = closedir(bd->real);
    if(rc != 0) {
        sync_bionic_errno();
    }
    free(bd);
    return rc;
}

static int bionic_dirfd(void *dirp) {
    if(dirp == NULL) {
        set_bionic_errno(EINVAL);
        return -1;
    }
    bionic_dir *bd = (bionic_dir *)dirp;
    int fd = dirfd(bd->real);
    if(fd < 0) {
        sync_bionic_errno();
    }
    return fd;
}

static void bionic_rewinddir(void *dirp) {
    if(dirp != NULL) {
        rewinddir(((bionic_dir *)dirp)->real);
    }
}

static char *bionic_strchr_chk(const char *s, int c, size_t s_len) {
    (void)s_len;
    return strchr(s, c);
}

static char *bionic_strrchr_chk(const char *s, int c, size_t s_len) {
    (void)s_len;
    return strrchr(s, c);
}

typedef struct {
    const char *name;
    void *addr;
} shim_entry;

static const shim_entry g_shims[] = {
    {"__sF", (void *)bionic_sF},
    {"__errno", (void *)bionic_errno_fn},
    {"strerror_r", (void *)bionic_strerror_r},
    {"strerror", (void *)bionic_strerror},
    {"__cxa_atexit", (void *)bionic_cxa_atexit},
    {"__cxa_finalize", (void *)bionic_cxa_finalize},
    {"__register_atfork", (void *)bionic_register_atfork},
    {"__stack_chk_fail", (void *)bionic_stack_chk_fail},
    {"__android_log_print", (void *)bionic_android_log_print},
    {"__android_log_vprint", (void *)bionic_android_log_vprint},
    {"__android_log_write", (void *)bionic_android_log_write},
    {"android_set_abort_message", (void *)bionic_android_set_abort_message},
    {"snprintf", (void *)bionic_snprintf},
    {"vsnprintf", (void *)bionic_vsnprintf},
    {"sprintf", (void *)bionic_sprintf},
    {"fprintf", (void *)bionic_fprintf},
    {"vfprintf", (void *)bionic_vfprintf},
    {"printf", (void *)bionic_printf},
    {"vasprintf", (void *)bionic_vasprintf},
    {"asprintf", (void *)bionic_asprintf},
    {"sscanf", (void *)bionic_sscanf},
    {"syslog", (void *)bionic_syslog},
    {"openlog", (void *)bionic_openlog},
    {"closelog", (void *)bionic_closelog},
    {"fopen", (void *)bionic_fopen},
    {"fdopen", (void *)bionic_fdopen},
    {"fclose", (void *)bionic_fclose},
    {"fread", (void *)bionic_fread},
    {"fwrite", (void *)bionic_fwrite},
    {"fseek", (void *)bionic_fseek},
    {"fseeko", (void *)bionic_fseeko},
    {"ftell", (void *)bionic_ftell},
    {"ftello", (void *)bionic_ftello},
    {"fflush", (void *)bionic_fflush},
    {"fileno", (void *)bionic_fileno},
    {"clearerr", (void *)bionic_clearerr},
    {"feof", (void *)bionic_feof},
    {"ferror", (void *)bionic_ferror},
    {"fputs", (void *)bionic_fputs},
    {"fputc", (void *)bionic_fputc},
    {"fgets", (void *)bionic_fgets},
    {"fgetc", (void *)bionic_fgetc},
    {"getc", (void *)bionic_fgetc},
    {"ungetc", (void *)bionic_ungetc},
    {"open", (void *)bionic_open},
    {"openat", (void *)bionic_openat},
    {"clock_gettime", (void *)bionic_clock_gettime},
    {"prctl", (void *)bionic_prctl},
    {"sched_getaffinity", (void *)bionic_sched_getaffinity},
    {"__sched_cpucount", (void *)bionic_sched_cpucount},
    {"getauxval", (void *)bionic_getauxval},
    {"__system_property_get", (void *)bionic_system_property_get},
    {"syscall", (void *)bionic_syscall},
    {"dl_iterate_phdr", (void *)bionic_dl_iterate_phdr},
    {"dlopen", (void *)bionic_dlopen},
    {"dlsym", (void *)bionic_dlsym},
    {"dlclose", (void *)bionic_dlclose},
    {"dlerror", (void *)bionic_dlerror},
    {"pthread_mutexattr_init", (void *)bionic_pthread_mutexattr_init},
    {"pthread_mutexattr_destroy", (void *)bionic_pthread_mutexattr_destroy},
    {"pthread_mutexattr_settype", (void *)bionic_pthread_mutexattr_settype},
    {"pthread_mutex_init", (void *)bionic_pthread_mutex_init},
    {"pthread_mutex_destroy", (void *)bionic_pthread_mutex_destroy},
    {"pthread_mutex_lock", (void *)bionic_pthread_mutex_lock},
    {"pthread_mutex_trylock", (void *)bionic_pthread_mutex_trylock},
    {"pthread_mutex_unlock", (void *)bionic_pthread_mutex_unlock},
    {"pthread_cond_init", (void *)bionic_pthread_cond_init},
    {"pthread_cond_destroy", (void *)bionic_pthread_cond_destroy},
    {"pthread_cond_wait", (void *)bionic_pthread_cond_wait},
    {"pthread_cond_timedwait", (void *)bionic_pthread_cond_timedwait},
    {"pthread_cond_signal", (void *)bionic_pthread_cond_signal},
    {"pthread_cond_broadcast", (void *)bionic_pthread_cond_broadcast},
    {"pthread_rwlock_init", (void *)bionic_pthread_rwlock_init},
    {"pthread_rwlock_destroy", (void *)bionic_pthread_rwlock_destroy},
    {"pthread_rwlock_rdlock", (void *)bionic_pthread_rwlock_rdlock},
    {"pthread_rwlock_tryrdlock", (void *)bionic_pthread_rwlock_tryrdlock},
    {"pthread_rwlock_wrlock", (void *)bionic_pthread_rwlock_wrlock},
    {"pthread_rwlock_trywrlock", (void *)bionic_pthread_rwlock_trywrlock},
    {"pthread_rwlock_unlock", (void *)bionic_pthread_rwlock_unlock},
    {"pthread_once", (void *)bionic_pthread_once},
    {"pthread_key_create", (void *)bionic_pthread_key_create},
    {"pthread_key_delete", (void *)bionic_pthread_key_delete},
    {"pthread_getspecific", (void *)bionic_pthread_getspecific},
    {"pthread_setspecific", (void *)bionic_pthread_setspecific},
    {"pthread_create", (void *)bionic_pthread_create},
    {"pthread_attr_init", (void *)bionic_pthread_attr_init},
    {"pthread_attr_destroy", (void *)bionic_pthread_attr_destroy},
    {"pthread_attr_setdetachstate", (void *)bionic_pthread_attr_setdetachstate},
    {"pthread_join", (void *)pthread_join},
    {"pthread_detach", (void *)pthread_detach},
    {"pthread_self", (void *)pthread_self},
    {"pthread_equal", (void *)pthread_equal},
    {"lseek64", (void *)bionic_lseek64},
    {"__strlen_chk", (void *)bionic_strlen_chk},
    {"__ctype_get_mb_cur_max", (void *)bionic_ctype_get_mb_cur_max},
    {"__open_2", (void *)bionic_open_2},
    {"__read_chk", (void *)bionic_read_chk},
    {"sincos", (void *)bionic_sincos},
    {"sincosf", (void *)bionic_sincosf},
    {"readlink", (void *)bionic_readlink},
    {"__readlink_chk", (void *)bionic_readlink_chk},
    {"mremap", (void *)bionic_mremap},
    {"epoll_create", (void *)bionic_epoll_create},
    {"epoll_create1", (void *)bionic_epoll_create1},
    {"epoll_ctl", (void *)bionic_epoll_ctl},
    {"epoll_wait", (void *)bionic_epoll_wait},
    {"eventfd", (void *)bionic_eventfd},
    {"read", (void *)bionic_read},
    {"write", (void *)bionic_write},
    {"close", (void *)bionic_close},
    {"stat", (void *)bionic_stat_fn},
    {"stat64", (void *)bionic_stat_fn},
    {"fstat", (void *)bionic_fstat_fn},
    {"fstat64", (void *)bionic_fstat_fn},
    {"lstat", (void *)bionic_lstat_fn},
    {"lstat64", (void *)bionic_lstat_fn},
    {"fstatat", (void *)bionic_fstatat_fn},
    {"fstatat64", (void *)bionic_fstatat_fn},
    {"statfs", (void *)bionic_statfs_fn},
    {"statfs64", (void *)bionic_statfs_fn},
    {"fstatfs", (void *)bionic_fstatfs_fn},
    {"fstatfs64", (void *)bionic_fstatfs_fn},
    {"statvfs", (void *)bionic_statvfs_fn},
    {"statvfs64", (void *)bionic_statvfs_fn},
    {"fstatvfs", (void *)bionic_fstatvfs_fn},
    {"fstatvfs64", (void *)bionic_fstatvfs_fn},
    {"opendir", (void *)bionic_opendir},
    {"fdopendir", (void *)bionic_fdopendir},
    {"readdir", (void *)bionic_readdir},
    {"readdir64", (void *)bionic_readdir},
    {"closedir", (void *)bionic_closedir},
    {"dirfd", (void *)bionic_dirfd},
    {"rewinddir", (void *)bionic_rewinddir},
    {"__strchr_chk", (void *)bionic_strchr_chk},
    {"__strrchr_chk", (void *)bionic_strrchr_chk},
    {"fcntl", (void *)bionic_fcntl},
    {"fcntl64", (void *)bionic_fcntl},
    {NULL, NULL}
};

void *bionic_resolve_symbol(const char *name) {
    if(name == NULL) {
        return NULL;
    }
    for(int i = 0; g_shims[i].name != NULL; i++) {
        if(strcmp(g_shims[i].name, name) == 0) {
            return g_shims[i].addr;
        }
    }
    void *gl_sym = bionic_resolve_gl_symbol(name);
    if(gl_sym != NULL) {
        return gl_sym;
    }
    if(g_elf_lookup != NULL) {
        void *elf_sym = g_elf_lookup(name);
        if(elf_sym != NULL) {
            return elf_sym;
        }
    }
    void *sys = dlsym(RTLD_DEFAULT, name);
    if(sys != NULL) {
        return sys;
    }
    fprintf(stderr, "[mapk-elf] Warning: unresolved Bionic symbol '%s'\n", name);
    return (void *)bionic_unresolved_stub;
}
