#ifndef PADTHEMEUNLOCK_BI_SYMBOL_TABLE_H
#define PADTHEMEUNLOCK_BI_SYMBOL_TABLE_H

/* Bounded ELF64 .gnu_debugdata (XZ mini-debuginfo) symbol table loader and
 * lookup helpers for HyperOS 4 libapp_launcher.so (Rust) and libapp.so (Dart).
 *
 * Host-testable with zero Android runtime dependencies. Callers still validate
 * resolved function prologues/bodies before installing hooks.
 */

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "elf_named_symbol.h"
#include "xz_mini.h"

struct ld_bi_sym_table {
    uint8_t *elf;
    size_t elf_len;
};

static inline void ld_bi_sym_table_free(struct ld_bi_sym_table *t)
{
    if (!t) return;
    free(t->elf);
    t->elf = NULL;
    t->elf_len = 0;
}

static inline bool ld_bi_pread_all(int fd, uint64_t off, void *dst, size_t len)
{
    uint8_t *p = (uint8_t *)dst;
    size_t got = 0;
    while (got < len) {
        ssize_t n = pread(fd, p + got, len - got, (off_t)(off + got));
        if (n <= 0) return false;
        got += (size_t)n;
    }
    return true;
}

/* Load and decompress .gnu_debugdata from an ELF at (entry_off) inside an open fd. */
static inline bool ld_bi_load_debugdata_fd(int fd, size_t file_sz, size_t entry_off,
                                           struct ld_bi_sym_table *out)
{
    if (!out) return false;
    out->elf = NULL;
    out->elf_len = 0;
    if (fd < 0 || entry_off > file_sz || file_sz - entry_off < 64u) return false;

    uint8_t eh[64];
    if (!ld_bi_pread_all(fd, (uint64_t)entry_off, eh, sizeof eh)) return false;
    static const uint8_t kMagic[4] = { 0x7f, 'E', 'L', 'F' };
    if (memcmp(eh, kMagic, 4) != 0 || eh[4] != 2u || eh[5] != 1u || eh[6] != 1u) {
        return false;
    }

    uint64_t e_shoff = 0;
    uint16_t e_shentsize = 0, e_shnum = 0, e_shstrndx = 0;
    memcpy(&e_shoff, eh + 0x28, 8);
    memcpy(&e_shentsize, eh + 0x3a, 2);
    memcpy(&e_shnum, eh + 0x3c, 2);
    memcpy(&e_shstrndx, eh + 0x3e, 2);
    if (!e_shoff || e_shentsize < 64u || e_shnum == 0u || e_shnum > 256u ||
        e_shstrndx >= e_shnum) {
        return false;
    }
    size_t lib_avail = file_sz - entry_off;
    uint64_t sht_bytes_64 = (uint64_t)e_shentsize * e_shnum;
    if (!ld_elf_named_range(lib_avail, e_shoff, sht_bytes_64)) return false;

    uint8_t *sht = (uint8_t *)malloc((size_t)sht_bytes_64);
    if (!sht) return false;
    if (!ld_bi_pread_all(fd, (uint64_t)entry_off + e_shoff, sht, (size_t)sht_bytes_64)) {
        free(sht);
        return false;
    }

    const uint8_t *shstr_hdr = sht + (size_t)e_shstrndx * e_shentsize;
    uint64_t shstr_off = 0, shstr_sz = 0;
    memcpy(&shstr_off, shstr_hdr + 24, 8);
    memcpy(&shstr_sz, shstr_hdr + 32, 8);
    if (!shstr_sz || shstr_sz > 1024u * 1024u ||
        !ld_elf_named_range(lib_avail, shstr_off, shstr_sz)) {
        free(sht);
        return false;
    }
    char *shstr = (char *)malloc((size_t)shstr_sz);
    if (!shstr || !ld_bi_pread_all(fd, (uint64_t)entry_off + shstr_off, shstr, (size_t)shstr_sz)) {
        free(shstr);
        free(sht);
        return false;
    }

    uint64_t dbg_off = 0, dbg_sz = 0;
    for (uint16_t i = 0; i < e_shnum; i++) {
        const uint8_t *sh = sht + (size_t)i * e_shentsize;
        uint32_t sh_name = 0;
        memcpy(&sh_name, sh, 4);
        if ((uint64_t)sh_name >= shstr_sz) continue;
        const char *sname = shstr + sh_name;
        size_t max_len = (size_t)(shstr_sz - sh_name);
        if (!memchr(sname, '\0', max_len)) continue;
        if (strcmp(sname, ".gnu_debugdata") == 0) {
            memcpy(&dbg_off, sh + 24, 8);
            memcpy(&dbg_sz, sh + 32, 8);
            break;
        }
    }
    free(shstr);
    free(sht);

    if (!dbg_off || !dbg_sz || dbg_sz > 8u * 1024u * 1024u ||
        !ld_elf_named_range(lib_avail, dbg_off, dbg_sz)) {
        return false;
    }

    uint8_t *xz_buf = (uint8_t *)malloc((size_t)dbg_sz);
    if (!xz_buf || !ld_bi_pread_all(fd, (uint64_t)entry_off + dbg_off, xz_buf, (size_t)dbg_sz)) {
        free(xz_buf);
        return false;
    }

    bool ok = xz_mini_decompress(xz_buf, (size_t)dbg_sz, &out->elf, &out->elf_len);
    free(xz_buf);
    if (!ok) {
        out->elf = NULL;
        out->elf_len = 0;
    }
    return ok;
}

static inline bool ld_bi_sym_find_unique(const struct ld_bi_sym_table *t, const char *name,
                                         uintptr_t *out_vaddr, size_t *out_size)
{
    if (!t || !t->elf || !t->elf_len) return false;
    return ld_elf64_find_named_sym_in_mem(t->elf, t->elf_len, name, out_vaddr, out_size);
}

/* Return all STT_FUNC symbols matching exact `name` (up to `max_out`).
 * Returns total matches found (may exceed `max_out`; caller checks exact/bounded count). */
static inline size_t ld_bi_sym_find_all(const struct ld_bi_sym_table *t, const char *want,
                                        uintptr_t *out_vaddrs, size_t *out_sizes, size_t max_out)
{
    if (!t || !t->elf || t->elf_len < 64u || !want || !*want) return 0;
    const uint8_t *elf = t->elf;
    size_t elf_len = t->elf_len;
    static const uint8_t kMagic[4] = { 0x7f, 'E', 'L', 'F' };
    if (memcmp(elf, kMagic, 4) != 0 || elf[4] != 2u || elf[5] != 1u || elf[6] != 1u) {
        return 0;
    }

    uint64_t shoff = 0;
    uint16_t shentsize = 0, shnum = 0;
    memcpy(&shoff, elf + 0x28, 8);
    memcpy(&shentsize, elf + 0x3a, 2);
    memcpy(&shnum, elf + 0x3c, 2);
    if (!shoff || shentsize < 64u || shnum == 0u || shnum > 4096u ||
        !ld_elf_named_range(elf_len, shoff, (uint64_t)shentsize * shnum)) {
        return 0;
    }

    size_t matches = 0;
    for (uint16_t i = 0; i < shnum; ++i) {
        const uint8_t *sh = elf + (size_t)shoff + (size_t)i * shentsize;
        uint32_t sh_type = 0, sh_link = 0;
        uint64_t sh_offset = 0, sh_size = 0, sh_entsize = 0;
        memcpy(&sh_type, sh + 4, 4);
        if (sh_type != 2u) continue; /* SHT_SYMTAB */
        memcpy(&sh_offset, sh + 24, 8);
        memcpy(&sh_size, sh + 32, 8);
        memcpy(&sh_link, sh + 40, 4);
        memcpy(&sh_entsize, sh + 56, 8);
        if (sh_link >= shnum || sh_entsize != 24u || (sh_size % 24u) != 0 ||
            !ld_elf_named_range(elf_len, sh_offset, sh_size)) {
            return 0;
        }

        const uint8_t *str = elf + (size_t)shoff + (size_t)sh_link * shentsize;
        uint32_t str_type = 0;
        uint64_t str_off = 0, str_size = 0;
        memcpy(&str_type, str + 4, 4);
        memcpy(&str_off, str + 24, 8);
        memcpy(&str_size, str + 32, 8);
        if (str_type != 3u || !str_size || !ld_elf_named_range(elf_len, str_off, str_size)) {
            return 0;
        }

        const char *strtab = (const char *)(elf + (size_t)str_off);
        for (uint64_t j = 0; j < sh_size / 24u; ++j) {
            const uint8_t *sym = elf + (size_t)sh_offset + (size_t)j * 24u;
            uint32_t name_off = 0;
            uint16_t sec_idx = 0;
            uint64_t sym_val = 0, sym_sz = 0;
            memcpy(&name_off, sym, 4);
            memcpy(&sec_idx, sym + 6, 2);
            if ((sym[4] & 15u) != 2u || sec_idx == 0u) continue; /* STT_FUNC */
            memcpy(&sym_val, sym + 8, 8);
            memcpy(&sym_sz, sym + 16, 8);
            if (!sym_val || name_off >= str_size) continue;
            const char *name = strtab + name_off;
            size_t avail = (size_t)(str_size - name_off);
            if (!memchr(name, '\0', avail) || strcmp(name, want) != 0) continue;
            if (sym_val > UINTPTR_MAX || sym_sz > SIZE_MAX) continue;
            if (matches < max_out) {
                if (out_vaddrs) out_vaddrs[matches] = (uintptr_t)sym_val;
                if (out_sizes) out_sizes[matches] = (size_t)sym_sz;
            }
            matches++;
        }
    }
    return matches;
}

static inline bool ld_bi_rust_v0_match_path(const char *sym, const char *path_suffix)
{
    if (!sym || !path_suffix || strncmp(sym, "_RNv", 4) != 0) return false;
    const char *p = sym + 4;
    if (*p == 'M') p++; /* optional inherent-impl prefix */
    while (p[0] == 'N' && p[1] == 't') p += 2;
    if (p[0] != 'C' || p[1] != 's') return false;
    p += 2;
    while (*p && *p != '_') {
        char c = *p;
        if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
            return false;
        }
        p++;
    }
    if (*p != '_') return false;
    return strcmp(p + 1, path_suffix) == 0;
}

/* Locate a unique Rust v0 symbol by module+item path suffix (ignoring crate hash). */
static inline bool ld_bi_sym_find_rust_unique(const struct ld_bi_sym_table *t,
                                              const char *path_suffix,
                                              uintptr_t *out_vaddr, size_t *out_size)
{
    if (!t || !t->elf || t->elf_len < 64u || !path_suffix || !*path_suffix ||
        !out_vaddr || !out_size) {
        return false;
    }
    *out_vaddr = 0;
    *out_size = 0;
    const uint8_t *elf = t->elf;
    size_t elf_len = t->elf_len;
    static const uint8_t kMagic[4] = { 0x7f, 'E', 'L', 'F' };
    if (memcmp(elf, kMagic, 4) != 0 || elf[4] != 2u || elf[5] != 1u || elf[6] != 1u) {
        return false;
    }

    uint64_t shoff = 0;
    uint16_t shentsize = 0, shnum = 0;
    memcpy(&shoff, elf + 0x28, 8);
    memcpy(&shentsize, elf + 0x3a, 2);
    memcpy(&shnum, elf + 0x3c, 2);
    if (!shoff || shentsize < 64u || shnum == 0u || shnum > 4096u ||
        !ld_elf_named_range(elf_len, shoff, (uint64_t)shentsize * shnum)) {
        return false;
    }

    size_t matches = 0;
    uintptr_t vaddr = 0;
    size_t fsize = 0;
    for (uint16_t i = 0; i < shnum; ++i) {
        const uint8_t *sh = elf + (size_t)shoff + (size_t)i * shentsize;
        uint32_t sh_type = 0, sh_link = 0;
        uint64_t sh_offset = 0, sh_size = 0, sh_entsize = 0;
        memcpy(&sh_type, sh + 4, 4);
        if (sh_type != 2u) continue;
        memcpy(&sh_offset, sh + 24, 8);
        memcpy(&sh_size, sh + 32, 8);
        memcpy(&sh_link, sh + 40, 4);
        memcpy(&sh_entsize, sh + 56, 8);
        if (sh_link >= shnum || sh_entsize != 24u || (sh_size % 24u) != 0 ||
            !ld_elf_named_range(elf_len, sh_offset, sh_size)) {
            return false;
        }

        const uint8_t *str = elf + (size_t)shoff + (size_t)sh_link * shentsize;
        uint32_t str_type = 0;
        uint64_t str_off = 0, str_size = 0;
        memcpy(&str_type, str + 4, 4);
        memcpy(&str_off, str + 24, 8);
        memcpy(&str_size, str + 32, 8);
        if (str_type != 3u || !str_size || !ld_elf_named_range(elf_len, str_off, str_size)) {
            return false;
        }

        const char *strtab = (const char *)(elf + (size_t)str_off);
        for (uint64_t j = 0; j < sh_size / 24u; ++j) {
            const uint8_t *sym = elf + (size_t)sh_offset + (size_t)j * 24u;
            uint32_t name_off = 0;
            uint16_t sec_idx = 0;
            uint64_t sym_val = 0, sym_sz = 0;
            memcpy(&name_off, sym, 4);
            memcpy(&sec_idx, sym + 6, 2);
            if ((sym[4] & 15u) != 2u || sec_idx == 0u) continue;
            memcpy(&sym_val, sym + 8, 8);
            memcpy(&sym_sz, sym + 16, 8);
            if (!sym_val || name_off >= str_size) continue;
            const char *name = strtab + name_off;
            size_t avail = (size_t)(str_size - name_off);
            if (!memchr(name, '\0', avail)) continue;
            if (!ld_bi_rust_v0_match_path(name, path_suffix)) continue;
            if (++matches > 1u) return false;
            if (sym_val > UINTPTR_MAX || sym_sz > SIZE_MAX) return false;
            vaddr = (uintptr_t)sym_val;
            fsize = (size_t)sym_sz;
        }
    }
    if (matches != 1u) return false;
    *out_vaddr = vaddr;
    *out_size = fsize;
    return true;
}

/* ===== Dart AOT InstructionsTable + sorted named-symbol index =====
 * Parses _kDartIsolateSnapshotData / _kDartIsolateSnapshotInstructions from outer ELF .dynsym,
 * locates the Isolate Snapshot Image InstructionsTable, and self-checks against a known named
 * symbol (e.g. GridController.currentConfig) before exposing exact (baseVa, size) for every
 * compiled Dart function including anonymous closures. */

struct ld_bi_inst_table {
    uintptr_t inst_va;
    uint32_t *pcs;
    uint32_t count;
    uintptr_t *named_vas;
    size_t named_count;
};

static inline void ld_bi_inst_table_free(struct ld_bi_inst_table *it)
{
    if (!it) return;
    free(it->pcs);
    free(it->named_vas);
    memset(it, 0, sizeof *it);
}

static inline int ld_bi_cmp_uptr(const void *a, const void *b)
{
    uintptr_t va = *(const uintptr_t *)a;
    uintptr_t vb = *(const uintptr_t *)b;
    return (va < vb) ? -1 : (va > vb) ? 1 : 0;
}

static inline bool ld_bi_inst_table_is_named(const struct ld_bi_inst_table *it, uintptr_t vaddr)
{
    if (!it || !it->named_vas || it->named_count == 0u) return false;
    size_t lo = 0, hi = it->named_count;
    while (lo < hi) {
        size_t mid = lo + (hi - lo) / 2u;
        if (it->named_vas[mid] < vaddr) lo = mid + 1u;
        else if (it->named_vas[mid] > vaddr) hi = mid;
        else return true;
    }
    return false;
}

static inline bool ld_bi_build_named_vaddrs(const struct ld_bi_sym_table *t,
                                            uintptr_t **out_vas, size_t *out_count)
{
    if (!t || !t->elf || t->elf_len < 64u || !out_vas || !out_count) return false;
    *out_vas = NULL;
    *out_count = 0;
    const uint8_t *elf = t->elf;
    size_t elf_len = t->elf_len;
    static const uint8_t kMagic[4] = { 0x7f, 'E', 'L', 'F' };
    if (memcmp(elf, kMagic, 4) != 0 || elf[4] != 2u || elf[5] != 1u || elf[6] != 1u) return false;

    uint64_t shoff = 0;
    uint16_t shentsize = 0, shnum = 0;
    memcpy(&shoff, elf + 0x28, 8);
    memcpy(&shentsize, elf + 0x3a, 2);
    memcpy(&shnum, elf + 0x3c, 2);
    if (!shoff || shentsize < 64u || shnum == 0u || shnum > 4096u ||
        !ld_elf_named_range(elf_len, shoff, (uint64_t)shentsize * shnum)) {
        return false;
    }

    size_t total = 0;
    for (uint16_t i = 0; i < shnum; ++i) {
        const uint8_t *sh = elf + (size_t)shoff + (size_t)i * shentsize;
        uint32_t sh_type = 0;
        uint64_t sh_offset = 0, sh_size = 0, sh_entsize = 0;
        memcpy(&sh_type, sh + 4, 4);
        if (sh_type != 2u) continue;
        memcpy(&sh_offset, sh + 24, 8);
        memcpy(&sh_size, sh + 32, 8);
        memcpy(&sh_entsize, sh + 56, 8);
        if (sh_entsize != 24u || (sh_size % 24u) != 0 ||
            !ld_elf_named_range(elf_len, sh_offset, sh_size)) {
            return false;
        }
        total += (size_t)(sh_size / 24u);
    }
    if (total == 0u) return false;

    uintptr_t *vas = (uintptr_t *)malloc(total * sizeof(uintptr_t));
    if (!vas) return false;
    size_t n = 0;
    for (uint16_t i = 0; i < shnum; ++i) {
        const uint8_t *sh = elf + (size_t)shoff + (size_t)i * shentsize;
        uint32_t sh_type = 0;
        uint64_t sh_offset = 0, sh_size = 0;
        memcpy(&sh_type, sh + 4, 4);
        if (sh_type != 2u) continue;
        memcpy(&sh_offset, sh + 24, 8);
        memcpy(&sh_size, sh + 32, 8);
        for (uint64_t j = 0; j < sh_size / 24u; ++j) {
            const uint8_t *sym = elf + (size_t)sh_offset + (size_t)j * 24u;
            uint16_t sec_idx = 0;
            uint64_t sym_val = 0;
            memcpy(&sec_idx, sym + 6, 2);
            if ((sym[4] & 15u) != 2u || sec_idx == 0u) continue;
            memcpy(&sym_val, sym + 8, 8);
            if (sym_val && sym_val <= UINTPTR_MAX) {
                vas[n++] = (uintptr_t)sym_val;
            }
        }
    }
    if (n == 0u) {
        free(vas);
        return false;
    }
    qsort(vas, n, sizeof(uintptr_t), ld_bi_cmp_uptr);
    /* Deduplicate in place */
    size_t uniq = 1u;
    for (size_t i = 1u; i < n; i++) {
        if (vas[i] != vas[uniq - 1u]) vas[uniq++] = vas[i];
    }
    *out_vas = vas;
    *out_count = uniq;
    return true;
}

static inline bool ld_bi_elf_va_to_off(const uint8_t *phdrs, uint16_t phentsize, uint16_t phnum,
                                       uint64_t va, uint64_t *out_off)
{
    for (uint16_t i = 0; i < phnum; i++) {
        const uint8_t *ph = phdrs + (size_t)i * phentsize;
        uint32_t p_type = 0;
        uint64_t p_offset = 0, p_vaddr = 0, p_filesz = 0;
        memcpy(&p_type, ph + 0, 4);
        if (p_type != 1u) continue; /* PT_LOAD */
        memcpy(&p_offset, ph + 8, 8);
        memcpy(&p_vaddr, ph + 16, 8);
        memcpy(&p_filesz, ph + 32, 8);
        if (va >= p_vaddr && va - p_vaddr < p_filesz) {
            *out_off = p_offset + (va - p_vaddr);
            return true;
        }
    }
    return false;
}

/* Load Dart AOT InstructionsTable from outer libapp.so at entry_off and self-check against
 * `check_sym_name` (e.g. "GridController.currentConfig") in `symtab`. Fails closed on any mismatch. */
static inline bool ld_bi_load_inst_table_fd(int fd, size_t file_sz, size_t entry_off,
                                            const struct ld_bi_sym_table *symtab,
                                            const char *check_sym_name,
                                            struct ld_bi_inst_table *out)
{
    if (!out) return false;
    memset(out, 0, sizeof *out);
    if (fd < 0 || !symtab || !symtab->elf || !check_sym_name ||
        entry_off > file_sz || file_sz - entry_off < 64u) {
        return false;
    }
    uintptr_t check_va = 0;
    size_t check_sz = 0;
    if (!ld_bi_sym_find_unique(symtab, check_sym_name, &check_va, &check_sz) || !check_sz) {
        return false;
    }

    uint8_t eh[64];
    if (!ld_bi_pread_all(fd, (uint64_t)entry_off, eh, sizeof eh)) return false;
    static const uint8_t kMagic[4] = { 0x7f, 'E', 'L', 'F' };
    if (memcmp(eh, kMagic, 4) != 0 || eh[4] != 2u || eh[5] != 1u || eh[6] != 1u) return false;

    uint64_t e_phoff = 0, e_shoff = 0;
    uint16_t e_phentsize = 0, e_phnum = 0, e_shentsize = 0, e_shnum = 0, e_shstrndx = 0;
    memcpy(&e_phoff, eh + 0x20, 8);
    memcpy(&e_shoff, eh + 0x28, 8);
    memcpy(&e_phentsize, eh + 0x36, 2);
    memcpy(&e_phnum, eh + 0x38, 2);
    memcpy(&e_shentsize, eh + 0x3a, 2);
    memcpy(&e_shnum, eh + 0x3c, 2);
    memcpy(&e_shstrndx, eh + 0x3e, 2);
    size_t lib_avail = file_sz - entry_off;
    if (!e_phoff || e_phentsize < 56u || e_phnum == 0u || e_phnum > 64u ||
        !e_shoff || e_shentsize < 64u || e_shnum == 0u || e_shnum > 256u ||
        e_shstrndx >= e_shnum ||
        !ld_elf_named_range(lib_avail, e_phoff, (uint64_t)e_phentsize * e_phnum) ||
        !ld_elf_named_range(lib_avail, e_shoff, (uint64_t)e_shentsize * e_shnum)) {
        return false;
    }

    uint8_t *phdrs = (uint8_t *)malloc((size_t)e_phentsize * e_phnum);
    uint8_t *shdrs = (uint8_t *)malloc((size_t)e_shentsize * e_shnum);
    if (!phdrs || !shdrs ||
        !ld_bi_pread_all(fd, (uint64_t)entry_off + e_phoff, phdrs, (size_t)e_phentsize * e_phnum) ||
        !ld_bi_pread_all(fd, (uint64_t)entry_off + e_shoff, shdrs, (size_t)e_shentsize * e_shnum)) {
        free(phdrs); free(shdrs);
        return false;
    }

    /* Find SHT_DYNSYM (11) and its linked string table */
    uint64_t snap_va = 0, inst_va = 0;
    for (uint16_t i = 0; i < e_shnum; i++) {
        const uint8_t *sh = shdrs + (size_t)i * e_shentsize;
        uint32_t sh_type = 0, sh_link = 0;
        uint64_t sh_offset = 0, sh_size = 0, sh_entsize = 0;
        memcpy(&sh_type, sh + 4, 4);
        if (sh_type != 11u) continue; /* SHT_DYNSYM */
        memcpy(&sh_offset, sh + 24, 8);
        memcpy(&sh_size, sh + 32, 8);
        memcpy(&sh_link, sh + 40, 4);
        memcpy(&sh_entsize, sh + 56, 8);
        if (sh_link >= e_shnum || sh_entsize != 24u || sh_size == 0u || sh_size > 1024u * 1024u ||
            (sh_size % 24u) != 0 || !ld_elf_named_range(lib_avail, sh_offset, sh_size)) {
            break;
        }
        const uint8_t *str_sh = shdrs + (size_t)sh_link * e_shentsize;
        uint64_t str_off = 0, str_sz = 0;
        memcpy(&str_off, str_sh + 24, 8);
        memcpy(&str_sz, str_sh + 32, 8);
        if (!str_sz || str_sz > 1024u * 1024u || !ld_elf_named_range(lib_avail, str_off, str_sz)) {
            break;
        }
        uint8_t *dsym = (uint8_t *)malloc((size_t)sh_size);
        char *dstr = (char *)malloc((size_t)str_sz);
        if (dsym && dstr &&
            ld_bi_pread_all(fd, (uint64_t)entry_off + sh_offset, dsym, (size_t)sh_size) &&
            ld_bi_pread_all(fd, (uint64_t)entry_off + str_off, dstr, (size_t)str_sz)) {
            for (uint64_t j = 0; j < sh_size / 24u; j++) {
                uint32_t st_name = 0;
                uint64_t st_val = 0;
                memcpy(&st_name, dsym + j * 24u, 4);
                memcpy(&st_val, dsym + j * 24u + 8u, 8);
                if (!st_val || st_name >= str_sz) continue;
                const char *nm = dstr + st_name;
                if (!memchr(nm, '\0', (size_t)(str_sz - st_name))) continue;
                if (strcmp(nm, "_kDartIsolateSnapshotData") == 0) snap_va = st_val;
                else if (strcmp(nm, "_kDartIsolateSnapshotInstructions") == 0) inst_va = st_val;
            }
        }
        free(dsym);
        free(dstr);
        break;
    }
    free(shdrs);

    uint64_t snap_off = 0, image_off = 0;
    if (!snap_va || !inst_va || !ld_bi_elf_va_to_off(phdrs, e_phentsize, e_phnum, snap_va, &snap_off) ||
        !ld_elf_named_range(lib_avail, snap_off, 16u)) {
        free(phdrs);
        return false;
    }

    uint64_t snap_len = 0;
    if (!ld_bi_pread_all(fd, (uint64_t)entry_off + snap_off + 4u, &snap_len, sizeof snap_len) ||
        snap_len == 0u || snap_len > lib_avail) {
        free(phdrs);
        return false;
    }
    uint64_t image_va = (snap_va + 4u + snap_len + 63u) & ~(uint64_t)63u;
    bool have_img = ld_bi_elf_va_to_off(phdrs, e_phentsize, e_phnum, image_va, &image_off);
    free(phdrs);
    if (!have_img || !ld_elf_named_range(lib_avail, image_off, 0x60u)) return false;

    uint32_t count = 0;
    if (!ld_bi_pread_all(fd, (uint64_t)entry_off + image_off + 0x54u, &count, sizeof count) ||
        count < 16u || count > 500000u) {
        return false;
    }
    uint64_t entries_off = image_off + 0x60u;
    uint64_t entries_bytes = (uint64_t)count * 8u;
    if (!ld_elf_named_range(lib_avail, entries_off, entries_bytes)) return false;

    uint8_t *raw = (uint8_t *)malloc((size_t)entries_bytes);
    uint32_t *pcs = (uint32_t *)malloc((size_t)count * sizeof(uint32_t));
    if (!raw || !pcs ||
        !ld_bi_pread_all(fd, (uint64_t)entry_off + entries_off, raw, (size_t)entries_bytes)) {
        free(raw); free(pcs);
        return false;
    }
    for (uint32_t i = 0; i < count; i++) {
        memcpy(&pcs[i], raw + (size_t)i * 8u, 4);
        if (i > 0u && pcs[i] < pcs[i - 1u]) {
            free(raw); free(pcs);
            return false;
        }
    }
    free(raw);

    /* Mandatory fail-closed self-check against known named symbol */
    if (check_va < (uintptr_t)inst_va) {
        free(pcs);
        return false;
    }
    uint32_t want_rel = (uint32_t)(check_va - (uintptr_t)inst_va);
    uint32_t lo = 0, hi = count;
    while (lo < hi) {
        uint32_t mid = lo + (hi - lo) / 2u;
        if (pcs[mid] < want_rel) lo = mid + 1u;
        else hi = mid;
    }
    if (lo + 1u >= count || pcs[lo] != want_rel ||
        (size_t)(pcs[lo + 1u] - pcs[lo]) != check_sz) {
        free(pcs);
        return false;
    }

    uintptr_t *named_vas = NULL;
    size_t named_count = 0;
    if (!ld_bi_build_named_vaddrs(symtab, &named_vas, &named_count)) {
        free(pcs);
        return false;
    }

    out->inst_va = (uintptr_t)inst_va;
    out->pcs = pcs;
    out->count = count;
    out->named_vas = named_vas;
    out->named_count = named_count;
    return true;
}

#endif /* PADTHEMEUNLOCK_BI_SYMBOL_TABLE_H */
