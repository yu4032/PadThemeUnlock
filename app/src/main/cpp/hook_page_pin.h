#ifndef PTU_HOOK_PAGE_PIN_H
#define PTU_HOOK_PAGE_PIN_H

#include <errno.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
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
enum ptu_pin_state {
    PTU_PIN_PENDING = 0,
    PTU_PIN_LOCKED = 1,
    PTU_PIN_CHANGED = 2,
};

struct ptu_patch_record {
    uintptr_t site;
    uint8_t bytes[PTU_HOOK_PATCH_BYTES];
    enum ptu_pin_state state;
};

/* Caller owns the install lock; the launcher AOT/Rust libraries live for the
 * process lifetime. Only read the original recorded patch, never rewrite it. */
static inline enum ptu_pin_state ptu_retry_patch(struct ptu_patch_record *record)
{
    if (record->state != PTU_PIN_PENDING) return record->state;
    if (memcmp((const void *)record->site, record->bytes, sizeof record->bytes) != 0) {
        return record->state = PTU_PIN_CHANGED;
    }
    if (!ptu_pin_hook_site(record->site)) return PTU_PIN_PENDING;
    /* A concurrent discard before mlock completed must not be reported as
     * a successfully pinned hook. Do not munlock pages shared with LiquidDock. */
    if (memcmp((const void *)record->site, record->bytes, sizeof record->bytes) != 0) {
        return record->state = PTU_PIN_CHANGED;
    }
    return record->state = PTU_PIN_LOCKED;
}

static inline enum ptu_pin_state ptu_record_patch(struct ptu_patch_record *record,
                                                 uintptr_t site)
{
    record->site = site;
    memcpy(record->bytes, (const void *)site, sizeof record->bytes);
    record->state = PTU_PIN_PENDING;
    return ptu_retry_patch(record);
}
#endif
