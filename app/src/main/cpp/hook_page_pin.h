#ifndef PTU_HOOK_PAGE_PIN_H
#define PTU_HOOK_PAGE_PIN_H

#include <errno.h>
#include <stddef.h>
#include <stdint.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <unistd.h>

/* Match LiquidDock's bounded budget, but never lower another module's limit. */
#define PTU_MEMLOCK_TARGET (4u * 1024u * 1024u)
#define PTU_HOOK_PATCH_BYTES 16u

static inline void ptu_raise_memlock_soft(void)
{
    struct rlimit lim;
    if (getrlimit(RLIMIT_MEMLOCK, &lim) != 0) return;
    rlim_t target = PTU_MEMLOCK_TARGET;
    if (lim.rlim_max != RLIM_INFINITY && lim.rlim_max < target)
        target = lim.rlim_max;
    if (lim.rlim_cur != RLIM_INFINITY && lim.rlim_cur < target) {
        lim.rlim_cur = target;
        (void)setrlimit(RLIMIT_MEMLOCK, &lim);
    }
}

/* Cover the entire 16-byte inline patch, including a second page if needed.
 * Lock BEFORE mutation: a MAP_PRIVATE executable COW patch cannot be discarded
 * with MADV_DONTNEED while its VMA is locked. No whole-library or global locks. */
static inline int ptu_pin_hook_site(uintptr_t site)
{
    const long raw = sysconf(_SC_PAGESIZE);
    if (raw <= 0 || !site || (site & 3u) ||
        site > UINTPTR_MAX - PTU_HOOK_PATCH_BYTES) {
        errno = EINVAL;
        return 0;
    }
    const uintptr_t page = (uintptr_t)raw;
    if (page & (page - 1u)) {
        errno = EINVAL;
        return 0;
    }
    const uintptr_t start = site & ~(page - 1u);
    const uintptr_t last = (site + PTU_HOOK_PATCH_BYTES - 1u) | (page - 1u);
    if (last == UINTPTR_MAX) {
        errno = EOVERFLOW;
        return 0;
    }
    return mlock((void *)start, (size_t)(last + 1u - start)) == 0;
}
/* Return the first failed site without modifying any code bytes. */
static inline uintptr_t ptu_pin_hook_sites(const uintptr_t *sites, size_t count)
{
    ptu_raise_memlock_soft();
    for (size_t i = 0; i < count; ++i) {
        if (sites[i] && !ptu_pin_hook_site(sites[i])) return sites[i];
    }
    return 0;
}
#endif
