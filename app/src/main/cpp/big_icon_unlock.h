#ifndef LIQUIDDOCK_BIG_ICON_UNLOCK_H
#define LIQUIDDOCK_BIG_ICON_UNLOCK_H

/* Standalone experimental module: unlock HyperOS 4 BigIcon / LargeIcon gate
 * on Pad devices (isolated from grid_conf.h, prismal_glass.h, and GUI).
 *
 * Opt-in config file (default OFF when absent):
 *   /data/user/0/com.miui.home/files/liquiddock-bigicon.conf
 *   (fallback: /data/user_de/0/com.miui.home/files/liquiddock-bigicon.conf)
 * supported keys:
 *   enabled=0|1
 *   align_icon=0|1
 *   title_enabled=0|1  (forced to 0 when align_icon=0: no title in fill mode)
 */

#include <math.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include "bi_symbol_table.h"

#define LD_BIG_ICON_CONF_PRIMARY "/data/user/0/com.miui.home/files/padthemeunlock-bigicon.conf"
#define LD_BIG_ICON_CONF_EARLY "/data/user_de/0/com.miui.home/files/padthemeunlock-bigicon.conf"

struct ld_big_icon_conf {
    int enabled;
    int align_icon;
    int title_enabled;
};

struct ld_bi_grid_meta {
    uint32_t grid_ctrl_thr_off;
    uint32_t rx_grid_off;
    uint32_t rx_val_off;
    uint32_t cell_w_off;
    uint32_t cell_h_off;
    uint32_t icons_off;
    uint32_t icon_sz_off;
};

struct ld_bi_item_meta {
    uint32_t icon_type_off;
    uint32_t span_x_off;
    uint32_t span_y_off;
    uint32_t container_off;
};

struct ld_bi_sf_flight_site {
    uintptr_t entry_va;
    uintptr_t continue_va;
    uintptr_t miss_va;
    uintptr_t post_bl_va;
    int32_t boundary_fp_off;
    int32_t info_fp_off;
    uint32_t info_indir_off;
};

static inline uint32_t ld_bi_rd32(const uint8_t *p)
{
    uint32_t v = 0;
    memcpy(&v, p, sizeof v);
    return v;
}

static inline int64_t ld_bi_bl_target(size_t pc_off, uint32_t ins)
{
    if ((ins >> 26) != 0x25u) return -1;
    int64_t imm26 = (int64_t)(ins & 0x03ffffffu);
    if (imm26 & (INT64_C(1) << 25)) imm26 -= (INT64_C(1) << 26);
    return (int64_t)pc_off + imm26 * 4;
}

struct ld_bi_clean_seg {
    void *map_base;
    size_t map_len;
    const uint8_t *bytes;
    size_t size;
};

static inline void ld_bi_unmap_clean_seg(struct ld_bi_clean_seg *seg)
{
    if (!seg) return;
    if (seg->map_base && seg->map_base != MAP_FAILED && seg->map_len > 0) {
        (void)munmap(seg->map_base, seg->map_len);
    }
    memset(seg, 0, sizeof *seg);
}

static inline bool ld_bi_map_clean_fd(int fd, size_t file_sz, size_t disk_off, size_t seg_sz,
                                      size_t page, struct ld_bi_clean_seg *out)
{
    if (!out) return false;
    memset(out, 0, sizeof *out);
    if (fd < 0 || seg_sz == 0 || page == 0 || (page & (page - 1u)) != 0) return false;
    if (disk_off > file_sz || seg_sz > file_sz - disk_off) return false;

    size_t map_off = disk_off & ~(page - 1u);
    size_t delta = disk_off - map_off;
    if (seg_sz > SIZE_MAX - delta) return false;
    size_t map_len = delta + seg_sz;

    void *base = mmap(NULL, map_len, PROT_READ, MAP_PRIVATE, fd, (off_t)map_off);
    if (base == MAP_FAILED) return false;

    out->map_base = base;
    out->map_len = map_len;
    out->bytes = (const uint8_t *)base + delta;
    out->size = seg_sz;
    return true;
}

/* Parse standalone config buffer. Fails closed (zeros *out) on invalid/duplicate input. */
static inline int ld_big_icon_parse_conf_ex(const char *buf, size_t len,
                                            struct ld_big_icon_conf *out)
{
    if (out) memset(out, 0, sizeof *out);
    if (!buf || len == 0 || len > 4096u || memchr(buf, '\0', len) != NULL) return 0;

    struct ld_big_icon_conf c = { 0, 0, 0 };
    int seen_enabled = 0, seen_align = 0, seen_title = 0;
    size_t pos = 0;
    while (pos < len) {
        size_t end = pos;
        while (end < len && buf[end] != '\n') end++;
        size_t l = end - pos;
        while (l > 0 && buf[pos + l - 1] == '\r') l--;
        if (l > 0 && buf[pos] != '#') {
            if (l == 9u && memcmp(buf + pos, "enabled=", 8u) == 0 &&
                (buf[pos + 8] == '0' || buf[pos + 8] == '1')) {
                if (seen_enabled) return 0;
                seen_enabled = 1;
                c.enabled = (buf[pos + 8] == '1') ? 1 : 0;
            } else if (l == 12u && memcmp(buf + pos, "align_icon=", 11u) == 0 &&
                       (buf[pos + 11] == '0' || buf[pos + 11] == '1')) {
                if (seen_align) return 0;
                seen_align = 1;
                c.align_icon = (buf[pos + 11] == '1') ? 1 : 0;
            } else if (l == 15u && memcmp(buf + pos, "title_enabled=", 14u) == 0 &&
                       (buf[pos + 14] == '0' || buf[pos + 14] == '1')) {
                if (seen_title) return 0;
                seen_title = 1;
                c.title_enabled = (buf[pos + 14] == '1') ? 1 : 0;
            } else {
                return 0;
            }
        }
        pos = (end < len) ? (end + 1u) : len;
    }
    if (!seen_enabled) return 0;
    if (!c.enabled) {
        c.align_icon = 0;
        c.title_enabled = 0;
    } else if (!c.align_icon) {
        c.title_enabled = 0;
    }
    if (out) *out = c;
    return c.enabled;
}

static inline int ld_big_icon_parse_conf(const char *buf, size_t len)
{
    struct ld_big_icon_conf c;
    return ld_big_icon_parse_conf_ex(buf, len, &c);
}

static inline int ld_bi_adrp_add_matches_rodata(const uint8_t *text, size_t text_sz,
                                                uintptr_t text_va, size_t off,
                                                const uint8_t *rodata, size_t rodata_sz,
                                                uintptr_t rodata_va,
                                                const char *needle, size_t needle_len)
{
    if (off + 8u > text_sz || needle_len == 0 || rodata_sz < needle_len) return 0;
    uint32_t ins = ld_bi_rd32(text + off);
    if ((ins & 0x9f000000u) != 0x90000000u) return 0; /* ADRP */
    uintptr_t pc = text_va + off;
    int64_t imm = (int64_t)((((ins >> 5) & 0x7ffffu) << 2) | ((ins >> 29) & 0x3u));
    if (imm & (INT64_C(1) << 20)) imm -= (INT64_C(1) << 21);
    uintptr_t page = (pc & ~(uintptr_t)0xfffu) + (uintptr_t)(imm << 12);
    uint32_t rd = ins & 0x1fu;

    for (size_t k = 1; k <= 4u && off + (k + 1u) * 4u <= text_sz; k++) {
        uint32_t ins2 = ld_bi_rd32(text + off + k * 4u);
        if ((ins2 & 0xffc00000u) != 0x91000000u) continue; /* ADD imm64 */
        uint32_t rn = (ins2 >> 5) & 0x1fu;
        if (rn != rd) continue;
        uintptr_t target = page + ((ins2 >> 10) & 0xfffu);
        if (target < rodata_va || target - rodata_va >= rodata_sz) return 0;
        size_t roff = (size_t)(target - rodata_va);
        /* Direct match to string start */
        if (roff + needle_len <= rodata_sz && memcmp(rodata + roff, needle, needle_len) == 0) {
            return 1;
        }
        /* Rust length-prefixed format string literal (e.g. 0x22 + "is_support_big_icon_inner: result=") */
        if (roff + 1u + needle_len <= rodata_sz &&
            rodata[roff] == (uint8_t)needle_len &&
            memcmp(rodata + roff + 1u, needle, needle_len) == 0) {
            return 1;
        }
        return 0;
    }
    return 0;
}

/* Dynamically locate app_launcher::launcher::utils::big_icon_utils::is_support_big_icon_inner.
 * Fails closed (returns 0) unless there is exactly 1 verified match in text. */
static inline uintptr_t ld_big_icon_find_rust_support_fn(const uint8_t *text, size_t text_sz,
                                                         uintptr_t text_va,
                                                         const uint8_t *rodata, size_t rodata_sz,
                                                         uintptr_t rodata_va)
{
    static const char kNeedle[] = "is_support_big_icon_inner: result=";
    const size_t kNeedleLen = sizeof(kNeedle) - 1u;
    if (!text || text_sz < 16u || !rodata || rodata_sz < kNeedleLen) return 0;

    uintptr_t found = 0;
    for (size_t i = 0; i + 8u <= text_sz; i += 4u) {
        if (ld_bi_rd32(text + i) != 0x528d2e4au ||      /* mov  w10, #0x6972 ("ri") */
            ld_bi_rd32(text + i + 4u) != 0x72acaecau) { /* movk w10, #0x6576 ("ve"), lsl #16 */
            continue;
        }
        int has_sky = 0;
        for (size_t j = i + 8u; j <= i + 0x40u && j + 4u <= text_sz; j += 4u) {
            if (ld_bi_rd32(text + j) == 0x528d6e6au) { /* mov w10, #0x6b73 ("sk") */
                has_sky = 1;
                break;
            }
        }
        if (!has_sky) continue;

        int has_cmp14 = 0;
        for (size_t j = i + 8u; j <= i + 0x80u && j + 4u <= text_sz; j += 4u) {
            if (ld_bi_rd32(text + j) == 0x71003a7fu) { /* cmp w19, #0xe */
                has_cmp14 = 1;
                break;
            }
        }
        if (!has_cmp14) continue;

        int has_str = 0;
        for (size_t j = i + 0x40u; j <= i + 0x100u && j + 8u <= text_sz; j += 4u) {
            if (ld_bi_adrp_add_matches_rodata(text, text_sz, text_va, j,
                                              rodata, rodata_sz, rodata_va,
                                              kNeedle, kNeedleLen)) {
                has_str = 1;
                break;
            }
        }
        if (!has_str) continue;

        uintptr_t entry = 0;
        for (size_t back = 4u; back <= 0x100u && back <= i; back += 4u) {
            size_t p = i - back;
            if (p + 8u <= text_sz &&
                (ld_bi_rd32(text + p) & 0xffc003ffu) == 0xd10003ffu &&      /* sub sp, sp, #imm */
                (ld_bi_rd32(text + p + 4u) & 0xffc07fffu) == 0xa9007bfdu) { /* stp x29, x30, [sp, #imm] */
                entry = text_va + p;
                break;
            }
        }
        if (!entry) continue;
        if (found && found != entry) return 0; /* ambiguous: fail closed */
        found = entry;
    }
    return found;
}

/* Dynamically locate Dart BigIconUtils.isSupportBigIcon via its unique 7-insn tail.
 * Fails closed (returns 0) unless there is exactly 1 verified match in text. */
static inline uintptr_t ld_big_icon_find_dart_support_fn(const uint8_t *text, size_t text_sz,
                                                         uintptr_t text_va)
{
    static const uint32_t kTail[7] = {
        0xf85f83a1u, 0x36200081u, 0xf85e83a1u, 0x36200041u,
        0x910082c0u, 0xf81f83a0u, 0xb801b040u,
    };
    const size_t kTailBytes = sizeof(kTail);
    if (!text || text_sz < kTailBytes + 8u) return 0;

    uintptr_t found = 0;
    for (size_t i = 0; i + kTailBytes <= text_sz; i += 4u) {
        if (memcmp(text + i, kTail, kTailBytes) != 0) continue;
        uintptr_t entry = 0;
        for (size_t back = 8u; back <= 0x1c0u && back <= i; back += 4u) {
            size_t p = i - back;
            if (ld_bi_rd32(text + p) == 0xa9bf79fdu &&      /* stp x29, x30, [x15, #-0x10]! */
                ld_bi_rd32(text + p + 4u) == 0xaa0f03fdu) { /* mov x29, x15 (orr x29, xzr, x15) */
                entry = text_va + p;
                break;
            }
        }
        if (!entry) continue;
        if (found && found != entry) return 0; /* ambiguous: fail closed */
        found = entry;
    }
    return found;
}

/* Dynamically locate Dart ShortcutIconWidget Pad icon builder closure (0x17a9568).
 * Fails closed (returns 0) unless there is exactly 1 verified match in text. */
static inline uintptr_t ld_big_icon_find_pad_icon_builder_fn(const uint8_t *text, size_t text_sz,
                                                             uintptr_t text_va,
                                                             uint32_t *out_sel,
                                                             uint32_t *out_info_off)
{
    static const uint32_t kHead[8] = {
        0xa9bf79fdu, 0xaa0f03fdu, 0xd10061efu, 0xf9400fa0u,
        0xb8417002u, 0x8b1c8042u, 0xf9400ba1u, 0xf81f83a2u,
    };
    static const uint32_t kMid[9] = {
        0xf85f83a0u, 0xfc1e83a0u, 0xb840f001u, 0x8b1c8021u,
        0xb8413002u, 0x8b1c8042u, 0xf85ff020u, 0xd34c7c00u,
        0xf9400ba3u,
    };
    const size_t kMinBytes = 21u * 4u;
    if (!text || text_sz < kMinBytes) return 0;

    uintptr_t found = 0;
    uint32_t found_sel = 0;
    uint32_t found_info_off = 0;

    for (size_t i = 0; i + kMinBytes <= text_sz; i += 4u) {
        if (memcmp(text + i, kHead, sizeof(kHead)) != 0) continue;
        uint32_t bl_ins = ld_bi_rd32(text + i + 8u * 4u);
        if ((bl_ins >> 26) != 0x25u) continue;
        if (memcmp(text + i + 9u * 4u, kMid, sizeof(kMid)) != 0) continue;
        uint32_t sel_ins = ld_bi_rd32(text + i + 18u * 4u);
        if ((sel_ins & 0xffc003ffu) != 0x9100001eu) continue;
        if (ld_bi_rd32(text + i + 19u * 4u) != 0xf87e7abeu ||
            ld_bi_rd32(text + i + 20u * 4u) != 0xd63f03c0u) {
            continue;
        }

        int64_t imm26 = (int64_t)(bl_ins & 0x03ffffffu);
        if (imm26 & (INT64_C(1) << 25)) imm26 -= (INT64_C(1) << 26);
        int64_t callee_off = (int64_t)(i + 8u * 4u) + imm26 * 4;
        if (callee_off < 0 || (size_t)callee_off + 0x18u > text_sz) continue;

        uint32_t movz_ins = ld_bi_rd32(text + (size_t)callee_off + 0x10u);
        uint32_t ldr_ins = ld_bi_rd32(text + (size_t)callee_off + 0x14u);
        if ((movz_ins & 0xffe0001fu) != 0xd2800011u || ldr_ins != 0xb8716820u) continue;

        uint32_t sel = (sel_ins >> 10) & 0xfffu;
        uint32_t info_off = (movz_ins >> 5) & 0xffffu;
        if (sel == 0 || info_off == 0) continue;

        uintptr_t entry = text_va + i;
        if (found && found != entry) return 0; /* ambiguous: fail closed */
        found = entry;
        found_sel = sel;
        found_info_off = info_off;
    }

    if (!found) return 0;
    if (out_sel) *out_sel = found_sel;
    if (out_info_off) *out_info_off = found_info_off;
    return found;
}

/* Dynamically locate Dart ShortcutIconWidget no-title icon builder closure (0x17a962c).
 * Fails closed (returns 0) unless there is exactly 1 verified match in text. */
static inline uintptr_t ld_big_icon_find_notitle_icon_builder_fn(const uint8_t *text, size_t text_sz,
                                                                 uintptr_t text_va,
                                                                 uint32_t *out_sel)
{
    static const uint32_t kHead[8] = {
        0xa9bf79fdu, 0xaa0f03fdu, 0xd10081efu, 0xf9400fa0u,
        0xb8417002u, 0x8b1c8042u, 0xf9400ba1u, 0xf81f83a2u,
    };
    static const uint32_t kTail[8] = {
        0xf85f83a0u, 0xb840f001u, 0x8b1c8021u, 0xb8413002u,
        0x8b1c8042u, 0xf85ff020u, 0xd34c7c00u, 0xf9400ba3u,
    };
    const size_t kMinBytes = 33u * 4u;
    if (!text || text_sz < kMinBytes) return 0;

    uintptr_t found = 0;
    uint32_t found_sel = 0;

    for (size_t i = 0; i + kMinBytes <= text_sz; i += 4u) {
        if (memcmp(text + i, kHead, sizeof(kHead)) != 0) continue;
        if ((ld_bi_rd32(text + i + 8u * 4u) >> 26) != 0x25u) continue;
        if (ld_bi_rd32(text + i + 9u * 4u) != 0xf9400ba1u ||
            ld_bi_rd32(text + i + 10u * 4u) != 0xfc1e83a0u) {
            continue;
        }
        if ((ld_bi_rd32(text + i + 11u * 4u) >> 26) != 0x25u) continue;
        if (ld_bi_rd32(text + i + 12u * 4u) != 0xfc1e03a0u) continue;
        if (memcmp(text + i + 22u * 4u, kTail, sizeof(kTail)) != 0) continue;
        uint32_t sel_ins = ld_bi_rd32(text + i + 30u * 4u);
        if ((sel_ins & 0xffc003ffu) != 0x9100001eu) continue;
        if (ld_bi_rd32(text + i + 31u * 4u) != 0xf87e7abeu ||
            ld_bi_rd32(text + i + 32u * 4u) != 0xd63f03c0u) {
            continue;
        }

        uint32_t sel = (sel_ins >> 10) & 0xfffu;
        if (sel == 0) continue;

        uintptr_t entry = text_va + i;
        if (found && found != entry) return 0; /* ambiguous: fail closed */
        found = entry;
        found_sel = sel;
    }

    if (!found) return 0;
    if (out_sel) *out_sel = found_sel;
    return found;
}

/* Dynamically locate Dart ShortcutIconWidget shouldShowTitle helper (0x17a84c4).
 * Fails closed (returns 0) unless there is exactly 1 verified match in text. */
static inline uintptr_t ld_big_icon_find_show_title_fn(const uint8_t *text, size_t text_sz,
                                                       uintptr_t text_va)
{
    static const uint32_t kHead[7] = {
        0xa9bf79fdu, 0xaa0f03fdu, 0xd10041efu, 0xaa0203e0u,
        0xf81f83a2u, 0xaa0103e2u, 0xaa0303e1u,
    };
    static const uint32_t kRet[3] = {
        0xaa1d03efu, 0xa8c179fdu, 0xd65f03c0u,
    };
    const size_t kMinBytes = 43u * 4u;
    if (!text || text_sz < kMinBytes) return 0;

    uintptr_t found = 0;
    for (size_t i = 0; i + kMinBytes <= text_sz; i += 4u) {
        if (memcmp(text + i, kHead, sizeof(kHead)) != 0) continue;
        if ((ld_bi_rd32(text + i + 7u * 4u) >> 26) != 0x25u) continue;
        if ((ld_bi_rd32(text + i + 8u * 4u) & 0xfff8001fu) != 0x36200000u) continue;
        if (ld_bi_rd32(text + i + 9u * 4u) != 0xf85f83a1u) continue;
        if ((ld_bi_rd32(text + i + 10u * 4u) >> 26) != 0x25u) continue;
        if ((ld_bi_rd32(text + i + 11u * 4u) & 0xfff8001fu) != 0x37200000u) continue;

        int has_true = 0, has_false = 0, has_ret = 0;
        for (size_t j = 25u; j <= 42u; j++) {
            uint32_t w = ld_bi_rd32(text + i + j * 4u);
            if (w == 0x910082c1u) has_true = 1;
            else if (w == 0x9100c2c0u) has_false = 1;
            if (j + 2u <= 42u && memcmp(text + i + j * 4u, kRet, sizeof(kRet)) == 0) {
                has_ret = 1;
            }
        }
        if (!has_true || !has_false || !has_ret) continue;

        uintptr_t entry = text_va + i;
        if (found && found != entry) return 0;
        found = entry;
    }
    return found;
}

/* Dynamically locate Dart ShortcutIconWidget Pad text builder closure (0x17a9514)
 * and extract SizedBox.shrink() pool offset (0x63f0) from its callee (0x17a8b28). */
static inline uintptr_t ld_big_icon_find_pad_text_builder_fn(const uint8_t *text, size_t text_sz,
                                                             uintptr_t text_va,
                                                             uint32_t *out_shrink_pp_off)
{
    static const uint32_t kHead[10] = {
        0xa9bf79fdu, 0xaa0f03fdu, 0xd10021efu, 0xf9400fa0u,
        0xb8417003u, 0x8b1c8063u, 0xf81f83a3u, 0xb840f061u,
        0x8b1c8021u, 0xf9400ba2u,
    };
    static const uint32_t kMid[6] = {
        0xf85f83a0u, 0xb840f001u, 0x8b1c8021u, 0xb8413002u,
        0x8b1c8042u, 0xf9400ba3u,
    };
    static const uint32_t kRet[3] = {
        0xaa1d03efu, 0xa8c179fdu, 0xd65f03c0u,
    };
    const size_t kMinBytes = 21u * 4u;
    if (!text || text_sz < kMinBytes) return 0;

    uintptr_t found = 0;
    uint32_t found_shrink = 0;
    for (size_t i = 0; i + kMinBytes <= text_sz; i += 4u) {
        if (memcmp(text + i, kHead, sizeof(kHead)) != 0) continue;
        if ((ld_bi_rd32(text + i + 10u * 4u) >> 26) != 0x25u) continue;
        if (memcmp(text + i + 11u * 4u, kMid, sizeof(kMid)) != 0) continue;
        uint32_t bl2 = ld_bi_rd32(text + i + 17u * 4u);
        if ((bl2 >> 26) != 0x25u) continue;
        if (memcmp(text + i + 18u * 4u, kRet, sizeof(kRet)) != 0) continue;

        int64_t callee_off = ld_bi_bl_target(i + 17u * 4u, bl2);
        if (callee_off < 0 || (size_t)callee_off + 0xc0u > text_sz) continue;

        uint32_t shrink_pp_off = 0;
        for (size_t k = 0; k + 12u <= 0xc0u; k += 4u) {
            uint32_t w0 = ld_bi_rd32(text + (size_t)callee_off + k);
            uint32_t w1 = ld_bi_rd32(text + (size_t)callee_off + k + 4u);
            uint32_t w2 = ld_bi_rd32(text + (size_t)callee_off + k + 8u);
            if ((w0 & 0xfff8001fu) == 0x37200000u &&
                (w1 & 0xffc003ffu) == 0xf9400360u &&
                w2 == 0xaa1d03efu) {
                shrink_pp_off = ((w1 >> 10) & 0xfffu) * 8u;
                break;
            }
        }
        if (!shrink_pp_off) continue;

        uintptr_t entry = text_va + i;
        if (found && found != entry) return 0;
        found = entry;
        found_shrink = shrink_pp_off;
    }

    if (!found) return 0;
    if (out_shrink_pp_off) *out_shrink_pp_off = found_shrink;
    return found;
}

static inline bool ld_bi_extract_grid_meta_ex(const uint8_t *text, size_t text_sz,
                                              size_t get_item_size_off,
                                              int64_t sym_grid_cfg_off,
                                              struct ld_bi_grid_meta *out_meta)
{
    if (!out_meta || get_item_size_off + 0x380u > text_sz) return false;
    struct ld_bi_grid_meta m;
    memset(&m, 0, sizeof m);

    int64_t get_grid_off = -1;
    for (size_t k = 0x40u; k + 0x20u <= 0x140u; k += 4u) {
        size_t pos = get_item_size_off + k;
        uint32_t bl = ld_bi_rd32(text + pos);
        if ((bl >> 26) != 0x25u) continue;
        uint32_t cw = 0, ch = 0;
        for (size_t d = 4u; d <= 20u; d += 4u) {
            uint32_t w = ld_bi_rd32(text + pos + d);
            if (!cw && (w & 0xffe00fffu) == 0xfc400001u) cw = (w >> 12) & 0x1ffu;
            else if (cw && !ch && (w & 0xffe00fffu) == 0xfc400002u) ch = (w >> 12) & 0x1ffu;
        }
        if (cw && ch) {
            get_grid_off = ld_bi_bl_target(pos, bl);
            m.cell_w_off = cw;
            m.cell_h_off = ch;
            break;
        }
    }
    if (sym_grid_cfg_off >= 0 && (size_t)sym_grid_cfg_off + 0x60u <= text_sz) {
        get_grid_off = sym_grid_cfg_off;
    }
    if (get_grid_off < 0 || (size_t)get_grid_off + 0x60u > text_sz || !m.cell_w_off || !m.cell_h_off) {
        return false;
    }

    for (size_t k = 0x200u; k + 12u <= 0x380u; k += 4u) {
        size_t pos = get_item_size_off + k;
        uint32_t w0 = ld_bi_rd32(text + pos);
        uint32_t w1 = ld_bi_rd32(text + pos + 4u);
        uint32_t w2 = ld_bi_rd32(text + pos + 8u);
        if ((w0 & 0xffe00fffu) == 0xb8400040u &&
            w1 == 0x8b1c8000u &&
            (w2 & 0xffe00fffu) == 0xfc400001u) {
            m.icons_off = (w0 >> 12) & 0x1ffu;
            m.icon_sz_off = (w2 >> 12) & 0x1ffu;
            break;
        }
    }
    if (!m.icons_off || !m.icon_sz_off) return false;

    /* Require unmodified Dart AOT frame prologue so an inline hook at
     * GridController.currentConfig entry cannot mislead offset extraction. */
    if (ld_bi_rd32(text + (size_t)get_grid_off + 0x00u) != 0xa9bf79fdu ||
        ld_bi_rd32(text + (size_t)get_grid_off + 0x04u) != 0xaa0f03fdu) {
        return false;
    }

    /* Extract grid_ctrl_thr_off strictly from the entry basic block before any branch/call. */
    for (size_t k = 0x08u; k + 8u <= 0x24u; k += 4u) {
        size_t pos = (size_t)get_grid_off + k;
        uint32_t w0 = ld_bi_rd32(text + pos);
        uint32_t op6 = w0 >> 26;
        if (op6 == 0x05u || op6 == 0x25u ||                     /* b / bl */
            (w0 & 0xff000010u) == 0x54000000u ||                /* b.cond */
            (w0 & 0x7e000000u) == 0x34000000u ||                /* cbz / cbnz */
            (w0 & 0x7e000000u) == 0x36000000u ||                /* tbz / tbnz */
            (w0 & 0xfe000000u) == 0xd6000000u) {                /* br / blr / ret */
            break;
        }
        uint32_t w1 = ld_bi_rd32(text + pos + 4u);
        if (w0 == 0xf9403f40u && (w1 & 0xffc003ffu) == 0xf9400000u) {
            m.grid_ctrl_thr_off = ((w1 >> 10) & 0xfffu) * 8u;
            break;
        }
    }
    if (!m.grid_ctrl_thr_off) return false;

    int64_t rx_val_fn_off = -1;
    for (size_t k = 0x0cu; k + 12u <= 0x60u; k += 4u) {
        size_t pos = (size_t)get_grid_off + k;
        uint32_t w0 = ld_bi_rd32(text + pos);
        uint32_t w1 = ld_bi_rd32(text + pos + 4u);
        uint32_t w2 = ld_bi_rd32(text + pos + 8u);
        if (!m.rx_grid_off && (w0 & 0xffe00fffu) == 0xb8400001u &&
            w1 == 0x8b1c8021u && (w2 >> 26) == 0x25u) {
            m.rx_grid_off = (w0 >> 12) & 0x1ffu;
            rx_val_fn_off = ld_bi_bl_target(pos + 8u, w2);
        }
    }
    if (!m.rx_grid_off || rx_val_fn_off < 0 || (size_t)rx_val_fn_off + 0x50u > text_sz) {
        return false;
    }

    for (size_t k = 0x28u; k + 8u <= 0x50u; k += 4u) {
        size_t pos = (size_t)rx_val_fn_off + k;
        uint32_t w0 = ld_bi_rd32(text + pos);
        uint32_t w1 = ld_bi_rd32(text + pos + 4u);
        if ((w0 & 0xffe00fffu) == 0xb8400020u && w1 == 0x8b1c8000u) {
            m.rx_val_off = (w0 >> 12) & 0x1ffu;
            break;
        }
    }
    if (!m.rx_val_off) return false;

    *out_meta = m;
    return true;
}

static inline bool ld_bi_extract_grid_meta(const uint8_t *text, size_t text_sz,
                                           size_t get_item_size_off,
                                           struct ld_bi_grid_meta *out_meta)
{
    return ld_bi_extract_grid_meta_ex(text, text_sz, get_item_size_off, -1, out_meta);
}

static inline bool ld_bi_decode_compressed_field_load(const uint8_t *text, size_t text_sz,
                                                      size_t pos, uint32_t expected_rn,
                                                      uint32_t expected_rt,
                                                      uint32_t *out_field_off,
                                                      size_t *out_consumed)
{
    if (!text || !out_field_off || expected_rn > 30u || expected_rt > 30u || pos + 4u > text_sz) {
        return false;
    }
    uint32_t w0 = ld_bi_rd32(text + pos);
    /* Form 1: ldur wRt, [xRn, #imm9] (offset <= 0xff) */
    uint32_t ldur_base = 0xb8400000u | (expected_rn << 5) | expected_rt;
    if ((w0 & 0xffe00fffu) == ldur_base) {
        uint32_t imm9 = (w0 >> 12) & 0x1ffu;
        if (imm9 > 0u && imm9 < 0x100u) {
            *out_field_off = imm9;
            if (out_consumed) *out_consumed = 4u;
            return true;
        }
        return false;
    }
    /* Form 2: movz x17, #u16 ; ldr wRt, [xRn, x17] (offset > 0xff) */
    if (pos + 8u <= text_sz && (w0 & 0xffe0001fu) == 0xd2800011u) {
        uint32_t w1 = ld_bi_rd32(text + pos + 4u);
        uint32_t ldr_reg = 0xb8716800u | (expected_rn << 5) | expected_rt;
        if (w1 == ldr_reg) {
            uint32_t imm16 = (w0 >> 5) & 0xffffu;
            if (imm16 > 0u) {
                *out_field_off = imm16;
                if (out_consumed) *out_consumed = 8u;
                return true;
            }
        }
    }
    return false;
}

/* Dynamically locate BigIcon width getter mid-function hook site, extract
 * controller.launcherIconWidth field offset, and extract GridConfig field
 * offsets from its getItemSize/getGridConfig callees. */
static inline uintptr_t ld_big_icon_find_width_site(const uint8_t *text, size_t text_sz,
                                                    uintptr_t text_va,
                                                    uint32_t info_off,
                                                    struct ld_bi_grid_meta *out_meta,
                                                    uint32_t *out_width_field_off)
{
    static const uint32_t kSite[4] = {
        0xb840b001u, 0x8b1c8021u, 0xf85f83a0u, 0xf81f03a1u,
    };
    const size_t kMinBytes = 40u * 4u;
    if (!text || text_sz < kMinBytes || !info_off) return 0;

    uintptr_t found = 0;
    uint32_t found_wf_off = 0;
    struct ld_bi_grid_meta found_meta;
    memset(&found_meta, 0, sizeof found_meta);

    for (size_t i = 0; i + kMinBytes <= text_sz; i += 4u) {
        if (ld_bi_rd32(text + i + 0x00u) != 0xa9bf79fdu ||
            ld_bi_rd32(text + i + 0x04u) != 0xaa0f03fdu ||
            ld_bi_rd32(text + i + 0x08u) != 0xd10081efu ||
            ld_bi_rd32(text + i + 0x0cu) != 0xaa0103e4u ||
            ld_bi_rd32(text + i + 0x10u) != 0xf81f83a1u) {
            continue;
        }
        uint32_t decoded_info = 0;
        size_t info_sz = 0;
        if (!ld_bi_decode_compressed_field_load(text, text_sz, i + 0x14u, 4u, 0u,
                                                &decoded_info, &info_sz) ||
            decoded_info != info_off) {
            continue;
        }
        size_t post_info = i + 0x14u + info_sz;
        if (post_info + 0x18u > text_sz ||
            ld_bi_rd32(text + post_info + 0x00u) != 0x8b1c8000u ||
            ld_bi_rd32(text + post_info + 0x04u) != 0xf841f002u ||
            ld_bi_rd32(text + post_info + 0x08u) != 0xf8427003u ||
            ld_bi_rd32(text + post_info + 0x0cu) != 0x937f7840u ||
            ld_bi_rd32(text + post_info + 0x10u) != 0xeb80045fu) {
            continue;
        }

        uintptr_t site = 0;
        uint32_t wf_off = 0;
        struct ld_bi_grid_meta m;
        memset(&m, 0, sizeof m);
        for (size_t off = 0x40u; off <= 0xa0u && i + off + 0x20u <= text_sz; off += 4u) {
            uint32_t bl = ld_bi_rd32(text + i + off - 4u);
            if ((bl >> 26) != 0x25u) continue;
            if (memcmp(text + i + off, kSite, sizeof(kSite)) != 0) continue;

            uint32_t cand_wf = 0;
            size_t wf_sz = 0;
            if (!ld_bi_decode_compressed_field_load(text, text_sz, i + off + 0x10u, 0u, 2u,
                                                    &cand_wf, &wf_sz)) {
                continue;
            }
            size_t after_wf = i + off + 0x10u + wf_sz;
            if (after_wf + 8u > text_sz ||
                ld_bi_rd32(text + after_wf) != 0x8b1c8042u ||
                ld_bi_rd32(text + after_wf + 4u) != 0xf9402370u) {
                continue;
            }

            int64_t callee_off = ld_bi_bl_target(i + off - 4u, bl);
            if (callee_off < 0) continue;
            if (!ld_bi_extract_grid_meta(text, text_sz, (size_t)callee_off, &m)) continue;

            site = text_va + i + off;
            wf_off = cand_wf;
            break;
        }
        if (!site) continue;

        if (found && found != site) return 0;
        found = site;
        found_wf_off = wf_off;
        found_meta = m;
    }

    if (!found) return 0;
    if (out_meta) *out_meta = found_meta;
    if (out_width_field_off) *out_width_field_off = found_wf_off;
    return found;
}

/* Dynamically locate BigIcon height getter mid-function hook site and extract
 * controller.launcherIconHeight field offset. */
static inline uintptr_t ld_big_icon_find_height_site(const uint8_t *text, size_t text_sz,
                                                     uintptr_t text_va,
                                                     uint32_t info_off,
                                                     uint32_t *out_height_field_off)
{
    const size_t kMinBytes = 60u * 4u;
    if (!text || text_sz < kMinBytes || !info_off) return 0;

    uintptr_t found = 0;
    uint32_t found_hf_off = 0;
    for (size_t i = 0; i + kMinBytes <= text_sz; i += 4u) {
        if (ld_bi_rd32(text + i + 0x00u) != 0xa9bf79fdu ||
            ld_bi_rd32(text + i + 0x04u) != 0xaa0f03fdu ||
            ld_bi_rd32(text + i + 0x08u) != 0xd10061efu ||
            ld_bi_rd32(text + i + 0x0cu) != 0xaa0103e4u ||
            ld_bi_rd32(text + i + 0x10u) != 0xf81f83a1u) {
            continue;
        }
        uint32_t decoded_info = 0;
        size_t info_sz = 0;
        if (!ld_bi_decode_compressed_field_load(text, text_sz, i + 0x14u, 4u, 0u,
                                                &decoded_info, &info_sz) ||
            decoded_info != info_off) {
            continue;
        }
        size_t post_info = i + 0x14u + info_sz;
        if (post_info + 0x18u > text_sz ||
            ld_bi_rd32(text + post_info + 0x00u) != 0x8b1c8000u ||
            ld_bi_rd32(text + post_info + 0x04u) != 0xf841f002u ||
            ld_bi_rd32(text + post_info + 0x08u) != 0xf8427003u ||
            ld_bi_rd32(text + post_info + 0x0cu) != 0x937f7840u ||
            ld_bi_rd32(text + post_info + 0x10u) != 0xeb80045fu) {
            continue;
        }

        uintptr_t site = 0;
        uint32_t hf_off = 0;
        for (size_t off = 0x80u; off <= 0x140u && i + off + 0x18u <= text_sz; off += 4u) {
            if (ld_bi_rd32(text + i + off) != 0x1e603822u) continue; /* fsub d2, d1, d0 */
            if (ld_bi_rd32(text + i + off + 4u) != 0xf85f83a1u) continue; /* ldur x1, [x29, #-8] */
            uint32_t cand_hf = 0;
            size_t hf_sz = 0;
            if (!ld_bi_decode_compressed_field_load(text, text_sz, i + off + 8u, 1u, 2u,
                                                    &cand_hf, &hf_sz)) {
                continue;
            }
            size_t after_hf = i + off + 8u + hf_sz;
            if (after_hf + 8u > text_sz ||
                ld_bi_rd32(text + after_hf) != 0x8b1c8042u ||
                ld_bi_rd32(text + after_hf + 4u) != 0xf9402370u) {
                continue;
            }
            site = text_va + i + off + 4u;
            hf_off = cand_hf;
            break;
        }
        if (!site) continue;

        if (found && found != site) return 0;
        found = site;
        found_hf_off = hf_off;
    }

    if (!found) return 0;
    if (out_height_field_off) *out_height_field_off = found_hf_off;
    return found;
}

/* Dynamically locate the simple-mode branch (`tbnz w1, #4, #0x2c`) inside
 * Dart BigShortcutIconWidget.buildDesktopIcon (0x1ae1470 in 1383).
 * On Pad Dock (container == -101), taking the full desktop-style branch
 * collapses a 1x1 BigIcon's Hero child to 0.0x0.0 (ghost slot).
 * Fails closed (returns 0) unless there is exactly 1 verified match in text. */
static inline uintptr_t ld_big_icon_find_dock_1x1_branch_site(const uint8_t *text, size_t text_sz,
                                                              uintptr_t text_va)
{
    if (!text || text_sz < 0x44u) return 0;

    uintptr_t found = 0;
    for (size_t i = 0x08u; i + 0x2cu <= text_sz; i += 4u) {
        uint32_t ins0 = ld_bi_rd32(text + i);
        if ((ins0 & 0xfff8001fu) != 0x37200001u) continue; /* tbnz w1, #4, #imm */
        int32_t imm14 = (int32_t)((ins0 >> 5) & 0x3fffu);
        if (imm14 & 0x2000) imm14 -= 0x4000;
        if (imm14 * 4 != 0x2c) continue;
        /* Preceding load of this.field_0x1b (bool) */
        if (ld_bi_rd32(text + i - 8u) != 0xb841b001u || /* ldur w1, [x0, #0x1b] */
            ld_bi_rd32(text + i - 4u) != 0x8b1c8021u) { /* add  x1, x1, x28, lsl #32 */
            continue;
        }
        /* Simple-mode fallthrough tail: mov x1, x0; ...; bl; ...; bl; epilogue; ret */
        if (ld_bi_rd32(text + i + 0x04u) != 0xaa0003e1u) continue; /* mov x1, x0 */
        if ((ld_bi_rd32(text + i + 0x10u) >> 26) != 0x25u) continue; /* bl */
        if ((ld_bi_rd32(text + i + 0x1cu) >> 26) != 0x25u) continue; /* bl */
        if (ld_bi_rd32(text + i + 0x20u) != 0xaa1d03efu || /* mov x15, x29 */
            ld_bi_rd32(text + i + 0x24u) != 0xa8c179fdu || /* ldp x29, x30, [x15], #16 */
            ld_bi_rd32(text + i + 0x28u) != 0xd65f03c0u) { /* ret */
            continue;
        }
        uintptr_t site = text_va + i;
        if (found && found != site) return 0; /* ambiguous: fail closed */
        found = site;
    }
    return found;
}

static inline bool ld_bi_decode_fp_load_x(const uint8_t *text, size_t idx,
                                          uint32_t expected_rt, int32_t *out_fp_off)
{
    if (!text || !out_fp_off || expected_rt > 30u) return false;
    uint32_t ins = ld_bi_rd32(text + idx);
    /* Form 1: ldur xRt, [x29, #simm9] */
    if ((ins & 0xffe00fffu) == (0xf84003a0u | expected_rt)) {
        int32_t imm9 = (int32_t)((ins >> 12) & 0x1ffu);
        if (imm9 & 0x100) imm9 -= 0x200;
        *out_fp_off = imm9;
        return true;
    }
    /* Form 2: movn x17, #u16 ; ldr xRt, [x29, x17] */
    if (idx >= 4u && ins == (0xf8716ba0u | expected_rt)) {
        uint32_t prev = ld_bi_rd32(text + idx - 4u);
        if ((prev & 0xffe0001fu) == 0x92800011u) {
            uint32_t imm16 = (prev >> 5) & 0xffffu;
            *out_fp_off = ~(int32_t)imm16;
            return true;
        }
    }
    return false;
}

/* Dynamically locate both SurfaceFlinger BigIcon flight-image fetch sites:
 *   - SfAnimIconCapture._buildLayersFromIconInfo (press pre-create)
 *   - SfWindowAnimImplementor._createIconLayersOnSpot / prepareIconLayers (on-spot)
 * Fails closed (returns 0) unless exactly 2 verified sites sharing the same
 * BigIconGetUtil.loadFlightImage BL target are found in .text. */
static inline int ld_big_icon_find_sf_flight_sites(const uint8_t *text, size_t text_sz,
                                                   uintptr_t text_va,
                                                   struct ld_bi_sf_flight_site out[2])
{
    if (out) memset(out, 0, sizeof(struct ld_bi_sf_flight_site) * 2u);
    if (!text || text_sz < 0x100u || !out) return 0;

    int count = 0;
    int64_t shared_bl_target = -1;
    for (size_t i = 0x20u; i + 16u <= text_sz; i += 4u) {
        if (ld_bi_rd32(text + i) != 0x6b16001fu ||       /* cmp  w0, w22 */
            ld_bi_rd32(text + i + 4u) != 0x910082d0u ||  /* add  x16, x22, #0x20 */
            ld_bi_rd32(text + i + 8u) != 0x9100c2d1u ||  /* add  x17, x22, #0x30 */
            ld_bi_rd32(text + i + 12u) != 0x9a911202u) { /* csel x2, x16, x17, ne */
            continue;
        }
        size_t bl_off = i - 4u;
        int64_t bl_target = ld_bi_bl_target(bl_off, ld_bi_rd32(text + bl_off));
        if (bl_target < 0 || (size_t)bl_target >= text_sz) continue;

        /* Search backward up to 0x220 bytes for the 6-instruction boundary + size null check. */
        size_t lo = (bl_off > 0x220u) ? (bl_off - 0x220u) : 8u;
        if (lo < 8u) lo = 8u;
        bool matched_entry = false;
        size_t entry_off = 0, miss_off = 0;
        for (size_t e = bl_off - 24u; e >= lo; e -= 4u) {
            uint32_t i0 = ld_bi_rd32(text + e);
            if (i0 != 0x6b16003fu) { /* cmp w1, w22 */
                if (e < lo + 4u) break;
                continue;
            }
            uint32_t i1 = ld_bi_rd32(text + e + 4u);
            uint32_t i2 = ld_bi_rd32(text + e + 8u);
            uint32_t i3 = ld_bi_rd32(text + e + 12u);
            uint32_t i4 = ld_bi_rd32(text + e + 16u);
            uint32_t i5 = ld_bi_rd32(text + e + 20u);
            if ((i1 & 0xff00001fu) == 0x54000000u && /* b.eq miss1 */
                i2 == 0xb8463020u &&                 /* ldur w0, [x1, #0x63] */
                i3 == 0x8b1c8000u &&                 /* add  x0, x0, x28, lsl #32 */
                i4 == 0x6b16001fu &&                 /* cmp  w0, w22 */
                (i5 & 0xff00001fu) == 0x54000000u) { /* b.eq miss2 */
                int32_t imm1 = (int32_t)((i1 >> 5) & 0x7ffffu);
                if (imm1 & 0x40000) imm1 -= 0x80000;
                int32_t imm5 = (int32_t)((i5 >> 5) & 0x7ffffu);
                if (imm5 & 0x40000) imm5 -= 0x80000;
                int64_t t1 = (int64_t)(e + 4u) + (int64_t)imm1 * 4;
                int64_t t2 = (int64_t)(e + 20u) + (int64_t)imm5 * 4;
                if (t1 == t2 && t1 > (int64_t)bl_off && (size_t)t1 < text_sz) {
                    entry_off = e;
                    miss_off = (size_t)t1;
                    matched_entry = true;
                    break;
                }
            }
            if (e < lo + 4u) break;
        }
        if (!matched_entry) continue;

        /* Decode boundary stack slot immediately preceding entry_off. */
        int32_t boundary_fp_off = 0;
        if (!ld_bi_decode_fp_load_x(text, entry_off - 4u, 1u, &boundary_fp_off) ||
            boundary_fp_off >= 0) {
            continue;
        }

        /* Decode ShortcutInfoModel load within [bl_off - 24, bl_off - 4]. */
        int32_t info_fp_off = 0;
        uint32_t info_indir_off = 0;
        bool matched_info = false;
        size_t info_lo = (bl_off >= 24u) ? (bl_off - 24u) : 4u;
        for (size_t k = bl_off - 4u; k >= info_lo; k -= 4u) {
            if (ld_bi_decode_fp_load_x(text, k, 1u, &info_fp_off) && info_fp_off < 0) {
                info_indir_off = 0;
                matched_info = true;
                break;
            }
            if (k >= 12u && ld_bi_rd32(text + k) == 0x8b1c8021u) { /* add x1, x1, x28, lsl #32 */
                uint32_t ld_w1 = ld_bi_rd32(text + k - 4u);
                if ((ld_w1 & 0xffe00fffu) == 0xb8400001u) { /* ldur w1, [x0, #imm9] */
                    uint32_t indir = (ld_w1 >> 12) & 0x1ffu;
                    if (indir > 0u && indir < 0x100u) {
                        size_t m_lo = (k >= 20u) ? (k - 20u) : 4u;
                        for (size_t m = k - 8u; m >= m_lo; m -= 4u) {
                            if (ld_bi_decode_fp_load_x(text, m, 0u, &info_fp_off) &&
                                info_fp_off < 0) {
                                info_indir_off = indir;
                                matched_info = true;
                                break;
                            }
                            if (m < m_lo + 4u) break;
                        }
                    }
                }
            }
            if (matched_info || k < info_lo + 4u) break;
        }
        if (!matched_info) continue;

        if (count >= 2) {
            memset(out, 0, sizeof(struct ld_bi_sf_flight_site) * 2u);
            return 0; /* ambiguous: fail closed */
        }
        if (count == 0) {
            shared_bl_target = bl_target;
        } else if (bl_target != shared_bl_target) {
            memset(out, 0, sizeof(struct ld_bi_sf_flight_site) * 2u);
            return 0; /* mismatched loadFlightImage target: fail closed */
        }
        out[count].entry_va = text_va + entry_off;
        out[count].continue_va = text_va + entry_off + 24u;
        out[count].miss_va = text_va + miss_off;
        out[count].post_bl_va = text_va + i;
        out[count].boundary_fp_off = boundary_fp_off;
        out[count].info_fp_off = info_fp_off;
        out[count].info_indir_off = info_indir_off;
        count++;
    }
    if (count != 2) {
        memset(out, 0, sizeof(struct ld_bi_sf_flight_site) * 2u);
        return 0;
    }
    return count;
}

/* ===== Symbol-table-driven resolvers (.gnu_debugdata ELF64 .symtab) =====
 * Resolve named Rust / Dart AOT functions directly from on-disk .gnu_debugdata,
 * then validate prologues and extract mid-function sites / field offsets strictly
 * within each resolved function's [vaddr, vaddr + size) range. */

static inline bool ld_bi_sym_to_text_range(uintptr_t sym_vaddr, size_t sym_size,
                                           uintptr_t elf_base, uintptr_t text_va,
                                           size_t text_sz, size_t *out_off, size_t *out_len)
{
    if (!sym_vaddr || sym_size < 16u || !out_off || !out_len) return false;
    uintptr_t rt = elf_base + sym_vaddr;
    if (rt < text_va) return false;
    size_t off = (size_t)(rt - text_va);
    if (off >= text_sz || sym_size > text_sz - off) return false;
    *out_off = off;
    *out_len = sym_size;
    return true;
}

static inline uintptr_t ld_big_icon_find_rust_support_by_sym(const struct ld_bi_sym_table *symtab,
                                                             const uint8_t *text, size_t text_sz,
                                                             uintptr_t text_va, uintptr_t elf_base)
{
    static const char kRustPathInner[] =
        "12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25is_support_big_icon_inner";
    static const char kRustPathOuter[] =
        "12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils19is_support_big_icon";
    if (!symtab || !text || text_sz < 16u) return 0;
    uintptr_t sym_va = 0;
    size_t sym_sz = 0;
    if (!ld_bi_sym_find_rust_unique(symtab, kRustPathInner, &sym_va, &sym_sz) &&
        !ld_bi_sym_find_rust_unique(symtab, kRustPathOuter, &sym_va, &sym_sz)) {
        return 0;
    }
    size_t off = 0, len = 0;
    if (!ld_bi_sym_to_text_range(sym_va, sym_sz, elf_base, text_va, text_sz, &off, &len)) return 0;
    /* Verify standard AArch64 frame prologue at entry. */
    if ((ld_bi_rd32(text + off) & 0xffc003ffu) != 0xd10003ffu ||
        (ld_bi_rd32(text + off + 4u) & 0xffc07fffu) != 0xa9007bfdu) {
        return 0;
    }
    return text_va + off;
}

static inline uintptr_t ld_big_icon_find_dart_fn_by_sym(const struct ld_bi_sym_table *symtab,
                                                        const char *sym_name,
                                                        const uint8_t *text, size_t text_sz,
                                                        uintptr_t text_va, uintptr_t elf_base)
{
    if (!symtab || !sym_name || !text || text_sz < 16u) return 0;
    uintptr_t sym_va = 0;
    size_t sym_sz = 0;
    if (!ld_bi_sym_find_unique(symtab, sym_name, &sym_va, &sym_sz)) return 0;
    size_t off = 0, len = 0;
    if (!ld_bi_sym_to_text_range(sym_va, sym_sz, elf_base, text_va, text_sz, &off, &len)) return 0;
    /* Verify Dart AOT frame prologue: stp x29, x30, [x15, #-0x10]! ; mov x29, x15 */
    if (ld_bi_rd32(text + off) != 0xa9bf79fdu ||
        ld_bi_rd32(text + off + 4u) != 0xaa0f03fdu) {
        return 0;
    }
    return text_va + off;
}

static inline uintptr_t ld_big_icon_find_width_site_by_sym(const struct ld_bi_sym_table *symtab,
                                                           const uint8_t *text, size_t text_sz,
                                                           uintptr_t text_va, uintptr_t elf_base,
                                                           uint32_t info_off,
                                                           struct ld_bi_grid_meta *out_meta,
                                                           uint32_t *out_width_field_off)
{
    static const uint32_t kSite[4] = {
        0xb840b001u, 0x8b1c8021u, 0xf85f83a0u, 0xf81f03a1u,
    };
    if (!symtab || !text || !info_off) return 0;
    uintptr_t vas[8] = {0};
    size_t szs[8] = {0};
    size_t n = ld_bi_sym_find_all(symtab, "ShortCutCommonMixin.launcherBigIconWidth", vas, szs, 8u);
    if (n == 0u || n > 8u) return 0;

    uintptr_t gc_va = 0;
    size_t gc_sz = 0;
    int64_t sym_grid_cfg_off = -1;
    if (ld_bi_sym_find_unique(symtab, "GridController.currentConfig", &gc_va, &gc_sz)) {
        size_t gc_off = 0, gc_len = 0;
        if (ld_bi_sym_to_text_range(gc_va, gc_sz, elf_base, text_va, text_sz, &gc_off, &gc_len)) {
            sym_grid_cfg_off = (int64_t)gc_off;
        }
    }

    uintptr_t found = 0;
    uint32_t found_wf = 0;
    struct ld_bi_grid_meta found_meta;
    memset(&found_meta, 0, sizeof found_meta);

    for (size_t idx = 0; idx < n; idx++) {
        size_t fn_off = 0, fn_len = 0;
        if (!ld_bi_sym_to_text_range(vas[idx], szs[idx], elf_base, text_va, text_sz, &fn_off, &fn_len)) {
            continue;
        }
        if (fn_len < 0x80u) continue;
        if (ld_bi_rd32(text + fn_off) != 0xa9bf79fdu ||
            ld_bi_rd32(text + fn_off + 4u) != 0xaa0f03fdu) {
            continue;
        }
        /* Confirm this mixin instantiation belongs to ShortcutIconController via info_off. */
        bool has_info = false;
        for (size_t k = 0x0cu; k <= 0x20u && k + 8u <= fn_len; k += 4u) {
            uint32_t dec = 0;
            size_t cons = 0;
            if (ld_bi_decode_compressed_field_load(text, text_sz, fn_off + k, 4u, 0u, &dec, &cons) &&
                dec == info_off) {
                has_info = true;
                break;
            }
        }
        if (!has_info) continue;

        for (size_t off = 0x30u; off + 0x20u <= fn_len; off += 4u) {
            uint32_t bl = ld_bi_rd32(text + fn_off + off - 4u);
            if ((bl >> 26) != 0x25u) continue;
            if (memcmp(text + fn_off + off, kSite, sizeof(kSite)) != 0) continue;

            uint32_t cand_wf = 0;
            size_t wf_sz = 0;
            if (!ld_bi_decode_compressed_field_load(text, text_sz, fn_off + off + 0x10u, 0u, 2u,
                                                    &cand_wf, &wf_sz)) {
                continue;
            }
            size_t after_wf = fn_off + off + 0x10u + wf_sz;
            if (after_wf + 8u > fn_off + fn_len ||
                ld_bi_rd32(text + after_wf) != 0x8b1c8042u ||
                ld_bi_rd32(text + after_wf + 4u) != 0xf9402370u) {
                continue;
            }
            int64_t callee_off = ld_bi_bl_target(fn_off + off - 4u, bl);
            if (callee_off < 0) continue;
            struct ld_bi_grid_meta m;
            if (!ld_bi_extract_grid_meta_ex(text, text_sz, (size_t)callee_off, sym_grid_cfg_off, &m)) continue;

            uintptr_t site = text_va + fn_off + off;
            if (found && found != site) return 0;
            found = site;
            found_wf = cand_wf;
            found_meta = m;
            break;
        }
    }
    if (!found) return 0;
    if (out_meta) *out_meta = found_meta;
    if (out_width_field_off) *out_width_field_off = found_wf;
    return found;
}

static inline uintptr_t ld_big_icon_find_height_site_by_sym(const struct ld_bi_sym_table *symtab,
                                                            const uint8_t *text, size_t text_sz,
                                                            uintptr_t text_va, uintptr_t elf_base,
                                                            uint32_t info_off,
                                                            uint32_t *out_height_field_off)
{
    if (!symtab || !text || !info_off) return 0;
    uintptr_t vas[8] = {0};
    size_t szs[8] = {0};
    size_t n = ld_bi_sym_find_all(symtab, "ShortCutCommonMixin.launcherBigIconHeight", vas, szs, 8u);
    if (n == 0u || n > 8u) return 0;

    uintptr_t found = 0;
    uint32_t found_hf = 0;

    for (size_t idx = 0; idx < n; idx++) {
        size_t fn_off = 0, fn_len = 0;
        if (!ld_bi_sym_to_text_range(vas[idx], szs[idx], elf_base, text_va, text_sz, &fn_off, &fn_len)) {
            continue;
        }
        if (fn_len < 0x80u) continue;
        if (ld_bi_rd32(text + fn_off) != 0xa9bf79fdu ||
            ld_bi_rd32(text + fn_off + 4u) != 0xaa0f03fdu) {
            continue;
        }
        bool has_info = false;
        for (size_t k = 0x0cu; k <= 0x20u && k + 8u <= fn_len; k += 4u) {
            uint32_t dec = 0;
            size_t cons = 0;
            if (ld_bi_decode_compressed_field_load(text, text_sz, fn_off + k, 4u, 0u, &dec, &cons) &&
                dec == info_off) {
                has_info = true;
                break;
            }
        }
        if (!has_info) continue;

        for (size_t off = 0x40u; off + 0x18u <= fn_len; off += 4u) {
            if (ld_bi_rd32(text + fn_off + off) != 0x1e603822u) continue; /* fsub d2, d1, d0 */
            uint32_t cand_hf = 0;
            uint32_t next_w = ld_bi_rd32(text + fn_off + off + 4u);
            if (next_w == 0xf85f83a1u) {
                /* Form A (8.01.03.*): late-field guard immediately after fsub d2, d1, d0. */
                size_t hf_sz = 0;
                if (!ld_bi_decode_compressed_field_load(text, text_sz, fn_off + off + 8u, 1u, 2u,
                                                        &cand_hf, &hf_sz)) {
                    continue;
                }
                size_t after_hf = fn_off + off + 8u + hf_sz;
                if (after_hf + 8u > fn_off + fn_len ||
                    ld_bi_rd32(text + after_hf) != 0x8b1c8042u ||
                    ld_bi_rd32(text + after_hf + 4u) != 0xf9402370u) {
                    continue;
                }
            } else if (next_w == 0xa9460740u) {
                /* Form B (8.01.02.8604): inline TLAB Double alloc, then stur w0, [x1, #hf]. */
                for (size_t s = 0x14u; s + 8u <= 0x40u && off + s + 8u <= fn_len; s += 4u) {
                    if (ld_bi_rd32(text + fn_off + off + s) == 0xf85f83a1u) {
                        uint32_t st = ld_bi_rd32(text + fn_off + off + s + 4u);
                        if ((st & 0xffe00fffu) == 0xb8000020u) {
                            uint32_t imm9 = (st >> 12) & 0x1ffu;
                            if (imm9 > 0u && imm9 < 0x100u) {
                                cand_hf = imm9;
                                break;
                            }
                        }
                    }
                }
                if (!cand_hf) continue;
            } else {
                continue;
            }
            uintptr_t site = text_va + fn_off + off + 4u;
            if (found && found != site) return 0;
            found = site;
            found_hf = cand_hf;
            break;
        }
    }
    if (!found) return 0;
    if (out_height_field_off) *out_height_field_off = found_hf;
    return found;
}

static inline uintptr_t ld_big_icon_find_dock_1x1_branch_by_sym(const struct ld_bi_sym_table *symtab,
                                                                const uint8_t *text, size_t text_sz,
                                                                uintptr_t text_va, uintptr_t elf_base,
                                                                uint32_t *out_ctrl_off)
{
    if (!symtab || !text) return 0;
    uintptr_t sym_va = 0;
    size_t sym_sz = 0;
    if (!ld_bi_sym_find_unique(symtab, "BigShortcutIconWidget.buildDesktopIcon", &sym_va, &sym_sz)) {
        return 0;
    }
    size_t fn_off = 0, fn_len = 0;
    if (!ld_bi_sym_to_text_range(sym_va, sym_sz, elf_base, text_va, text_sz, &fn_off, &fn_len)) {
        return 0;
    }

    /* Extract BigShortcutIconWidget.controller offset (ldur w0, [x4, #imm9]) from prologue region. */
    uint32_t ctrl_off = 0;
    for (size_t o = 0; o + 4u <= fn_len && o < 0x100u; o += 4u) {
        uint32_t w = ld_bi_rd32(text + fn_off + o);
        if ((w & 0xffe00fffu) == 0xb8400080u) {
            uint32_t imm9 = (w >> 12) & 0x1ffu;
            if (imm9 > 0u && imm9 < 0x100u) {
                ctrl_off = imm9;
                break;
            }
        }
    }

    /* Locate simple-mode branch dynamically inside buildDesktopIcon:
     *   ldur w1, [x0, #imm9] ; add x1, x1, x28, lsl #32 ; tbnz w1, #4, #delta
     * followed by fallthrough tail: mov x1, x0 ; ... (2 BLs) ... ; mov x15, x29 ; ldp ; ret. */
    uintptr_t found = 0;
    for (size_t i = 0x08u; i + 0x20u <= fn_len; i += 4u) {
        uint32_t ins0 = ld_bi_rd32(text + fn_off + i);
        if ((ins0 & 0xfff8001fu) != 0x37200001u) continue; /* tbnz w1, #4, #imm */
        int32_t imm14 = (int32_t)((ins0 >> 5) & 0x3fffu);
        if (imm14 & 0x2000) imm14 -= 0x4000;
        if (imm14 * 4 < 0x20 || imm14 * 4 > 0x48) continue;
        size_t delta = (size_t)(imm14 * 4);
        if (i + delta > fn_len) continue;

        uint32_t ld_flag = ld_bi_rd32(text + fn_off + i - 8u);
        if ((ld_flag & 0xffe00fffu) != 0xb8400001u || /* ldur w1, [x0, #imm9] */
            ld_bi_rd32(text + fn_off + i - 4u) != 0x8b1c8021u) {
            continue;
        }
        if (ld_bi_rd32(text + fn_off + i + 4u) != 0xaa0003e1u) continue; /* mov x1, x0 */
        /* Epilogue must sit right before the branch target (delta - 12..delta). */
        if (ld_bi_rd32(text + fn_off + i + delta - 12u) != 0xaa1d03efu ||
            ld_bi_rd32(text + fn_off + i + delta - 8u) != 0xa8c179fdu ||
            ld_bi_rd32(text + fn_off + i + delta - 4u) != 0xd65f03c0u) {
            continue;
        }
        unsigned bl_cnt = 0;
        for (size_t k = 8u; k + 12u <= delta; k += 4u) {
            if ((ld_bi_rd32(text + fn_off + i + k) >> 26) == 0x25u) bl_cnt++;
        }
        if (bl_cnt < 2u) continue;

        uintptr_t site = text_va + fn_off + i;
        if (found && found != site) return 0;
        found = site;
    }
    if (!found) return 0;
    if (out_ctrl_off) *out_ctrl_off = ctrl_off;
    return found;
}

/* Pre-loadFlightImage launchers (e.g. 8.01.02.8604) decode BigIcons into
 * IconCacheV2._cache via BigIconGetUtil.getLargeIconSync -> _BigIconState.getImage.
 * Because Dock 1x1 simple-mode omits RepaintBoundary, both SF capture paths miss
 * boundary and fall back to the regular 1x1 app icon. Capturing the real BigIcon
 * cache key string after getLargeIconSync and looking it up read-only in
 * IconCacheV2._cache lets Path A reuse IconCacheV2.getIconImageIfNull and Path B
 * reuse Image.clone with zero extra Dart frames and full GC safety. */
struct ld_bi_legacy_sf_sites {
    uintptr_t capture_key_site;
    uintptr_t sf_a_lookup_site;
    uintptr_t sf_b_lookup_site;
    uint32_t cache_static_off;
    uint32_t widget_key_off;
    uint32_t one_byte_str_cid;
    int32_t build_info_fp_off;
    int32_t sf_a_info_fp_off;
    int32_t sf_b_info_fp_off;
};

static inline bool ld_bi_decode_fp_load(const uint8_t *text, size_t off, uint32_t expected_rt,
                                        int32_t *out_fp_off)
{
    uint32_t w = ld_bi_rd32(text + off);
    /* Form 1: ldur xRt, [x29, #imm9] */
    if ((w & 0xffe00fffu) == (0xf84003a0u | (expected_rt & 0x1fu))) {
        int32_t imm9 = (int32_t)((w >> 12) & 0x1ffu);
        if (imm9 & 0x100) imm9 -= 0x200;
        if (imm9 < 0 && imm9 >= -0x200) {
            if (out_fp_off) *out_fp_off = imm9;
            return true;
        }
    }
    /* Form 2: movn x17, #imm16 ; ldr xRt, [x29, x17] */
    if (off >= 4u && w == (0xf8716ba0u | (expected_rt & 0x1fu))) {
        uint32_t prev = ld_bi_rd32(text + off - 4u);
        if ((prev & 0xffe0001fu) == 0x92800011u) {
            uint32_t hw = (prev >> 21) & 3u;
            if (hw == 0u) {
                int32_t val = ~(int32_t)((prev >> 5) & 0xffffu);
                if (val < 0 && val >= -0x400) {
                    if (out_fp_off) *out_fp_off = val;
                    return true;
                }
            }
        }
    }
    return false;
}

static inline bool ld_big_icon_find_legacy_sf_sites_by_sym(
    const struct ld_bi_sym_table *symtab,
    const uint8_t *text, size_t text_sz,
    uintptr_t text_va, uintptr_t elf_base,
    struct ld_bi_legacy_sf_sites *out)
{
    if (out) memset(out, 0, sizeof *out);
    if (!symtab || !text || !out) return false;

    /* Never engage legacy path if BigIconGetUtil.loadFlightImage exists. */
    uintptr_t dummy_va = 0;
    size_t dummy_sz = 0;
    if (ld_bi_sym_find_unique(symtab, "BigIconGetUtil.loadFlightImage", &dummy_va, &dummy_sz)) {
        return false;
    }

    uintptr_t build_va = 0, sync_va = 0, bkey_va = 0;
    uintptr_t cache_get_va = 0, cache_abs_va = 0, dkey_va = 0;
    uintptr_t sf_a_va = 0, sf_b_va = 0, snap_va = 0, clone_va = 0, hash_va = 0;
    size_t build_sz = 0, sync_sz = 0, bkey_sz = 0;
    size_t cache_get_sz = 0, cache_abs_sz = 0, dkey_sz = 0;
    size_t sf_a_sz = 0, sf_b_sz = 0, snap_sz = 0, clone_sz = 0, hash_sz = 0;

    if (!ld_bi_sym_find_unique(symtab, "BigShortcutIconWidget.buildDesktopIcon", &build_va, &build_sz) ||
        !ld_bi_sym_find_unique(symtab, "BigIconGetUtil.getLargeIconSync", &sync_va, &sync_sz) ||
        !ld_bi_sym_find_unique(symtab, "BigIconGetUtil.buildCacheKey", &bkey_va, &bkey_sz) ||
        !ld_bi_sym_find_unique(symtab, "IconCacheV2.getIconImageIfNull", &cache_get_va, &cache_get_sz) ||
        !ld_bi_sym_find_unique(symtab, "IconCacheV2.getIconImageIfAbsent", &cache_abs_va, &cache_abs_sz) ||
        !ld_bi_sym_find_unique(symtab, "IconCacheV2.desktopIconCacheKey", &dkey_va, &dkey_sz) ||
        !ld_bi_sym_find_unique(symtab, "SfAnimIconCapture._buildLayersFromIconInfo", &sf_a_va, &sf_a_sz) ||
        !ld_bi_sym_find_unique(symtab, "SfWindowAnimImplementor.prepareIconLayers", &sf_b_va, &sf_b_sz) ||
        !ld_bi_sym_find_unique(symtab, "BigIconCache.getSnapshot", &snap_va, &snap_sz) ||
        !ld_bi_sym_find_unique(symtab, "Image.clone", &clone_va, &clone_sz) ||
        !ld_bi_sym_find_unique(symtab, "_getHash", &hash_va, &hash_sz)) {
        return false;
    }

    size_t build_off = 0, build_len = 0, sync_off = 0, sync_len = 0, bkey_off = 0, bkey_len = 0;
    size_t cg_off = 0, cg_len = 0, ca_off = 0, ca_len = 0, dkey_off = 0, dkey_len = 0;
    size_t sfa_off = 0, sfa_len = 0, sfb_off = 0, sfb_len = 0;
    size_t snap_off = 0, snap_len = 0, clone_off = 0, clone_len = 0, hash_off = 0, hash_len = 0;
    if (!ld_bi_sym_to_text_range(build_va, build_sz, elf_base, text_va, text_sz, &build_off, &build_len) ||
        !ld_bi_sym_to_text_range(sync_va, sync_sz, elf_base, text_va, text_sz, &sync_off, &sync_len) ||
        !ld_bi_sym_to_text_range(bkey_va, bkey_sz, elf_base, text_va, text_sz, &bkey_off, &bkey_len) ||
        !ld_bi_sym_to_text_range(cache_get_va, cache_get_sz, elf_base, text_va, text_sz, &cg_off, &cg_len) ||
        !ld_bi_sym_to_text_range(cache_abs_va, cache_abs_sz, elf_base, text_va, text_sz, &ca_off, &ca_len) ||
        !ld_bi_sym_to_text_range(dkey_va, dkey_sz, elf_base, text_va, text_sz, &dkey_off, &dkey_len) ||
        !ld_bi_sym_to_text_range(sf_a_va, sf_a_sz, elf_base, text_va, text_sz, &sfa_off, &sfa_len) ||
        !ld_bi_sym_to_text_range(sf_b_va, sf_b_sz, elf_base, text_va, text_sz, &sfb_off, &sfb_len) ||
        !ld_bi_sym_to_text_range(snap_va, snap_sz, elf_base, text_va, text_sz, &snap_off, &snap_len) ||
        !ld_bi_sym_to_text_range(clone_va, clone_sz, elf_base, text_va, text_sz, &clone_off, &clone_len) ||
        !ld_bi_sym_to_text_range(hash_va, hash_sz, elf_base, text_va, text_sz, &hash_off, &hash_len)) {
        return false;
    }

    struct ld_bi_legacy_sf_sites res;
    memset(&res, 0, sizeof res);
    res.one_byte_str_cid = 0x5eu;

    /* 1. capture_key_site & build_info_fp_off in buildDesktopIcon */
    unsigned cap_cnt = 0;
    for (size_t i = 0x20u; i + 20u <= build_len; i += 4u) {
        uint32_t w = ld_bi_rd32(text + build_off + i);
        if ((w >> 26) != 0x25u) continue;
        if (ld_bi_bl_target(build_off + i, w) != (int64_t)sync_off) continue;
        int32_t info_fp = 0;
        bool got_info = false;
        size_t lo = (i > 32u) ? (i - 32u) : 0u;
        for (size_t k = i - 4u; k >= lo; k -= 4u) {
            if (ld_bi_decode_fp_load(text, build_off + k, 1u, &info_fp)) {
                got_info = true;
                break;
            }
            if (k < lo + 4u) break;
        }
        if (!got_info) continue;
        cap_cnt++;
        res.capture_key_site = text_va + build_off + i + 4u;
        res.build_info_fp_off = info_fp;
    }
    if (cap_cnt != 1u) return false;

    /* 2. widget_key_off in BigIconGetUtil.getLargeIconSync */
    unsigned wk_cnt = 0;
    for (size_t i = 0; i + 40u <= sync_len; i += 4u) {
        uint32_t w = ld_bi_rd32(text + sync_off + i);
        if ((w >> 26) != 0x25u) continue;
        if (ld_bi_bl_target(sync_off + i, w) != (int64_t)bkey_off) continue;
        for (size_t k = i + 4u; k + 4u <= sync_len && k <= i + 36u; k += 4u) {
            uint32_t sw = ld_bi_rd32(text + sync_off + k);
            /* stur w0, [xN, #imm9] where imm9 is a compressed field offset */
            if ((sw & 0xffe00c1fu) == 0xb8000000u) {
                uint32_t imm9 = (sw >> 12) & 0x1ffu;
                if (imm9 >= 0x07u && imm9 < 0x40u && ((imm9 & 3u) == 3u)) {
                    res.widget_key_off = imm9;
                    wk_cnt++;
                    break;
                }
            }
        }
    }
    if (wk_cnt != 1u || !res.widget_key_off) return false;

    /* 3. cache_static_off in IconCacheV2.getIconImageIfNull, cross-checked in getIconImageIfAbsent */
    uint32_t cg_static = 0;
    for (size_t i = 0; i + 8u <= cg_len; i += 4u) {
        if (ld_bi_rd32(text + cg_off + i) == 0xf9403f40u) { /* ldr x0, [x26, #0x78] */
            uint32_t w1 = ld_bi_rd32(text + cg_off + i + 4u);
            if ((w1 & 0xffc003ffu) == 0xf9400000u) { /* ldr x0, [x0, #imm] */
                uint32_t off = ((w1 >> 10) & 0xfffu) * 8u;
                if (off > 0u) { cg_static = off; break; }
            }
        }
    }
    if (!cg_static) return false;
    bool ca_confirmed = false;
    for (size_t i = 0; i + 8u <= ca_len; i += 4u) {
        if (ld_bi_rd32(text + ca_off + i) == 0xf9403f40u) {
            uint32_t w1 = ld_bi_rd32(text + ca_off + i + 4u);
            if ((w1 & 0xffc003ffu) == 0xf9400000u && (((w1 >> 10) & 0xfffu) * 8u) == cg_static) {
                ca_confirmed = true;
                break;
            }
        }
    }
    if (!ca_confirmed) return false;
    res.cache_static_off = cg_static;

    /* 4. sf_a_lookup_site & sf_a_info_fp_off in SfAnimIconCapture._buildLayersFromIconInfo */
    unsigned sfa_cnt = 0;
    for (size_t i = 0x40u; i + 16u <= sfa_len; i += 4u) {
        uint32_t w0 = ld_bi_rd32(text + sfa_off + i);
        uint32_t w1 = ld_bi_rd32(text + sfa_off + i + 4u);
        uint32_t w2 = ld_bi_rd32(text + sfa_off + i + 8u);
        if ((w0 >> 26) != 0x25u || w1 != 0xaa0003e1u || (w2 >> 26) != 0x25u) continue;
        if (ld_bi_bl_target(sfa_off + i, w0) != (int64_t)dkey_off ||
            ld_bi_bl_target(sfa_off + i + 8u, w2) != (int64_t)cg_off) {
            continue;
        }
        int32_t info_fp = 0;
        bool got_info = false;
        size_t lo = (i > 0x40u) ? (i - 0x40u) : 0u;
        for (size_t k = i - 4u; k >= lo; k -= 4u) {
            if (ld_bi_decode_fp_load(text, sfa_off + k, 0u, &info_fp)) {
                got_info = true;
                break;
            }
            if (k < lo + 4u) break;
        }
        if (!got_info) continue;
        sfa_cnt++;
        res.sf_a_lookup_site = text_va + sfa_off + i + 4u;
        res.sf_a_info_fp_off = info_fp;
    }
    if (sfa_cnt != 1u) return false;

    /* 5. sf_b_lookup_site & sf_b_info_fp_off in SfWindowAnimImplementor.prepareIconLayers */
    unsigned sfb_cnt = 0;
    for (size_t i = 0x40u; i + 20u <= sfb_len; i += 4u) {
        uint32_t w0 = ld_bi_rd32(text + sfb_off + i);
        if ((w0 >> 26) != 0x25u) continue;
        if (ld_bi_bl_target(sfb_off + i, w0) != (int64_t)snap_off) continue;
        uint32_t w1 = ld_bi_rd32(text + sfb_off + i + 4u);
        uint32_t w2 = ld_bi_rd32(text + sfb_off + i + 8u);
        uint32_t w3 = ld_bi_rd32(text + sfb_off + i + 12u);
        uint32_t w4 = ld_bi_rd32(text + sfb_off + i + 16u);
        if (w1 != 0x6b16001fu || (w2 & 0xff00001fu) != 0x54000000u ||
            w3 != 0xaa0003e1u || (w4 >> 26) != 0x25u ||
            ld_bi_bl_target(sfb_off + i + 16u, w4) != (int64_t)clone_off) {
            continue;
        }
        int32_t info_fp = 0;
        bool got_info = false;
        size_t lo = (i > 0x100u) ? (i - 0x100u) : 0u;
        for (size_t k = i - 4u; k >= lo; k -= 4u) {
            uint32_t wk = ld_bi_rd32(text + sfb_off + k);
            if ((wk >> 26) == 0x25u && ld_bi_bl_target(sfb_off + k, wk) == (int64_t)hash_off) {
                for (size_t m = k - 4u; m >= lo && m + 16u >= k; m -= 4u) {
                    if (ld_bi_decode_fp_load(text, sfb_off + m, 2u, &info_fp)) {
                        got_info = true;
                        break;
                    }
                    if (m < lo + 4u) break;
                }
                break;
            }
            if (k < lo + 4u) break;
        }
        if (!got_info) continue;
        sfb_cnt++;
        res.sf_b_lookup_site = text_va + sfb_off + i + 4u;
        res.sf_b_info_fp_off = info_fp;
    }
    if (sfb_cnt != 1u) return false;

    /* 6. Optional: verify OneByteString CID from _StringBase.== */
    uintptr_t seq_va = 0;
    size_t seq_sz = 0;
    if (ld_bi_sym_find_unique(symtab, "_StringBase.==", &seq_va, &seq_sz)) {
        size_t seq_off = 0, seq_len = 0;
        if (ld_bi_sym_to_text_range(seq_va, seq_sz, elf_base, text_va, text_sz, &seq_off, &seq_len)) {
            for (size_t i = 0; i + 8u <= seq_len && i < 0x40u; i += 4u) {
                uint32_t w0 = ld_bi_rd32(text + seq_off + i);
                uint32_t w1 = ld_bi_rd32(text + seq_off + i + 4u);
                if ((w0 & 0xffc003ffu) == 0xd1000090u && w1 == 0xf100061fu) {
                    uint32_t cid = (w0 >> 10) & 0xfffu;
                    if (cid >= 0x20u && cid < 0x400u) res.one_byte_str_cid = cid;
                    break;
                }
            }
        }
    }

    *out = res;
    return true;
}

/* Dynamically extract ShortcutInfoModel field offsets (spanX, spanY, container, iconType)
 * from named functions in .gnu_debugdata, falling back to verified defaults if absent. */
static inline void ld_bi_extract_item_meta_by_sym(const struct ld_bi_sym_table *symtab,
                                                  const uint8_t *text, size_t text_sz,
                                                  uintptr_t text_va, uintptr_t elf_base,
                                                  uint32_t info_off,
                                                  struct ld_bi_item_meta *out)
{
    if (!out) return;
    out->icon_type_off = 0x17u;
    out->span_x_off = 0x1fu;
    out->span_y_off = 0x27u;
    out->container_off = 0x47u;
    if (!symtab || !text) return;

    /* 1. span_x / span_y from ShortCutCommonMixin.launcherBigIconWidth */
    uintptr_t vas[8] = {0};
    size_t szs[8] = {0};
    size_t n = ld_bi_sym_find_all(symtab, "ShortCutCommonMixin.launcherBigIconWidth", vas, szs, 8u);
    for (size_t idx = 0; idx < n && idx < 8u && info_off; idx++) {
        size_t fn_off = 0, fn_len = 0;
        if (!ld_bi_sym_to_text_range(vas[idx], szs[idx], elf_base, text_va, text_sz, &fn_off, &fn_len)) {
            continue;
        }
        for (size_t k = 0x0cu; k <= 0x24u && k + 20u <= fn_len; k += 4u) {
            uint32_t dec = 0;
            size_t cons = 0;
            if (!ld_bi_decode_compressed_field_load(text, text_sz, fn_off + k, 4u, 0u, &dec, &cons) ||
                dec != info_off) {
                continue;
            }
            size_t p = fn_off + k + cons;
            if (p + 12u <= fn_off + fn_len && ld_bi_rd32(text + p) == 0x8b1c8000u) {
                uint32_t wx = ld_bi_rd32(text + p + 4u);
                uint32_t wy = ld_bi_rd32(text + p + 8u);
                if ((wx & 0xffe00fffu) == 0xf8400002u && (wy & 0xffe00fffu) == 0xf8400003u) {
                    uint32_t sx = (wx >> 12) & 0x1ffu;
                    uint32_t sy = (wy >> 12) & 0x1ffu;
                    if (sx > 0u && sx < 0x100u && sy > 0u && sy < 0x100u) {
                        out->span_x_off = sx;
                        out->span_y_off = sy;
                    }
                }
            }
            break;
        }
    }

    /* 2. container_off from ShortCutCommonMixin.isInHotseat (ldur xN, [xM, #imm] ; cmn xN, #101) */
    n = ld_bi_sym_find_all(symtab, "ShortCutCommonMixin.isInHotseat", vas, szs, 8u);
    for (size_t idx = 0; idx < n && idx < 8u; idx++) {
        size_t fn_off = 0, fn_len = 0;
        if (!ld_bi_sym_to_text_range(vas[idx], szs[idx], elf_base, text_va, text_sz, &fn_off, &fn_len)) {
            continue;
        }
        for (size_t o = 0; o + 8u <= fn_len; o += 4u) {
            uint32_t w0 = ld_bi_rd32(text + fn_off + o);
            uint32_t w1 = ld_bi_rd32(text + fn_off + o + 4u);
            if ((w1 & 0xfffffc1fu) == 0xb101941fu) { /* cmn xN, #101 */
                uint32_t rn = (w1 >> 5) & 0x1fu;
                if ((w0 & 0xffe0001fu) == (0xf8400000u | rn)) {
                    uint32_t imm9 = (w0 >> 12) & 0x1ffu;
                    if (imm9 > 0u && imm9 < 0x100u) {
                        out->container_off = imm9;
                        break;
                    }
                }
            }
        }
    }

    /* 3. icon_type_off from SfAnimIconCapture._buildLayersFromIconInfo (ldur xN, [xM, #imm] ; cmp xN, #8) */
    uintptr_t sf0_va = 0;
    size_t sf0_sz = 0;
    if (ld_bi_sym_find_unique(symtab, "SfAnimIconCapture._buildLayersFromIconInfo", &sf0_va, &sf0_sz)) {
        size_t fn_off = 0, fn_len = 0;
        if (ld_bi_sym_to_text_range(sf0_va, sf0_sz, elf_base, text_va, text_sz, &fn_off, &fn_len)) {
            for (size_t o = 0; o + 8u <= fn_len; o += 4u) {
                uint32_t w0 = ld_bi_rd32(text + fn_off + o);
                uint32_t w1 = ld_bi_rd32(text + fn_off + o + 4u);
                if ((w1 & 0xfffffc1fu) == 0xf100201fu) { /* cmp xN, #8 */
                    uint32_t rn = (w1 >> 5) & 0x1fu;
                    if ((w0 & 0xffe0001fu) == (0xf8400000u | rn)) {
                        uint32_t imm9 = (w0 >> 12) & 0x1ffu;
                        if (imm9 > 0u && imm9 < 0x100u) {
                            out->icon_type_off = imm9;
                            break;
                        }
                    }
                }
            }
        }
    }
}

static inline bool ld_bi_find_sf_site_in_fn(const uint8_t *text, size_t text_sz, uintptr_t text_va,
                                            size_t fn_off, size_t fn_len, int64_t expected_bl_target,
                                            struct ld_bi_sf_flight_site *out)
{
    if (!text || !out || fn_off + fn_len > text_sz || fn_len < 0x40u) return false;
    bool found = false;
    struct ld_bi_sf_flight_site res;
    memset(&res, 0, sizeof res);

    for (size_t i = fn_off + 0x20u; i + 16u <= fn_off + fn_len; i += 4u) {
        if (ld_bi_rd32(text + i) != 0x6b16001fu ||
            ld_bi_rd32(text + i + 4u) != 0x910082d0u ||
            ld_bi_rd32(text + i + 8u) != 0x9100c2d1u ||
            ld_bi_rd32(text + i + 12u) != 0x9a911202u) {
            continue;
        }
        size_t bl_off = i - 4u;
        int64_t bl_target = ld_bi_bl_target(bl_off, ld_bi_rd32(text + bl_off));
        if (bl_target != expected_bl_target) continue;

        size_t lo = (bl_off > fn_off + 0x220u) ? (bl_off - 0x220u) : (fn_off + 8u);
        if (lo < fn_off + 8u) lo = fn_off + 8u;
        bool matched_entry = false;
        size_t entry_off = 0, miss_off = 0;
        for (size_t e = bl_off - 24u; e >= lo; e -= 4u) {
            if (ld_bi_rd32(text + e) == 0x6b16003fu) {
                uint32_t i1 = ld_bi_rd32(text + e + 4u);
                uint32_t i2 = ld_bi_rd32(text + e + 8u);
                uint32_t i3 = ld_bi_rd32(text + e + 12u);
                uint32_t i4 = ld_bi_rd32(text + e + 16u);
                uint32_t i5 = ld_bi_rd32(text + e + 20u);
                if ((i1 & 0xff00001fu) == 0x54000000u &&
                    (i2 & 0xffe00fffu) == 0xb8400020u && /* ldur w0, [x1, #render_box_size_off] */
                    (((i2 >> 12) & 0x1ffu) > 0u && ((i2 >> 12) & 0x1ffu) < 0x100u) &&
                    i3 == 0x8b1c8000u &&
                    i4 == 0x6b16001fu &&
                    (i5 & 0xff00001fu) == 0x54000000u) {
                    int32_t imm1 = (int32_t)((i1 >> 5) & 0x7ffffu);
                    if (imm1 & 0x40000) imm1 -= 0x80000;
                    int32_t imm5 = (int32_t)((i5 >> 5) & 0x7ffffu);
                    if (imm5 & 0x40000) imm5 -= 0x80000;
                    int64_t t1 = (int64_t)(e + 4u) + (int64_t)imm1 * 4;
                    int64_t t2 = (int64_t)(e + 20u) + (int64_t)imm5 * 4;
                    if (t1 == t2 && t1 > (int64_t)bl_off && (size_t)t1 < fn_off + fn_len) {
                        entry_off = e;
                        miss_off = (size_t)t1;
                        matched_entry = true;
                        break;
                    }
                }
            }
            if (e < lo + 4u) break;
        }
        if (!matched_entry) continue;

        int32_t boundary_fp_off = 0;
        if (!ld_bi_decode_fp_load_x(text, entry_off - 4u, 1u, &boundary_fp_off) ||
            boundary_fp_off >= 0) {
            continue;
        }

        int32_t info_fp_off = 0;
        uint32_t info_indir_off = 0;
        bool matched_info = false;
        size_t info_lo = (bl_off >= fn_off + 24u) ? (bl_off - 24u) : (fn_off + 4u);
        for (size_t k = bl_off - 4u; k >= info_lo; k -= 4u) {
            if (ld_bi_decode_fp_load_x(text, k, 1u, &info_fp_off) && info_fp_off < 0) {
                info_indir_off = 0;
                matched_info = true;
                break;
            }
            if (k >= fn_off + 12u && ld_bi_rd32(text + k) == 0x8b1c8021u) {
                uint32_t ld_w1 = ld_bi_rd32(text + k - 4u);
                if ((ld_w1 & 0xffe00fffu) == 0xb8400001u) {
                    uint32_t indir = (ld_w1 >> 12) & 0x1ffu;
                    if (indir > 0u && indir < 0x100u) {
                        size_t m_lo = (k >= fn_off + 20u) ? (k - 20u) : (fn_off + 4u);
                        for (size_t m = k - 8u; m >= m_lo; m -= 4u) {
                            if (ld_bi_decode_fp_load_x(text, m, 0u, &info_fp_off) &&
                                info_fp_off < 0) {
                                info_indir_off = indir;
                                matched_info = true;
                                break;
                            }
                            if (m < m_lo + 4u) break;
                        }
                    }
                }
            }
            if (matched_info || k < info_lo + 4u) break;
        }
        if (!matched_info) continue;

        if (found) return false; /* ambiguous inside same function */
        found = true;
        res.entry_va = text_va + entry_off;
        res.continue_va = text_va + entry_off + 24u;
        res.miss_va = text_va + miss_off;
        res.post_bl_va = text_va + i;
        res.boundary_fp_off = boundary_fp_off;
        res.info_fp_off = info_fp_off;
        res.info_indir_off = info_indir_off;
    }
    if (!found) return false;
    *out = res;
    return true;
}

static inline int ld_big_icon_find_sf_flight_sites_by_sym(const struct ld_bi_sym_table *symtab,
                                                          const uint8_t *text, size_t text_sz,
                                                          uintptr_t text_va, uintptr_t elf_base,
                                                          struct ld_bi_sf_flight_site out[2])
{
    if (out) memset(out, 0, sizeof(struct ld_bi_sf_flight_site) * 2u);
    if (!symtab || !text || !out) return 0;

    uintptr_t load_va = 0, s0_va = 0, s1_va = 0;
    size_t load_sz = 0, s0_sz = 0, s1_sz = 0;
    if (!ld_bi_sym_find_unique(symtab, "BigIconGetUtil.loadFlightImage", &load_va, &load_sz) ||
        !ld_bi_sym_find_unique(symtab, "SfAnimIconCapture._buildLayersFromIconInfo", &s0_va, &s0_sz) ||
        (!ld_bi_sym_find_unique(symtab, "SfWindowAnimImplementor._createIconLayersOnSpot", &s1_va, &s1_sz) &&
         !ld_bi_sym_find_unique(symtab, "SfWindowAnimImplementor.prepareIconLayers", &s1_va, &s1_sz))) {
        return 0;
    }
    size_t load_off = 0, load_len = 0, s0_off = 0, s0_len = 0, s1_off = 0, s1_len = 0;
    if (!ld_bi_sym_to_text_range(load_va, load_sz, elf_base, text_va, text_sz, &load_off, &load_len) ||
        !ld_bi_sym_to_text_range(s0_va, s0_sz, elf_base, text_va, text_sz, &s0_off, &s0_len) ||
        !ld_bi_sym_to_text_range(s1_va, s1_sz, elf_base, text_va, text_sz, &s1_off, &s1_len)) {
        return 0;
    }
    if (!ld_bi_find_sf_site_in_fn(text, text_sz, text_va, s0_off, s0_len, (int64_t)load_off, &out[0]) ||
        !ld_bi_find_sf_site_in_fn(text, text_sz, text_va, s1_off, s1_len, (int64_t)load_off, &out[1])) {
        memset(out, 0, sizeof(struct ld_bi_sf_flight_site) * 2u);
        return 0;
    }
    return 2;
}

/* Resolve all 3 anonymous ShortcutIconWidget closures in a single pass over Dart AOT
 * InstructionsTable using named BL imm26 callee intersections (zero fixed byte scans):
 *   - pad_text_builder : calls _getTopPadding AND _buildTextWidget -> extracts shrink_pp_off
 *   - pad_icon_builder : calls launcherIconHeight (not Width) + dispatch table -> extracts sel & info_off
 *   - notitle_builder  : calls launcherIconHeight AND launcherIconWidth + dispatch table -> extracts sel */
struct ld_bi_shortcut_closures {
    uintptr_t pad_icon_va;
    uintptr_t notitle_va;
    uintptr_t pad_text_va;
    uint32_t pad_sel;
    uint32_t notitle_sel;
    uint32_t info_off;
    uint32_t shrink_pp_off;
};

static inline bool ld_bi_va_in_list(uintptr_t va, const uintptr_t *list, size_t n)
{
    for (size_t i = 0; i < n; i++) {
        if (list[i] == va) return true;
    }
    return false;
}

static inline bool ld_bi_find_shortcut_closures_by_inst_table(const struct ld_bi_sym_table *symtab,
                                                              const struct ld_bi_inst_table *it,
                                                              const uint8_t *text, size_t text_sz,
                                                              uintptr_t text_va, uintptr_t elf_base,
                                                              struct ld_bi_shortcut_closures *out)
{
    if (!out) return false;
    memset(out, 0, sizeof *out);
    if (!symtab || !it || !it->pcs || it->count < 2u || !text || text_sz < 16u) return false;

    uintptr_t top_vas[4] = {0}, txt_vas[4] = {0}, lh_vas[8] = {0}, lw_vas[8] = {0};
    size_t txt_szs[4] = {0}, lh_szs[8] = {0};
    size_t n_top = ld_bi_sym_find_all(symtab, "ShortcutIconWidget._getTopPadding", top_vas, NULL, 4u);
    size_t n_txt = ld_bi_sym_find_all(symtab, "ShortcutIconWidget._buildTextWidget", txt_vas, txt_szs, 4u);
    size_t n_lh  = ld_bi_sym_find_all(symtab, "ShortCutCommonMixin.launcherIconHeight", lh_vas, lh_szs, 8u);
    size_t n_lw  = ld_bi_sym_find_all(symtab, "ShortCutCommonMixin.launcherIconWidth", lw_vas, NULL, 8u);
    if (n_top == 0u || n_top > 4u || n_txt == 0u || n_txt > 4u ||
        n_lh == 0u || n_lh > 8u || n_lw == 0u || n_lw > 8u) {
        return false;
    }

    struct ld_bi_shortcut_closures r;
    memset(&r, 0, sizeof r);
    unsigned cnt_text = 0, cnt_pad = 0, cnt_notitle = 0;
    uintptr_t matched_lh_va = 0, matched_txt_va = 0;

    for (uint32_t i = 0; i + 1u < it->count; i++) {
        uintptr_t base_va = it->inst_va + (uintptr_t)it->pcs[i];
        size_t sz = (size_t)(it->pcs[i + 1u] - it->pcs[i]);
        if (sz < 16u || sz > 0x300u || ld_bi_inst_table_is_named(it, base_va)) continue;
        size_t off = 0, len = 0;
        if (!ld_bi_sym_to_text_range(base_va, sz, elf_base, text_va, text_sz, &off, &len)) continue;
        if (ld_bi_rd32(text + off) != 0xa9bf79fdu || ld_bi_rd32(text + off + 4u) != 0xaa0f03fdu) {
            continue;
        }

        bool has_top = false, has_txt = false, has_lh = false, has_lw = false, has_dt = false;
        uint32_t dt_sel = 0;
        uintptr_t hit_lh = 0, hit_txt = 0;
        for (size_t o = 0; o + 4u <= len; o += 4u) {
            uint32_t w = ld_bi_rd32(text + off + o);
            if ((w >> 26) == 0x25u) {
                int64_t tgt_off = ld_bi_bl_target(off + o, w);
                if (tgt_off >= 0 && (size_t)tgt_off < text_sz) {
                    uintptr_t tgt_sym_va = (text_va + (size_t)tgt_off) - elf_base;
                    if (ld_bi_va_in_list(tgt_sym_va, top_vas, n_top)) has_top = true;
                    if (ld_bi_va_in_list(tgt_sym_va, txt_vas, n_txt)) { has_txt = true; hit_txt = tgt_sym_va; }
                    if (ld_bi_va_in_list(tgt_sym_va, lh_vas, n_lh)) { has_lh = true; hit_lh = tgt_sym_va; }
                    if (ld_bi_va_in_list(tgt_sym_va, lw_vas, n_lw)) has_lw = true;
                }
            } else if (o + 12u <= len && (w & 0xffc003ffu) == 0x9100001eu) {
                if (ld_bi_rd32(text + off + o + 4u) == 0xf87e7abeu &&
                    ld_bi_rd32(text + off + o + 8u) == 0xd63f03c0u) {
                    has_dt = true;
                    dt_sel = (w >> 10) & 0xfffu;
                }
            }
        }

        if (has_top && has_txt) {
            cnt_text++;
            r.pad_text_va = text_va + off;
            matched_txt_va = hit_txt;
        }
        if (has_dt && dt_sel && has_lh && !has_lw) {
            cnt_pad++;
            r.pad_icon_va = text_va + off;
            r.pad_sel = dt_sel;
            matched_lh_va = hit_lh;
        }
        if (has_dt && dt_sel && has_lh && has_lw) {
            cnt_notitle++;
            r.notitle_va = text_va + off;
            r.notitle_sel = dt_sel;
        }
    }

    if (cnt_text != 1u || cnt_pad != 1u || cnt_notitle != 1u || r.pad_sel != r.notitle_sel) {
        return false;
    }

    /* Extract info_off from the exact matched ShortCutCommonMixin.launcherIconHeight callee. */
    size_t lh_sz = 0;
    for (size_t i = 0; i < n_lh; i++) {
        if (lh_vas[i] == matched_lh_va) { lh_sz = lh_szs[i]; break; }
    }
    size_t lh_off = 0, lh_len = 0;
    if (!ld_bi_sym_to_text_range(matched_lh_va, lh_sz, elf_base, text_va, text_sz, &lh_off, &lh_len)) {
        return false;
    }
    for (size_t k = 0x08u; k + 8u <= lh_len && k <= 0x28u; k += 4u) {
        uint32_t dec = 0;
        size_t cons = 0;
        if (ld_bi_decode_compressed_field_load(text, text_sz, lh_off + k, 1u, 0u, &dec, &cons)) {
            r.info_off = dec;
            break;
        }
    }
    if (!r.info_off) return false;

    /* Extract SizedBox.shrink() pool offset from ShortcutIconWidget._buildTextWidget. */
    size_t txt_sz = 0;
    for (size_t i = 0; i < n_txt; i++) {
        if (txt_vas[i] == matched_txt_va) { txt_sz = txt_szs[i]; break; }
    }
    size_t txt_off = 0, txt_len = 0;
    if (!ld_bi_sym_to_text_range(matched_txt_va, txt_sz, elf_base, text_va, text_sz, &txt_off, &txt_len)) {
        return false;
    }
    for (size_t k = 0; k + 12u <= txt_len; k += 4u) {
        uint32_t w0 = ld_bi_rd32(text + txt_off + k);
        uint32_t w1 = ld_bi_rd32(text + txt_off + k + 4u);
        uint32_t w2 = ld_bi_rd32(text + txt_off + k + 8u);
        if ((w0 & 0xfff8001fu) == 0x37200000u &&
            (w1 & 0xffc003ffu) == 0xf9400360u &&
            w2 == 0xaa1d03efu) {
            r.shrink_pp_off = ((w1 >> 10) & 0xfffu) * 8u;
            break;
        }
    }
    if (!r.shrink_pp_off) return false;

    *out = r;
    return true;
}

#ifndef LD_BIG_ICON_UNLOCK_HOST_TEST
#include "dart_heap.h"
#include "dart_observer.h"
#include "dart_routed_observer.h"
#include <elf.h>
#include <fcntl.h>
#include <unistd.h>

static volatile uint8_t g_big_icon_unlock_enabled __attribute__((used));
static volatile uint8_t g_big_icon_align_icon __attribute__((used));
static volatile uint8_t g_big_icon_title_enabled __attribute__((used));
static void *g_orig_big_icon_rust_support __attribute__((used));
static void *g_orig_big_icon_dart_support __attribute__((used));
static void *g_orig_big_icon_pad_builder __attribute__((used));
static void *g_orig_big_icon_notitle_builder __attribute__((used));
static void *g_orig_big_icon_show_title __attribute__((used));
static void *g_orig_big_icon_pad_text_builder __attribute__((used));
static void *g_orig_bi_width_site __attribute__((used));
static void *g_orig_bi_height_site __attribute__((used));
static void *g_orig_big_icon_dock_1x1_branch __attribute__((used));
static struct ld_bi_legacy_sf_sites g_bi_legacy_sf __attribute__((used));
static void *g_orig_bi_legacy_capture __attribute__((used));
static void *g_orig_bi_legacy_sf_a __attribute__((used));
static void *g_orig_bi_legacy_sf_b __attribute__((used));
static volatile uint8_t g_bi_legacy_sf_enabled __attribute__((used));
static uint32_t g_bi_legacy_sf_log_count __attribute__((used));
static pthread_mutex_t g_bi_legacy_key_mu = PTHREAD_MUTEX_INITIALIZER;
struct ld_bi_legacy_key_entry {
    uint8_t valid;
    int64_t key_id;
    uint32_t str_cid;
    uint32_t char_len;
    uint32_t byte_len;
    uint8_t bytes[256];
};
static struct ld_bi_legacy_key_entry g_bi_legacy_keys[16];
static uint32_t g_bi_legacy_key_next;
static struct ld_bi_sf_flight_site g_bi_sf_sites[2] __attribute__((used));
static void *g_orig_bi_sf_entry[2] __attribute__((used));
static void *g_orig_bi_sf_post[2] __attribute__((used));
static volatile uint8_t g_bi_sf_flight_enabled __attribute__((used));
static uint32_t g_bi_sf_log_count __attribute__((used));
static uint32_t g_bi_icon_build_sel __attribute__((used));
static uint32_t g_bi_info_off __attribute__((used));
static uint32_t g_bi_width_field_off __attribute__((used));
static uint32_t g_bi_height_field_off __attribute__((used));
static uint32_t g_bi_dock_ctrl_off __attribute__((used)) = 0x2bu;
static uint32_t g_bi_item_span_x_off __attribute__((used)) = 0x1fu;
static uint32_t g_bi_item_span_y_off __attribute__((used)) = 0x27u;
static uint32_t g_bi_item_container_off __attribute__((used)) = 0x47u;
static uint32_t g_bi_item_icon_type_off __attribute__((used)) = 0x17u;
static uint32_t g_bi_shrink_pp_off __attribute__((used));
static struct ld_bi_grid_meta g_bi_grid_meta __attribute__((used));
static int g_big_icon_rust_attempted;
static int g_big_icon_dart_attempted;
static bool repl_big_icon_rust_support(void)
{
    if (__atomic_load_n(&g_big_icon_unlock_enabled, __ATOMIC_RELAXED)) return true;
    typedef bool (*rust_fn_t)(void);
    rust_fn_t orig = (rust_fn_t)g_orig_big_icon_rust_support;
    return orig ? orig() : false;
}

#if defined(__aarch64__)
__attribute__((naked, used)) static void repl_big_icon_dart_support(void)
{
    __asm__ volatile(
        "adrp x16, g_big_icon_unlock_enabled\n"
        "ldrb w16, [x16, :lo12:g_big_icon_unlock_enabled]\n"
        "cbz  w16, 1f\n"
        "add  x0, x22, #0x20\n"
        "ret\n"
        "1:\n"
        "adrp x16, g_orig_big_icon_dart_support\n"
        "ldr  x16, [x16, :lo12:g_orig_big_icon_dart_support]\n"
        "br   x16\n"
    );
}

/* Direct BigIcon dispatch matching Phone closure 0x17a8a8c:
 * skips launcherIconHeight/Width overwrite and SizedBox/ConstrainedBox 1x1 clamp. */
__attribute__((naked, used)) static void ld_bi_direct_icon_dispatch(void)
{
    __asm__ volatile(
        "stp  x29, x30, [x15, #-0x10]!\n"
        "mov  x29, x15\n"
        "ldr  x0, [x29, #0x18]\n"
        "ldur w1, [x0, #0x17]\n"
        "add  x1, x1, x28, lsl #32\n"
        "ldur w0, [x1, #0xf]\n"
        "add  x0, x0, x28, lsl #32\n"
        "ldur w2, [x1, #0x13]\n"
        "add  x2, x2, x28, lsl #32\n"
        "ldur x1, [x0, #-1]\n"
        "ubfx x1, x1, #0xc, #0x14\n"
        "mov  x16, x0\n"
        "mov  x0, x1\n"
        "mov  x1, x16\n"
        "ldr  x3, [x29, #0x10]\n"
        "adrp x16, g_bi_icon_build_sel\n"
        "ldr  w16, [x16, :lo12:g_bi_icon_build_sel]\n"
        "add  x30, x0, x16\n"
        "ldr  x30, [x21, x30, lsl #3]\n"
        "blr  x30\n"
        "mov  x15, x29\n"
        "ldp  x29, x30, [x15], #0x10\n"
        "ret\n"
    );
}

/* Shared guard macro: uses ONLY scratch regs x9, x10, x11, x16, x17.
 * Preserves x0..x8, x15, x19..x30 on fallback. */
#define LD_BI_ICON_BUILDER_THUNK(NAME, ORIG_SYM) \
__attribute__((naked, used)) static void NAME(void) \
{ \
    __asm__ volatile( \
        "adrp x16, g_big_icon_unlock_enabled\n" \
        "ldrb w16, [x16, :lo12:g_big_icon_unlock_enabled]\n" \
        "cbz  w16, 1f\n" \
        "adrp x16, g_bi_icon_build_sel\n" \
        "ldr  w16, [x16, :lo12:g_bi_icon_build_sel]\n" \
        "cbz  w16, 1f\n" \
        "adrp x17, g_bi_info_off\n" \
        "ldr  w17, [x17, :lo12:g_bi_info_off]\n" \
        "cbz  w17, 1f\n" \
        "ldr  x9, [x15, #0]\n" \
        "tbz  w9, #0, 1f\n" \
        "cmp  x9, x22\n" \
        "b.eq 1f\n" \
        "lsr  x16, x9, #20\n" \
        "cbz  x16, 1f\n" \
        "ldr  w10, [x9, x17]\n" \
        "tbz  w10, #0, 1f\n" \
        "add  x10, x10, x28, lsl #32\n" \
        "cmp  x10, x22\n" \
        "b.eq 1f\n" \
        "ldur x11, [x10, #0x1f]\n" \
        "ldur x16, [x10, #0x27]\n" \
        "cmp  x11, #1\n" \
        "b.lt 1f\n" \
        "cmp  x11, #8\n" \
        "b.gt 1f\n" \
        "cmp  x16, #1\n" \
        "b.lt 1f\n" \
        "cmp  x16, #8\n" \
        "b.gt 1f\n" \
        "cmp  x11, #1\n" \
        "b.gt 2f\n" \
        "cmp  x16, #1\n" \
        "b.le 1f\n" \
        "2:\n" \
        "ldr  w16, [x27, #0x40]\n" \
        "adrp x17, g_bi_width_field_off\n" \
        "ldr  w17, [x17, :lo12:g_bi_width_field_off]\n" \
        "cbz  w17, 1f\n" \
        "ldr  w10, [x9, x17]\n" \
        "tbz  w10, #0, 1f\n" \
        "cmp  w10, w16\n" \
        "b.eq 1f\n" \
        "adrp x17, g_bi_height_field_off\n" \
        "ldr  w17, [x17, :lo12:g_bi_height_field_off]\n" \
        "cbz  w17, 1f\n" \
        "ldr  w10, [x9, x17]\n" \
        "tbz  w10, #0, 1f\n" \
        "cmp  w10, w16\n" \
        "b.eq 1f\n" \
        "b    ld_bi_direct_icon_dispatch\n" \
        "1:\n" \
        "adrp x16, " #ORIG_SYM "\n" \
        "ldr  x16, [x16, :lo12:" #ORIG_SYM "]\n" \
        "br   x16\n" \
    ); \
}

LD_BI_ICON_BUILDER_THUNK(repl_big_icon_pad_builder, g_orig_big_icon_pad_builder)
LD_BI_ICON_BUILDER_THUNK(repl_big_icon_notitle_builder, g_orig_big_icon_notitle_builder)
#undef LD_BI_ICON_BUILDER_THUNK

/* Hook A (0x17a84c4 = shouldHideTitle): force hide=true (x22+0x20) for BigIcon in fill mode (align_icon=0). */
__attribute__((naked, used)) static void repl_big_icon_show_title(void)
{
    __asm__ volatile(
        "adrp x16, g_big_icon_unlock_enabled\n"
        "ldrb w16, [x16, :lo12:g_big_icon_unlock_enabled]\n"
        "cbz  w16, 1f\n"
        "adrp x16, g_big_icon_align_icon\n"
        "ldrb w16, [x16, :lo12:g_big_icon_align_icon]\n"
        "cbnz w16, 1f\n"
        "adrp x17, g_bi_info_off\n"
        "ldr  w17, [x17, :lo12:g_bi_info_off]\n"
        "cbz  w17, 1f\n"
        "mov  x9, x3\n"
        "tbz  w9, #0, 1f\n"
        "cmp  x9, x22\n"
        "b.eq 1f\n"
        "lsr  x16, x9, #20\n"
        "cbz  x16, 1f\n"
        "ldr  w10, [x9, x17]\n"
        "tbz  w10, #0, 1f\n"
        "add  x10, x10, x28, lsl #32\n"
        "cmp  x10, x22\n"
        "b.eq 1f\n"
        "ldur x11, [x10, #0x1f]\n"
        "ldur x16, [x10, #0x27]\n"
        "cmp  x11, #1\n"
        "b.lt 1f\n"
        "cmp  x11, #8\n"
        "b.gt 1f\n"
        "cmp  x16, #1\n"
        "b.lt 1f\n"
        "cmp  x16, #8\n"
        "b.gt 1f\n"
        "cmp  x11, #1\n"
        "b.gt 2f\n"
        "cmp  x16, #1\n"
        "b.le 1f\n"
        "2:\n"
        "add  x0, x22, #0x20\n"
        "ret\n"
        "1:\n"
        "adrp x16, g_orig_big_icon_show_title\n"
        "ldr  x16, [x16, :lo12:g_orig_big_icon_show_title]\n"
        "br   x16\n"
    );
}

/* Hook B (0x17a9514): return const SizedBox.shrink() for BigIcon in aligned+hide-title mode. */
__attribute__((naked, used)) static void repl_big_icon_pad_text_builder(void)
{
    __asm__ volatile(
        "adrp x16, g_big_icon_unlock_enabled\n"
        "ldrb w16, [x16, :lo12:g_big_icon_unlock_enabled]\n"
        "cbz  w16, 1f\n"
        "adrp x16, g_big_icon_align_icon\n"
        "ldrb w16, [x16, :lo12:g_big_icon_align_icon]\n"
        "cbz  w16, 1f\n"
        "adrp x16, g_big_icon_title_enabled\n"
        "ldrb w16, [x16, :lo12:g_big_icon_title_enabled]\n"
        "cbnz w16, 1f\n"
        "adrp x17, g_bi_info_off\n"
        "ldr  w17, [x17, :lo12:g_bi_info_off]\n"
        "cbz  w17, 1f\n"
        "ldr  x9, [x15, #0]\n"
        "tbz  w9, #0, 1f\n"
        "cmp  x9, x22\n"
        "b.eq 1f\n"
        "lsr  x16, x9, #20\n"
        "cbz  x16, 1f\n"
        "ldr  w10, [x9, x17]\n"
        "tbz  w10, #0, 1f\n"
        "add  x10, x10, x28, lsl #32\n"
        "cmp  x10, x22\n"
        "b.eq 1f\n"
        "ldur x11, [x10, #0x1f]\n"
        "ldur x16, [x10, #0x27]\n"
        "cmp  x11, #1\n"
        "b.lt 1f\n"
        "cmp  x11, #8\n"
        "b.gt 1f\n"
        "cmp  x16, #1\n"
        "b.lt 1f\n"
        "cmp  x16, #8\n"
        "b.gt 1f\n"
        "cmp  x11, #1\n"
        "b.gt 2f\n"
        "cmp  x16, #1\n"
        "b.le 1f\n"
        "2:\n"
        "adrp x16, g_bi_shrink_pp_off\n"
        "ldr  w16, [x16, :lo12:g_bi_shrink_pp_off]\n"
        "cbz  w16, 1f\n"
        "ldr  x0, [x27, x16]\n"
        "ret\n"
        "1:\n"
        "adrp x16, g_orig_big_icon_pad_text_builder\n"
        "ldr  x16, [x16, :lo12:g_orig_big_icon_pad_text_builder]\n"
        "br   x16\n"
    );
}

/* Mid-function hook at BigShortcutIconWidget.buildDesktopIcon simple-mode branch
 * (`tbnz w1, #4, #0x2c`). For 1x1 BigIcons pinned on the Dock (container == -101),
 * override w1 in register to Dart `true` (x22 + 0x20) without mutating heap state so
 * the icon returns `_buildLargeIconSized` directly instead of collapsing to 0x0. */
__attribute__((naked, used)) static void repl_big_icon_dock_1x1_branch(void)
{
    __asm__ volatile(
        "adrp x16, g_big_icon_unlock_enabled\n"
        "ldrb w16, [x16, :lo12:g_big_icon_unlock_enabled]\n"
        "cbz  w16, 1f\n"
        "adrp x17, g_bi_info_off\n"
        "ldr  w17, [x17, :lo12:g_bi_info_off]\n"
        "cbz  w17, 1f\n"
        "tbz  w0, #0, 1f\n"
        "cmp  x0, x22\n"
        "b.eq 1f\n"
        "lsr  x16, x0, #20\n"
        "cbz  x16, 1f\n"
        "ldr  w16, [x27, #0x40]\n"
        "adrp x17, g_bi_dock_ctrl_off\n"
        "ldr  w17, [x17, :lo12:g_bi_dock_ctrl_off]\n"
        "cbz  w17, 1f\n"
        "ldr  w9, [x0, x17]\n"
        "tbz  w9, #0, 1f\n"
        "cmp  w9, w16\n"
        "b.eq 1f\n"
        "add  x9, x9, x28, lsl #32\n"
        "cmp  x9, x22\n"
        "b.eq 1f\n"
        "adrp x17, g_bi_info_off\n"
        "ldr  w17, [x17, :lo12:g_bi_info_off]\n"
        "ldr  w10, [x9, x17]\n"
        "tbz  w10, #0, 1f\n"
        "cmp  w10, w16\n"
        "b.eq 1f\n"
        "add  x10, x10, x28, lsl #32\n"
        "cmp  x10, x22\n"
        "b.eq 1f\n"
        "adrp x17, g_bi_item_container_off\n"
        "ldr  w17, [x17, :lo12:g_bi_item_container_off]\n"
        "ldr  x11, [x10, x17]\n"
        "cmn  x11, #101\n"
        "b.ne 1f\n"
        "adrp x17, g_bi_item_span_x_off\n"
        "ldr  w17, [x17, :lo12:g_bi_item_span_x_off]\n"
        "ldr  x11, [x10, x17]\n"
        "cmp  x11, #1\n"
        "b.ne 1f\n"
        "adrp x17, g_bi_item_span_y_off\n"
        "ldr  w17, [x17, :lo12:g_bi_item_span_y_off]\n"
        "ldr  x11, [x10, x17]\n"
        "cmp  x11, #1\n"
        "b.ne 1f\n"
        "add  x1, x22, #0x20\n"
        "1:\n"
        "adrp x16, g_orig_big_icon_dock_1x1_branch\n"
        "ldr  x16, [x16, :lo12:g_orig_big_icon_dock_1x1_branch]\n"
        "br   x16\n"
    );
}
#endif /* __aarch64__ */

static int ld_bi_compute_aligned_extent(const struct ld_dart_context *c,
                                        int vertical, double *out_extent)
{
    if (!c || !out_extent) return 0;
    if (!__atomic_load_n(&g_big_icon_unlock_enabled, __ATOMIC_ACQUIRE) ||
        !__atomic_load_n(&g_big_icon_align_icon, __ATOMIC_ACQUIRE)) {
        return 0;
    }
    uint32_t info_off = g_bi_info_off;
    struct ld_bi_grid_meta m = g_bi_grid_meta;
    if (!info_off || !m.grid_ctrl_thr_off || !m.rx_grid_off || !m.rx_val_off ||
        !m.cell_w_off || !m.cell_h_off || !m.icons_off || !m.icon_sz_off) {
        return 0;
    }

    uintptr_t null_obj = (uintptr_t)c->x[22];
    uintptr_t sentinel = 0;
    (void)ld_read_heap((uintptr_t)c->x[27] + 0x40u, &sentinel, sizeof sentinel);

    uintptr_t ctrl = 0;
    if (!ld_read_heap((uintptr_t)c->x[29] - 8u, &ctrl, sizeof ctrl) ||
        !(ctrl & 1u) || ctrl <= 0x100000u || ctrl == null_obj ||
        (sentinel && ctrl == sentinel)) {
        return 0;
    }
    uintptr_t info = ld_heap_pointer(c, ctrl, info_off);
    if (!info || info <= 0x100000u || info == null_obj || (sentinel && info == sentinel)) {
        return 0;
    }
    int64_t sx = 0, sy = 0;
    if (!ld_read_heap(info + g_bi_item_span_x_off, &sx, sizeof sx) ||
        !ld_read_heap(info + g_bi_item_span_y_off, &sy, sizeof sy)) {
        return 0;
    }
    if (sx < 1 || sx > 8 || sy < 1 || sy > 8 || (sx == 1 && sy == 1)) return 0;

    uintptr_t thr_fields = 0;
    if (!ld_read_heap((uintptr_t)c->x[26] + 0x78u, &thr_fields, sizeof thr_fields) ||
        thr_fields <= 0x100000u) {
        return 0;
    }
    uintptr_t grid_ctrl = 0;
    if (!ld_read_heap(thr_fields + m.grid_ctrl_thr_off, &grid_ctrl, sizeof grid_ctrl) ||
        !(grid_ctrl & 1u) || grid_ctrl <= 0x100000u || grid_ctrl == null_obj ||
        (sentinel && grid_ctrl == sentinel)) {
        return 0;
    }
    uintptr_t rx_grid = ld_heap_pointer(c, grid_ctrl, m.rx_grid_off);
    if (!rx_grid || rx_grid <= 0x100000u || rx_grid == null_obj ||
        (sentinel && rx_grid == sentinel)) {
        return 0;
    }
    uintptr_t grid = ld_heap_pointer(c, rx_grid, m.rx_val_off);
    if (!grid || grid <= 0x100000u || grid == null_obj ||
        (sentinel && grid == sentinel)) {
        return 0;
    }
    double pitch = 0.0, icon = 0.0;
    if (!ld_read_heap(grid + (vertical ? m.cell_h_off : m.cell_w_off), &pitch, sizeof pitch)) {
        return 0;
    }
    uintptr_t icons = ld_heap_pointer(c, grid, m.icons_off);
    if (!icons || icons <= 0x100000u || icons == null_obj ||
        (sentinel && icons == sentinel)) {
        return 0;
    }
    if (!ld_read_heap(icons + m.icon_sz_off, &icon, sizeof icon)) return 0;
#ifdef LD_DOCK_ICON_SIZE_H
    double ws_ratio = ld_ws_icon_ratio(NULL);
    if (ws_ratio != 1.0 && isfinite(ws_ratio) && ws_ratio > 0.5 && ws_ratio < 2.0) {
        icon *= ws_ratio;
    }
#endif
    int64_t span = vertical ? sy : sx;
    if (!isfinite(pitch) || !isfinite(icon) || icon <= 0.0 || pitch < icon) return 0;
    double extent = (double)(span - 1) * pitch + icon;
    if (!isfinite(extent) || extent <= 10.0 || extent >= 2400.0) return 0;
    *out_extent = extent;
    return 1;
}

__attribute__((used)) static void ld_observe_bi_width_site(struct ld_dart_context *c)
{
    c->reserved = (uintptr_t)g_orig_bi_width_site;
    double extent = 0.0;
    if (!ld_bi_compute_aligned_extent(c, 0, &extent)) return;
    uintptr_t rec = (uintptr_t)c->x[0];
    if (!(rec & 1u) || rec <= 0x100000u || rec == (uintptr_t)c->x[22]) return;
    uintptr_t w_box = ld_heap_pointer(c, rec, 0xbu);
    if (!w_box || w_box <= 0x100000u || w_box == (uintptr_t)c->x[22] ||
        ld_dart_is_ro_addr(w_box)) {
        return;
    }
    double cur = 0.0;
    if (!ld_read_heap(w_box + 7u, &cur, sizeof cur) || !isfinite(cur) ||
        cur <= 0.0 || cur >= 2400.0) {
        return;
    }
    memcpy((void *)(w_box + 7u), &extent, sizeof extent);
}

__attribute__((used)) static void ld_observe_bi_height_site(struct ld_dart_context *c)
{
    c->reserved = (uintptr_t)g_orig_bi_height_site;
    double extent = 0.0;
    if (!ld_bi_compute_aligned_extent(c, 1, &extent)) return;
    memcpy(c->q[2], &extent, sizeof extent);
}

#if defined(__aarch64__)
LD_DART_ROUTED_OBSERVER(repl_big_icon_width_site, ld_observe_bi_width_site)
LD_DART_ROUTED_OBSERVER(repl_big_icon_height_site, ld_observe_bi_height_site)

static void ld_observe_bi_sf_entry_idx(struct ld_dart_context *c, int idx)
{
    c->reserved = (uintptr_t)g_orig_bi_sf_entry[idx];
    if (!__atomic_load_n(&g_big_icon_unlock_enabled, __ATOMIC_RELAXED) ||
        !__atomic_load_n(&g_bi_sf_flight_enabled, __ATOMIC_ACQUIRE)) {
        return;
    }
    uintptr_t null_obj = (uintptr_t)c->x[22];
    /* Only intercept when boundary is Dart null (Dock 1x1 simple-mode omits RepaintBoundary). */
    if ((uint32_t)c->x[1] != (uint32_t)null_obj) return;

    const struct ld_bi_sf_flight_site *s = &g_bi_sf_sites[idx];
    uintptr_t fp = (uintptr_t)c->x[29];
    if (fp <= 0x100000u) return;

    uintptr_t slot_val = 0;
    if (!ld_read_heap((uintptr_t)((intptr_t)fp + (intptr_t)s->info_fp_off),
                      &slot_val, sizeof slot_val)) {
        return;
    }
    uintptr_t info = slot_val;
    if (s->info_indir_off > 0u) {
        if (!(slot_val & 1u) || slot_val <= 0x100000u || slot_val == null_obj) return;
        info = ld_heap_pointer(c, slot_val, s->info_indir_off);
    }
    if (!(info & 1u) || info <= 0x100000u || info == null_obj) return;

    int64_t icon_type = 0, sx = 0, sy = 0, container = 0;
    if (!ld_read_heap(info + g_bi_item_icon_type_off, &icon_type, sizeof icon_type) || icon_type != 8) return;
    if (!ld_read_heap(info + g_bi_item_container_off, &container, sizeof container) || container != -101) return;
    if (!ld_read_heap(info + g_bi_item_span_x_off, &sx, sizeof sx) || sx != 1) return;
    if (!ld_read_heap(info + g_bi_item_span_y_off, &sy, sizeof sy) || sy != 1) return;

    /* Route past the boundary/size null checks into stock BigIconGetUtil.loadFlightImage prep. */
    c->reserved = s->continue_va;
}

static void ld_observe_bi_sf_post_idx(struct ld_dart_context *c, int idx)
{
    c->reserved = (uintptr_t)g_orig_bi_sf_post[idx];
    if (!__atomic_load_n(&g_bi_sf_flight_enabled, __ATOMIC_ACQUIRE)) return;

    const struct ld_bi_sf_flight_site *s = &g_bi_sf_sites[idx];
    uintptr_t fp = (uintptr_t)c->x[29];
    if (fp <= 0x100000u) return;

    uintptr_t boundary = 0;
    if (!ld_read_heap((uintptr_t)((intptr_t)fp + (intptr_t)s->boundary_fp_off),
                      &boundary, sizeof boundary)) {
        return;
    }
    uintptr_t null_obj = (uintptr_t)c->x[22];
    if ((uint32_t)boundary != (uint32_t)null_obj) return;

    uint32_t n = __atomic_fetch_add(&g_bi_sf_log_count, 1u, __ATOMIC_RELAXED);
    if ((uint32_t)c->x[0] == (uint32_t)null_obj) {
        /* loadFlightImage returned null with null boundary: jump to stock missing-boundary path
         * so stock never calls RenderRepaintBoundary.toImage on null. */
        c->reserved = s->miss_va;
        if (n < 12u) {
            ld_blog("bigicon unlock: SF flight[%d] miss (img=null) -> stock fallback", idx);
        }
    } else if (n < 12u) {
        ld_blog("bigicon unlock: SF flight[%d] HIT img=0x%lx", idx, (unsigned long)c->x[0]);
    }
}

__attribute__((used)) static void ld_observe_bi_sf_entry_0(struct ld_dart_context *c)
{
    ld_observe_bi_sf_entry_idx(c, 0);
}
__attribute__((used)) static void ld_observe_bi_sf_entry_1(struct ld_dart_context *c)
{
    ld_observe_bi_sf_entry_idx(c, 1);
}
__attribute__((used)) static void ld_observe_bi_sf_post_0(struct ld_dart_context *c)
{
    ld_observe_bi_sf_post_idx(c, 0);
}
__attribute__((used)) static void ld_observe_bi_sf_post_1(struct ld_dart_context *c)
{
    ld_observe_bi_sf_post_idx(c, 1);
}

LD_DART_ROUTED_OBSERVER(repl_bi_sf_entry_0, ld_observe_bi_sf_entry_0)
LD_DART_ROUTED_OBSERVER(repl_bi_sf_entry_1, ld_observe_bi_sf_entry_1)
LD_DART_ROUTED_OBSERVER(repl_bi_sf_post_0, ld_observe_bi_sf_post_0)
LD_DART_ROUTED_OBSERVER(repl_bi_sf_post_1, ld_observe_bi_sf_post_1)

static int ld_bi_legacy_read_dart_str(uintptr_t str_obj, uint32_t one_byte_cid,
                                      uint32_t *out_cid, uint32_t *out_char_len,
                                      uint8_t *out_bytes, uint32_t *out_byte_len)
{
    if (!(str_obj & 1u) || str_obj <= 0x100000u) return 0;
    uint64_t hdr = 0;
    if (!ld_read_heap(str_obj - 1u, &hdr, sizeof hdr)) return 0;
    uint32_t cid = (uint32_t)((hdr >> 12) & 0xfffffu);
    if (cid != one_byte_cid && cid != one_byte_cid + 1u) return 0;
    int32_t smi_len = 0;
    if (!ld_read_heap(str_obj + 7u, &smi_len, sizeof smi_len)) return 0;
    int32_t char_len = smi_len >> 1;
    if (char_len <= 0 || char_len > 256) return 0;
    uint32_t elem_sz = (cid == one_byte_cid) ? 1u : 2u;
    uint32_t byte_len = (uint32_t)char_len * elem_sz;
    if (byte_len == 0u || byte_len > 256u) return 0;
    if (out_bytes && !ld_read_heap(str_obj + 0xfu, out_bytes, byte_len)) return 0;
    if (out_cid) *out_cid = cid;
    if (out_char_len) *out_char_len = (uint32_t)char_len;
    if (out_byte_len) *out_byte_len = byte_len;
    return 1;
}

static int ld_bi_legacy_check_dock_1x1_info(const struct ld_dart_context *c, int32_t info_fp_off,
                                            int64_t *out_key_id)
{
    uintptr_t fp = (uintptr_t)c->x[29];
    uintptr_t null_obj = (uintptr_t)c->x[22];
    if (fp <= 0x100000u) return 0;
    uintptr_t info = 0;
    if (!ld_read_heap((uintptr_t)((intptr_t)fp + (intptr_t)info_fp_off), &info, sizeof info)) return 0;
    if (!(info & 1u) || info <= 0x100000u || info == null_obj) return 0;
    int64_t icon_type = 0, container = 0, sx = 0, sy = 0, key_id = 0;
    if (!ld_read_heap(info + g_bi_item_icon_type_off, &icon_type, sizeof icon_type) || icon_type != 8) return 0;
    if (!ld_read_heap(info + g_bi_item_container_off, &container, sizeof container) || container != -101) return 0;
    if (!ld_read_heap(info + g_bi_item_span_x_off, &sx, sizeof sx) || sx != 1) return 0;
    if (!ld_read_heap(info + g_bi_item_span_y_off, &sy, sizeof sy) || sy != 1) return 0;
    if (!ld_read_heap(info + 7u, &key_id, sizeof key_id)) return 0;
    if (out_key_id) *out_key_id = key_id;
    return 1;
}

static int ld_bi_legacy_find_in_icon_cache(const struct ld_dart_context *c, int64_t key_id,
                                           uintptr_t *out_key_obj, uintptr_t *out_val_obj)
{
    struct ld_bi_legacy_key_entry target;
    memset(&target, 0, sizeof target);
    pthread_mutex_lock(&g_bi_legacy_key_mu);
    for (size_t i = 0; i < 16u; i++) {
        if (g_bi_legacy_keys[i].valid && g_bi_legacy_keys[i].key_id == key_id) {
            target = g_bi_legacy_keys[i];
            break;
        }
    }
    pthread_mutex_unlock(&g_bi_legacy_key_mu);
    if (!target.valid || target.byte_len == 0u || target.byte_len > 256u) return 0;

    uintptr_t null_obj = (uintptr_t)c->x[22];
    uintptr_t sentinel = 0;
    (void)ld_read_heap((uintptr_t)c->x[27] + 0x40u, &sentinel, sizeof sentinel);
    uintptr_t thr_fields = 0;
    if (!ld_read_heap((uintptr_t)c->x[26] + 0x78u, &thr_fields, sizeof thr_fields) ||
        thr_fields <= 0x100000u) {
        return 0;
    }
    uintptr_t cache_map = 0;
    if (!ld_read_heap(thr_fields + g_bi_legacy_sf.cache_static_off, &cache_map, sizeof cache_map) ||
        !(cache_map & 1u) || cache_map <= 0x100000u || cache_map == null_obj ||
        (sentinel && cache_map == sentinel)) {
        return 0;
    }
    uintptr_t data_arr = ld_heap_pointer(c, cache_map, 0xfu);
    if (!data_arr || data_arr <= 0x100000u || data_arr == null_obj) return 0;

    int32_t smi_len = 0;
    if (!ld_read_heap(data_arr + 0xbu, &smi_len, sizeof smi_len)) return 0;
    int32_t arr_len = smi_len >> 1;
    if (arr_len < 2) return 0;
    if (arr_len > 4096) arr_len = 4096;

    uint8_t buf[256];
    for (int32_t i = 0; i + 1 < arr_len; i += 2) {
        uintptr_t k_obj = ld_heap_pointer(c, data_arr, 0xfu + (size_t)i * 4u);
        if (!k_obj || k_obj == null_obj || k_obj == cache_map) continue;
        uint32_t cid = 0, clen = 0, blen = 0;
        if (!ld_bi_legacy_read_dart_str(k_obj, g_bi_legacy_sf.one_byte_str_cid,
                                        &cid, &clen, NULL, &blen)) {
            continue;
        }
        if (cid != target.str_cid || clen != target.char_len || blen != target.byte_len) continue;
        if (!ld_read_heap(k_obj + 0xfu, buf, blen)) continue;
        if (memcmp(buf, target.bytes, blen) != 0) continue;

        uintptr_t v_obj = ld_heap_pointer(c, data_arr, 0xfu + (size_t)(i + 1) * 4u);
        if (!v_obj || v_obj <= 0x100000u || v_obj == null_obj) return 0;
        if (out_key_obj) *out_key_obj = k_obj;
        if (out_val_obj) *out_val_obj = v_obj;
        return 1;
    }
    return 0;
}

__attribute__((used)) static void ld_observe_bi_legacy_capture_key(struct ld_dart_context *c)
{
    c->reserved = (uintptr_t)g_orig_bi_legacy_capture;
    if (!__atomic_load_n(&g_big_icon_unlock_enabled, __ATOMIC_RELAXED) ||
        !__atomic_load_n(&g_bi_legacy_sf_enabled, __ATOMIC_ACQUIRE)) {
        return;
    }
    int64_t key_id = 0;
    if (!ld_bi_legacy_check_dock_1x1_info(c, g_bi_legacy_sf.build_info_fp_off, &key_id)) return;
    uintptr_t widget = (uintptr_t)c->x[0];
    if (!(widget & 1u) || widget <= 0x100000u || widget == (uintptr_t)c->x[22]) return;
    uintptr_t key_str = ld_heap_pointer(c, widget, g_bi_legacy_sf.widget_key_off);
    if (!key_str) return;

    struct ld_bi_legacy_key_entry ent;
    memset(&ent, 0, sizeof ent);
    if (!ld_bi_legacy_read_dart_str(key_str, g_bi_legacy_sf.one_byte_str_cid,
                                    &ent.str_cid, &ent.char_len, ent.bytes, &ent.byte_len)) {
        return;
    }
    ent.valid = 1u;
    ent.key_id = key_id;

    pthread_mutex_lock(&g_bi_legacy_key_mu);
    size_t slot = 16u;
    for (size_t i = 0; i < 16u; i++) {
        if (g_bi_legacy_keys[i].valid && g_bi_legacy_keys[i].key_id == key_id) {
            slot = i;
            break;
        }
    }
    if (slot == 16u) {
        slot = g_bi_legacy_key_next % 16u;
        g_bi_legacy_key_next++;
    }
    g_bi_legacy_keys[slot] = ent;
    pthread_mutex_unlock(&g_bi_legacy_key_mu);
}

__attribute__((used)) static void ld_observe_bi_legacy_sf_a(struct ld_dart_context *c)
{
    c->reserved = (uintptr_t)g_orig_bi_legacy_sf_a;
    if (!__atomic_load_n(&g_big_icon_unlock_enabled, __ATOMIC_RELAXED) ||
        !__atomic_load_n(&g_bi_legacy_sf_enabled, __ATOMIC_ACQUIRE)) {
        return;
    }
    int64_t key_id = 0;
    if (!ld_bi_legacy_check_dock_1x1_info(c, g_bi_legacy_sf.sf_a_info_fp_off, &key_id)) return;
    uintptr_t k_obj = 0, v_obj = 0;
    if (ld_bi_legacy_find_in_icon_cache(c, key_id, &k_obj, &v_obj)) {
        c->x[0] = (uint64_t)k_obj;
        uint32_t n = __atomic_fetch_add(&g_bi_legacy_sf_log_count, 1u, __ATOMIC_RELAXED);
        if (n < 12u) {
            ld_blog("bigicon unlock: legacy SF[A] HIT key_id=%lld img=0x%lx",
                    (long long)key_id, (unsigned long)v_obj);
        }
    }
}

__attribute__((used)) static void ld_observe_bi_legacy_sf_b(struct ld_dart_context *c)
{
    c->reserved = (uintptr_t)g_orig_bi_legacy_sf_b;
    if (!__atomic_load_n(&g_big_icon_unlock_enabled, __ATOMIC_RELAXED) ||
        !__atomic_load_n(&g_bi_legacy_sf_enabled, __ATOMIC_ACQUIRE)) {
        return;
    }
    if ((uint32_t)c->x[0] != (uint32_t)c->x[22]) return;
    int64_t key_id = 0;
    if (!ld_bi_legacy_check_dock_1x1_info(c, g_bi_legacy_sf.sf_b_info_fp_off, &key_id)) return;
    uintptr_t k_obj = 0, v_obj = 0;
    if (ld_bi_legacy_find_in_icon_cache(c, key_id, &k_obj, &v_obj)) {
        c->x[0] = (uint64_t)v_obj;
        uint32_t n = __atomic_fetch_add(&g_bi_legacy_sf_log_count, 1u, __ATOMIC_RELAXED);
        if (n < 12u) {
            ld_blog("bigicon unlock: legacy SF[B] HIT key_id=%lld img=0x%lx",
                    (long long)key_id, (unsigned long)v_obj);
        }
    }
}

LD_DART_ROUTED_OBSERVER(repl_bi_legacy_capture_key, ld_observe_bi_legacy_capture_key)
LD_DART_ROUTED_OBSERVER(repl_bi_legacy_sf_a, ld_observe_bi_legacy_sf_a)
LD_DART_ROUTED_OBSERVER(repl_bi_legacy_sf_b, ld_observe_bi_legacy_sf_b)
#endif

static int ld_big_icon_read_conf_file(const char *path, struct ld_big_icon_conf *out)
{
    int fd = open(path, O_RDONLY);
    if (fd < 0) return -1;
    char buf[4096];
    size_t total = 0;
    while (total < sizeof(buf)) {
        ssize_t n = read(fd, buf + total, sizeof(buf) - total);
        if (n < 0) { close(fd); return -1; }
        if (n == 0) break;
        total += (size_t)n;
    }
    close(fd);
    return ld_big_icon_parse_conf_ex(buf, total, out);
}

static int ld_big_icon_refresh_enabled(void)
{
    struct ld_big_icon_conf c = { 0, 0, 0 };
    int v = ld_big_icon_read_conf_file(LD_BIG_ICON_CONF_PRIMARY, &c);
    if (v < 0) v = ld_big_icon_read_conf_file(LD_BIG_ICON_CONF_EARLY, &c);
    if (v < 0) memset(&c, 0, sizeof c);
    __atomic_store_n(&g_big_icon_align_icon, (uint8_t)(c.align_icon ? 1 : 0), __ATOMIC_RELEASE);
    __atomic_store_n(&g_big_icon_title_enabled, (uint8_t)(c.title_enabled ? 1 : 0), __ATOMIC_RELEASE);
    __atomic_store_n(&g_big_icon_unlock_enabled, (uint8_t)(c.enabled ? 1 : 0), __ATOMIC_RELEASE);
    return c.enabled;
}

static int ld_bi_open_clean_apk_fd(const ld_lib_info *lib, size_t *out_file_sz)
{
    if (!lib || !lib->elf_base || !lib->apk_path[0] || !out_file_sz) return -1;
    *out_file_sz = 0;

    int fd = open(lib->apk_path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;

    struct stat st;
    if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0) {
        close(fd);
        return -1;
    }
    size_t fsz = (size_t)st.st_size;
    if (lib->entry_off > fsz || fsz - lib->entry_off < 64u) {
        close(fd);
        return -1;
    }

    uint8_t disk_ehdr[64];
    size_t got = 0;
    while (got < sizeof disk_ehdr) {
        ssize_t n = pread(fd, disk_ehdr + got, sizeof disk_ehdr - got,
                          (off_t)(lib->entry_off + got));
        if (n <= 0) {
            close(fd);
            return -1;
        }
        got += (size_t)n;
    }
    if (memcmp(disk_ehdr, (const void *)lib->elf_base, sizeof disk_ehdr) != 0) {
        close(fd);
        return -1;
    }

    *out_file_sz = fsz;
    return fd;
}

static bool ld_bi_lib_find_exec_and_ro(const ld_lib_info *lib,
                                       uintptr_t *out_text_va, size_t *out_text_sz,
                                       size_t *out_text_off,
                                       uintptr_t *out_ro_va, size_t *out_ro_sz,
                                       size_t *out_ro_off)
{
    if (!lib || !lib->elf_base || !lib->phdr || !lib->phnum || lib->phentsize < sizeof(Elf64_Phdr)) {
        return false;
    }
    bool have_text = false, have_ro = false;
    const uint8_t *ph = (const uint8_t *)lib->phdr;
    for (uint16_t i = 0; i < lib->phnum; i++) {
        Elf64_Phdr seg;
        memcpy(&seg, ph + (size_t)i * lib->phentsize, sizeof seg);
        if (seg.p_type != PT_LOAD || seg.p_filesz == 0) continue;
        if ((uint64_t)seg.p_offset > SIZE_MAX - lib->entry_off) return false;
        size_t disk_off = lib->entry_off + (size_t)seg.p_offset;
        uintptr_t va = lib->elf_base + (uintptr_t)seg.p_vaddr;
        if ((seg.p_flags & PF_X) && !have_text) {
            if (out_text_va) *out_text_va = va;
            if (out_text_sz) *out_text_sz = (size_t)seg.p_filesz;
            if (out_text_off) *out_text_off = disk_off;
            have_text = true;
        } else if ((seg.p_flags & PF_R) && !(seg.p_flags & PF_W) && !(seg.p_flags & PF_X) && !have_ro) {
            if (out_ro_va) *out_ro_va = va;
            if (out_ro_sz) *out_ro_sz = (size_t)seg.p_filesz;
            if (out_ro_off) *out_ro_off = disk_off;
            have_ro = true;
        }
    }
    return have_text && (!out_ro_va || have_ro);
}

static void ld_big_icon_unlock_install(const struct native_api *api, const char *apk_substr)
{
    if (!api || !api->hook || !apk_substr) return;
    if (!ld_big_icon_refresh_enabled()) return;

    if (!g_big_icon_rust_attempted) {
        ld_lib_info rust;
        if (ld_resolve_lib(apk_substr, "lib/arm64-v8a/libapp_launcher.so", &rust)) {
            g_big_icon_rust_attempted = 1;
            uintptr_t text_va = 0, ro_va = 0;
            size_t text_sz = 0, text_off = 0, ro_sz = 0, ro_off = 0;
            if (ld_bi_lib_find_exec_and_ro(&rust, &text_va, &text_sz, &text_off,
                                           &ro_va, &ro_sz, &ro_off)) {
                struct ld_bi_clean_seg clean_text = {0};
                struct ld_bi_clean_seg clean_ro = {0};
                struct ld_bi_sym_table rust_syms = {0};
                size_t file_sz = 0;
                int fd = ld_bi_open_clean_apk_fd(&rust, &file_sz);
                bool use_clean = false;
                if (fd >= 0) {
                    (void)ld_bi_load_debugdata_fd(fd, file_sz, rust.entry_off, &rust_syms);
                    if (ld_bi_map_clean_fd(fd, file_sz, text_off, text_sz, rust.page, &clean_text) &&
                        ld_bi_map_clean_fd(fd, file_sz, ro_off, ro_sz, rust.page, &clean_ro)) {
                        use_clean = true;
                    } else {
                        ld_bi_unmap_clean_seg(&clean_text);
                        ld_bi_unmap_clean_seg(&clean_ro);
                    }
                    close(fd);
                }
                const uint8_t *scan_text = use_clean ? clean_text.bytes : (const uint8_t *)text_va;
                const uint8_t *scan_ro = use_clean ? clean_ro.bytes : (const uint8_t *)ro_va;
                const char *src = use_clean ? "apk" : "live";
                if (!use_clean) {
                    ld_blog("bigicon unlock: Rust clean apk map unavailable, falling back to live memory");
                }
                bool by_sym = false;
                uintptr_t target = ld_big_icon_find_rust_support_by_sym(
                    &rust_syms, scan_text, text_sz, text_va, rust.elf_base);
                if (target) {
                    by_sym = true;
                } else {
                    target = ld_big_icon_find_rust_support_fn(
                        scan_text, text_sz, text_va,
                        scan_ro, ro_sz, ro_va);
                }
                ld_bi_sym_table_free(&rust_syms);
                ld_bi_unmap_clean_seg(&clean_text);
                ld_bi_unmap_clean_seg(&clean_ro);
                if (target && executable_range(target, 16)) {
                    int rc = install_resident_hook(api, target, (void *)repl_big_icon_rust_support,
                                                (void **)&g_orig_big_icon_rust_support);

                    ld_blog("bigicon unlock: Rust is_support_big_icon_inner off=0x%lx rc=%d sym=%d src=%s",
                            (unsigned long)(target - rust.elf_base), rc, by_sym ? 1 : 0, src);
                } else {
                    ld_blog("bigicon unlock: Rust is_support_big_icon_inner not resolved src=%s", src);
                }
            }
        }
    }

#if defined(__aarch64__)
    if (!g_big_icon_dart_attempted) {
        ld_lib_info dart;
        if (ld_resolve_lib(apk_substr, "lib/arm64-v8a/libapp.so", &dart)) {
            g_big_icon_dart_attempted = 1;
            uintptr_t text_va = 0;
            size_t text_sz = 0, text_off = 0;
            if (ld_bi_lib_find_exec_and_ro(&dart, &text_va, &text_sz, &text_off,
                                           NULL, NULL, NULL)) {
                struct ld_bi_clean_seg clean_text = {0};
                struct ld_bi_sym_table dart_syms = {0};
                struct ld_bi_inst_table dart_inst = {0};
                size_t file_sz = 0;
                int fd = ld_bi_open_clean_apk_fd(&dart, &file_sz);
                bool use_clean = false;
                if (fd >= 0) {
                    if (ld_bi_load_debugdata_fd(fd, file_sz, dart.entry_off, &dart_syms)) {
                        (void)ld_bi_load_inst_table_fd(
                            fd, file_sz, dart.entry_off, &dart_syms,
                            "GridController.currentConfig", &dart_inst);
                    }
                    use_clean = ld_bi_map_clean_fd(fd, file_sz, text_off, text_sz, dart.page, &clean_text);
                    close(fd);
                }
                const uint8_t *scan_text = use_clean ? clean_text.bytes : (const uint8_t *)text_va;
                const char *src = use_clean ? "apk" : "live";
                if (!use_clean) {
                    ld_blog("bigicon unlock: Dart clean apk map unavailable, falling back to live memory");
                }

                bool sym_support = false, sym_title = false, sym_closures = false,
                     sym_width = false, sym_height = false, sym_dock = false, sym_sf = false;

                uintptr_t target = ld_big_icon_find_dart_fn_by_sym(
                    &dart_syms, "BigIconUtils.isSupportBigIcon",
                    scan_text, text_sz, text_va, dart.elf_base);
                if (target) {
                    sym_support = true;
                } else {
                    target = ld_big_icon_find_dart_support_fn(scan_text, text_sz, text_va);
                }

                uintptr_t show_title_target = ld_big_icon_find_dart_fn_by_sym(
                    &dart_syms, "ShortcutIconWidget._isLargeScreenDockItem",
                    scan_text, text_sz, text_va, dart.elf_base);
                if (show_title_target) {
                    sym_title = true;
                } else {
                    show_title_target = ld_big_icon_find_show_title_fn(scan_text, text_sz, text_va);
                }

                uint32_t pad_sel = 0, info_off = 0, notitle_sel = 0, shrink_pp_off = 0;
                uintptr_t pad_target = 0, notitle_target = 0, text_builder_target = 0;
                struct ld_bi_shortcut_closures closures;
                if (ld_bi_find_shortcut_closures_by_inst_table(
                        &dart_syms, &dart_inst, scan_text, text_sz, text_va, dart.elf_base, &closures)) {
                    sym_closures = true;
                    pad_target = closures.pad_icon_va;
                    notitle_target = closures.notitle_va;
                    text_builder_target = closures.pad_text_va;
                    pad_sel = closures.pad_sel;
                    notitle_sel = closures.notitle_sel;
                    info_off = closures.info_off;
                    shrink_pp_off = closures.shrink_pp_off;
                } else {
                    pad_target = ld_big_icon_find_pad_icon_builder_fn(
                        scan_text, text_sz, text_va, &pad_sel, &info_off);
                    notitle_target = ld_big_icon_find_notitle_icon_builder_fn(
                        scan_text, text_sz, text_va, &notitle_sel);
                    text_builder_target = ld_big_icon_find_pad_text_builder_fn(
                        scan_text, text_sz, text_va, &shrink_pp_off);
                }

                struct ld_bi_grid_meta meta;
                memset(&meta, 0, sizeof meta);
                uint32_t width_field_off = 0, height_field_off = 0;
                uintptr_t width_site = ld_big_icon_find_width_site_by_sym(
                    &dart_syms, scan_text, text_sz, text_va, dart.elf_base,
                    info_off, &meta, &width_field_off);
                if (width_site) {
                    sym_width = true;
                } else {
                    width_site = ld_big_icon_find_width_site(
                        scan_text, text_sz, text_va, info_off, &meta, &width_field_off);
                }

                uintptr_t height_site = ld_big_icon_find_height_site_by_sym(
                    &dart_syms, scan_text, text_sz, text_va, dart.elf_base,
                    info_off, &height_field_off);
                if (height_site) {
                    sym_height = true;
                } else {
                    height_site = ld_big_icon_find_height_site(
                        scan_text, text_sz, text_va, info_off, &height_field_off);
                }

                uint32_t dock_ctrl_off = 0x2bu;
                uintptr_t dock_1x1_site = ld_big_icon_find_dock_1x1_branch_by_sym(
                    &dart_syms, scan_text, text_sz, text_va, dart.elf_base, &dock_ctrl_off);
                if (dock_1x1_site) {
                    sym_dock = true;
                } else {
                    dock_1x1_site = ld_big_icon_find_dock_1x1_branch_site(scan_text, text_sz, text_va);
                }
                if (dock_ctrl_off) {
                    __atomic_store_n(&g_bi_dock_ctrl_off, dock_ctrl_off, __ATOMIC_RELEASE);
                }

                struct ld_bi_item_meta item_meta;
                ld_bi_extract_item_meta_by_sym(
                    &dart_syms, scan_text, text_sz, text_va, dart.elf_base, info_off, &item_meta);
                __atomic_store_n(&g_bi_item_icon_type_off, item_meta.icon_type_off, __ATOMIC_RELEASE);
                __atomic_store_n(&g_bi_item_span_x_off, item_meta.span_x_off, __ATOMIC_RELEASE);
                __atomic_store_n(&g_bi_item_span_y_off, item_meta.span_y_off, __ATOMIC_RELEASE);
                __atomic_store_n(&g_bi_item_container_off, item_meta.container_off, __ATOMIC_RELEASE);

                struct ld_bi_sf_flight_site sf_sites[2];
                int sf_count = ld_big_icon_find_sf_flight_sites_by_sym(
                    &dart_syms, scan_text, text_sz, text_va, dart.elf_base, sf_sites);
                if (sf_count == 2) {
                    sym_sf = true;
                } else {
                    sf_count = ld_big_icon_find_sf_flight_sites(
                        scan_text, text_sz, text_va, sf_sites);
                }

                struct ld_bi_legacy_sf_sites legacy_sf;
                memset(&legacy_sf, 0, sizeof legacy_sf);
                bool has_legacy_sf = false;
                if (sf_count != 2) {
                    has_legacy_sf = ld_big_icon_find_legacy_sf_sites_by_sym(
                        &dart_syms, scan_text, text_sz, text_va, dart.elf_base, &legacy_sf);
                }

                ld_blog("bigicon unlock: Dart symtab=%s inst=%u resolved(sup=%d title=%d closures=%d w=%d h=%d dock=%d sf=%d)",
                        dart_syms.elf ? "ok" : "none", dart_inst.count,
                        sym_support ? 1 : 0, sym_title ? 1 : 0, sym_closures ? 1 : 0,
                        sym_width ? 1 : 0, sym_height ? 1 : 0, sym_dock ? 1 : 0, sym_sf ? 1 : 0);
                ld_bi_inst_table_free(&dart_inst);
                ld_bi_sym_table_free(&dart_syms);
                ld_bi_unmap_clean_seg(&clean_text);
                /* Resolve all candidates before mutating Dart text. Keep the
                 * paired width/height eligibility check independent of quota. */
                enum { BI_SUPPORT, BI_PAD, BI_NOTITLE, BI_TITLE, BI_TEXT, BI_WIDTH, BI_HEIGHT, BI_DOCK_1X1 };
                const uintptr_t sites[] = {
                    target && executable_range(target, 16) ? target : 0,
                    pad_target && pad_sel && info_off && width_field_off && height_field_off &&
                        executable_range(pad_target, 16) ? pad_target : 0,
                    notitle_target && pad_sel && notitle_sel == pad_sel && info_off &&
                        width_field_off && height_field_off &&
                        executable_range(notitle_target, 16) ? notitle_target : 0,
                    show_title_target && info_off && executable_range(show_title_target, 16) ? show_title_target : 0,
                    text_builder_target && shrink_pp_off && info_off &&
                        executable_range(text_builder_target, 16) ? text_builder_target : 0,
                    width_site && height_site && info_off &&
                        executable_range(width_site, 16) && executable_range(height_site, 16) ? width_site : 0,
                    width_site && height_site && info_off &&
                        executable_range(width_site, 16) && executable_range(height_site, 16) ? height_site : 0,
                    dock_1x1_site && info_off && executable_range(dock_1x1_site, 16) ? dock_1x1_site : 0,
                };

                if (sites[BI_SUPPORT]) {
                    int rc = install_resident_hook(api, target, (void *)repl_big_icon_dart_support,
                                                (void **)&g_orig_big_icon_dart_support);

                    ld_blog("bigicon unlock: Dart BigIconUtils.isSupportBigIcon off=0x%lx rc=%d src=%s",
                            (unsigned long)(target - dart.elf_base), rc, src);
                } else {
                    ld_blog("bigicon unlock: Dart BigIconUtils.isSupportBigIcon not resolved src=%s", src);
                }

                if (info_off) {
                    __atomic_store_n(&g_bi_info_off, info_off, __ATOMIC_RELEASE);
                }

                if (sites[BI_PAD]) {
                    __atomic_store_n(&g_bi_icon_build_sel, pad_sel, __ATOMIC_RELEASE);
                    __atomic_store_n(&g_bi_width_field_off, width_field_off, __ATOMIC_RELEASE);
                    __atomic_store_n(&g_bi_height_field_off, height_field_off, __ATOMIC_RELEASE);
                    int rc = install_resident_hook(api, pad_target, (void *)repl_big_icon_pad_builder,
                                                (void **)&g_orig_big_icon_pad_builder);

                    ld_blog("bigicon unlock: Dart Pad icon builder off=0x%lx sel=0x%x info_off=0x%x wf=0x%x hf=0x%x rc=%d",
                            (unsigned long)(pad_target - dart.elf_base), pad_sel, info_off,
                            width_field_off, height_field_off, rc);
                } else {
                    ld_blog("bigicon unlock: Dart Pad icon builder not resolved (wf=0x%x hf=0x%x)",
                            width_field_off, height_field_off);
                }

                if (sites[BI_NOTITLE]) {
                    int rc = install_resident_hook(api, notitle_target, (void *)repl_big_icon_notitle_builder,
                                                (void **)&g_orig_big_icon_notitle_builder);

                    ld_blog("bigicon unlock: Dart No-title icon builder off=0x%lx sel=0x%x rc=%d",
                            (unsigned long)(notitle_target - dart.elf_base), notitle_sel, rc);
                } else {
                    ld_blog("bigicon unlock: Dart No-title icon builder not resolved (sel=0x%x pad_sel=0x%x)",
                            notitle_sel, pad_sel);
                }

                if (sites[BI_TITLE]) {
                    int rc = install_resident_hook(api, show_title_target, (void *)repl_big_icon_show_title,
                                                (void **)&g_orig_big_icon_show_title);

                    ld_blog("bigicon unlock: Dart showTitle off=0x%lx rc=%d",
                            (unsigned long)(show_title_target - dart.elf_base), rc);
                } else {
                    ld_blog("bigicon unlock: Dart showTitle not resolved");
                }

                if (sites[BI_TEXT]) {
                    __atomic_store_n(&g_bi_shrink_pp_off, shrink_pp_off, __ATOMIC_RELEASE);
                    int rc = install_resident_hook(api, text_builder_target, (void *)repl_big_icon_pad_text_builder,
                                                (void **)&g_orig_big_icon_pad_text_builder);

                    ld_blog("bigicon unlock: Dart Pad text builder off=0x%lx shrink_pp=0x%x rc=%d",
                            (unsigned long)(text_builder_target - dart.elf_base), shrink_pp_off, rc);
                } else {
                    ld_blog("bigicon unlock: Dart Pad text builder not resolved");
                }

                if (sites[BI_WIDTH] && sites[BI_HEIGHT]) {
                    g_bi_grid_meta = meta;
                    int rc_w = install_resident_hook(api, width_site, (void *)repl_big_icon_width_site,
                                                (void **)&g_orig_bi_width_site);

                    int rc_h = install_resident_hook(api, height_site, (void *)repl_big_icon_height_site,
                                                (void **)&g_orig_bi_height_site);

                    ld_blog("bigicon unlock: align sites w_off=0x%lx(rc=%d) h_off=0x%lx(rc=%d) "
                            "thr=0x%x rx=0x%x val=0x%x cw=0x%x ch=0x%x icons=0x%x isz=0x%x align=%d title=%d src=%s",
                            (unsigned long)(width_site - dart.elf_base), rc_w,
                            (unsigned long)(height_site - dart.elf_base), rc_h,
                            meta.grid_ctrl_thr_off, meta.rx_grid_off, meta.rx_val_off,
                            meta.cell_w_off, meta.cell_h_off, meta.icons_off, meta.icon_sz_off,
                            (int)g_big_icon_align_icon, (int)g_big_icon_title_enabled, src);
                } else {
                    ld_blog("bigicon unlock: align sites not resolved (w=0x%lx h=0x%lx) src=%s",
                            (unsigned long)width_site, (unsigned long)height_site, src);
                }

                int rc_dock_1x1 = -1;
                if (sites[BI_DOCK_1X1]) {
                    rc_dock_1x1 = install_resident_hook(api, dock_1x1_site,
                                                        (void *)repl_big_icon_dock_1x1_branch,
                                                        (void **)&g_orig_big_icon_dock_1x1_branch);
                    ld_blog("bigicon unlock: Dart Dock 1x1 branch off=0x%lx rc=%d src=%s",
                            (unsigned long)(dock_1x1_site - dart.elf_base), rc_dock_1x1, src);
                } else {
                    ld_blog("bigicon unlock: Dart Dock 1x1 branch not resolved src=%s", src);
                }

                if (rc_dock_1x1 == 0 && sf_count == 2 &&
                    executable_range(sf_sites[0].entry_va, 16) &&
                    executable_range(sf_sites[0].post_bl_va, 16) &&
                    executable_range(sf_sites[1].entry_va, 16) &&
                    executable_range(sf_sites[1].post_bl_va, 16)) {
                    g_bi_sf_sites[0] = sf_sites[0];
                    g_bi_sf_sites[1] = sf_sites[1];
                    /* Install post-BL safety checks first, then entry routers. */
                    int rc_p0 = install_resident_hook(api, sf_sites[0].post_bl_va,
                                                      (void *)repl_bi_sf_post_0,
                                                      (void **)&g_orig_bi_sf_post[0]);
                    int rc_p1 = install_resident_hook(api, sf_sites[1].post_bl_va,
                                                      (void *)repl_bi_sf_post_1,
                                                      (void **)&g_orig_bi_sf_post[1]);
                    int rc_e0 = (rc_p0 == 0 && rc_p1 == 0)
                        ? install_resident_hook(api, sf_sites[0].entry_va,
                                                (void *)repl_bi_sf_entry_0,
                                                (void **)&g_orig_bi_sf_entry[0])
                        : -1;
                    int rc_e1 = (rc_p0 == 0 && rc_p1 == 0 && rc_e0 == 0)
                        ? install_resident_hook(api, sf_sites[1].entry_va,
                                                (void *)repl_bi_sf_entry_1,
                                                (void **)&g_orig_bi_sf_entry[1])
                        : -1;
                    if (rc_p0 == 0 && rc_p1 == 0 && rc_e0 == 0 && rc_e1 == 0) {
                        __atomic_store_n(&g_bi_sf_flight_enabled, 1u, __ATOMIC_RELEASE);
                    }
                    ld_blog("bigicon unlock: SF flight hooks [0]=(e=0x%lx p=0x%lx bfp=%d ifp=%d ind=0x%x rc=%d/%d) "
                            "[1]=(e=0x%lx p=0x%lx bfp=%d ifp=%d ind=0x%x rc=%d/%d) active=%d src=%s",
                            (unsigned long)(sf_sites[0].entry_va - dart.elf_base),
                            (unsigned long)(sf_sites[0].post_bl_va - dart.elf_base),
                            sf_sites[0].boundary_fp_off, sf_sites[0].info_fp_off, sf_sites[0].info_indir_off,
                            rc_e0, rc_p0,
                            (unsigned long)(sf_sites[1].entry_va - dart.elf_base),
                            (unsigned long)(sf_sites[1].post_bl_va - dart.elf_base),
                            sf_sites[1].boundary_fp_off, sf_sites[1].info_fp_off, sf_sites[1].info_indir_off,
                            rc_e1, rc_p1,
                            (int)__atomic_load_n(&g_bi_sf_flight_enabled, __ATOMIC_RELAXED), src);
                } else if (rc_dock_1x1 == 0 && has_legacy_sf &&
                           executable_range(legacy_sf.capture_key_site, 16) &&
                           executable_range(legacy_sf.sf_a_lookup_site, 16) &&
                           executable_range(legacy_sf.sf_b_lookup_site, 16)) {
                    g_bi_legacy_sf = legacy_sf;
                    int rc_c = install_resident_hook(api, legacy_sf.capture_key_site,
                                                     (void *)repl_bi_legacy_capture_key,
                                                     (void **)&g_orig_bi_legacy_capture);
                    int rc_a = (rc_c == 0)
                        ? install_resident_hook(api, legacy_sf.sf_a_lookup_site,
                                                (void *)repl_bi_legacy_sf_a,
                                                (void **)&g_orig_bi_legacy_sf_a)
                        : -1;
                    int rc_b = (rc_c == 0 && rc_a == 0)
                        ? install_resident_hook(api, legacy_sf.sf_b_lookup_site,
                                                (void *)repl_bi_legacy_sf_b,
                                                (void **)&g_orig_bi_legacy_sf_b)
                        : -1;
                    if (rc_c == 0 && rc_a == 0 && rc_b == 0) {
                        __atomic_store_n(&g_bi_legacy_sf_enabled, 1u, __ATOMIC_RELEASE);
                    }
                    ld_blog("bigicon unlock: legacy SF IconCacheV2 hooks cap=0x%lx(fp=%d rc=%d) "
                            "sfA=0x%lx(fp=%d rc=%d) sfB=0x%lx(fp=%d rc=%d) cache=0x%x wk=0x%x cid=0x%x active=%d src=%s",
                            (unsigned long)(legacy_sf.capture_key_site - dart.elf_base),
                            legacy_sf.build_info_fp_off, rc_c,
                            (unsigned long)(legacy_sf.sf_a_lookup_site - dart.elf_base),
                            legacy_sf.sf_a_info_fp_off, rc_a,
                            (unsigned long)(legacy_sf.sf_b_lookup_site - dart.elf_base),
                            legacy_sf.sf_b_info_fp_off, rc_b,
                            legacy_sf.cache_static_off, legacy_sf.widget_key_off,
                            legacy_sf.one_byte_str_cid,
                            (int)__atomic_load_n(&g_bi_legacy_sf_enabled, __ATOMIC_RELAXED), src);
                } else {
                    ld_blog("bigicon unlock: SF flight hooks skipped (dock_rc=%d sf_count=%d) src=%s",
                            rc_dock_1x1, sf_count, src);
                }
            }
        }
    }
#endif
}
#endif /* !LD_BIG_ICON_UNLOCK_HOST_TEST */
#endif /* LIQUIDDOCK_BIG_ICON_UNLOCK_H */
