#ifndef MAPK_BIONIC_SHIM_H
#define MAPK_BIONIC_SHIM_H

#include <stddef.h>

typedef void *(*bionic_elf_lookup_fn)(const char *name);
typedef void *(*bionic_dlopen_fn)(const char *name, int flags);
typedef void *(*bionic_dlsym_fn)(void *handle, const char *name);

void bionic_register_elf_resolver(bionic_elf_lookup_fn lookup_fn,
    bionic_dlopen_fn dlopen_fn, bionic_dlsym_fn dlsym_fn);
void *bionic_resolve_symbol(const char *name);

#endif
