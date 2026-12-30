#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <sys/wait.h>
#include "hook_page_pin.h"

#define LD_BIG_ICON_UNLOCK_HOST_TEST 1
#include "big_icon_unlock.h"

static void put32(uint8_t *buf, size_t off, uint32_t v)
{
    memcpy(buf + off, &v, sizeof v);
}

static uint32_t enc_adrp(uint32_t rd, uintptr_t pc, uintptr_t target)
{
    int64_t diff = (int64_t)((target & ~(uintptr_t)0xfffu) - (pc & ~(uintptr_t)0xfffu));
    int64_t pages = diff >> 12;
    uint32_t u = (uint32_t)(pages & 0x1fffff);
    uint32_t immlo = u & 0x3u;
    uint32_t immhi = (u >> 2) & 0x7ffffu;
    return 0x90000000u | (immlo << 29) | (immhi << 5) | (rd & 0x1fu);
}

static uint32_t enc_add_imm(uint32_t rd, uint32_t rn, uint32_t imm12)
{
    return 0x91000000u | ((imm12 & 0xfffu) << 10) | ((rn & 0x1fu) << 5) | (rd & 0x1fu);
}

static void test_conf_parser(void)
{
    struct ld_big_icon_conf c;
    assert(ld_big_icon_parse_conf(NULL, 0) == 0);
    assert(ld_big_icon_parse_conf("", 0) == 0);
    assert(ld_big_icon_parse_conf("enabled=0\n", 10) == 0);
    assert(ld_big_icon_parse_conf("enabled=1", 9) == 1);
    assert(ld_big_icon_parse_conf("enabled=1\n", 10) == 1);
    assert(ld_big_icon_parse_conf("# comment\nenabled=1\r\n\n", 22) == 1);
    assert(ld_big_icon_parse_conf("enabled=2\n", 10) == 0);
    assert(ld_big_icon_parse_conf("enabled=1\nenabled=0\n", 20) == 0);
    assert(ld_big_icon_parse_conf("enabled=1\nfoo=bar\n", 18) == 0);
    assert(ld_big_icon_parse_conf("enabled=1\0", 10) == 0);

    /* enabled=1 alone -> fill mode, title hidden */
    assert(ld_big_icon_parse_conf_ex("enabled=1\n", 10, &c) == 1);
    assert(c.enabled == 1 && c.align_icon == 0 && c.title_enabled == 0);

    /* Fill mode forces title_enabled=0 */
    const char *fill_with_title = "enabled=1\nalign_icon=0\ntitle_enabled=1\n";
    assert(ld_big_icon_parse_conf_ex(fill_with_title, strlen(fill_with_title), &c) == 1);
    assert(c.enabled == 1 && c.align_icon == 0 && c.title_enabled == 0);

    /* Aligned mode with title shown */
    const char *align_title = "enabled=1\nalign_icon=1\ntitle_enabled=1\n";
    assert(ld_big_icon_parse_conf_ex(align_title, strlen(align_title), &c) == 1);
    assert(c.enabled == 1 && c.align_icon == 1 && c.title_enabled == 1);

    /* Aligned mode with title hidden */
    const char *align_no_title = "enabled=1\nalign_icon=1\ntitle_enabled=0\n";
    assert(ld_big_icon_parse_conf_ex(align_no_title, strlen(align_no_title), &c) == 1);
    assert(c.enabled == 1 && c.align_icon == 1 && c.title_enabled == 0);

    /* Disabled forces both off */
    const char *dis = "enabled=0\nalign_icon=1\ntitle_enabled=1\n";
    assert(ld_big_icon_parse_conf_ex(dis, strlen(dis), &c) == 0);
    assert(c.enabled == 0 && c.align_icon == 0 && c.title_enabled == 0);

    /* Missing enabled or duplicate align_icon -> fail closed */
    const char *no_en = "align_icon=1\ntitle_enabled=1\n";
    assert(ld_big_icon_parse_conf_ex(no_en, strlen(no_en), &c) == 0);
    assert(c.enabled == 0 && c.align_icon == 0 && c.title_enabled == 0);
    const char *dup_al = "enabled=1\nalign_icon=1\nalign_icon=0\n";
    assert(ld_big_icon_parse_conf_ex(dup_al, strlen(dup_al), &c) == 0);
    assert(c.enabled == 0 && c.align_icon == 0 && c.title_enabled == 0);
}

static void write_rust_fn(uint8_t *text, uintptr_t text_va, size_t base, uintptr_t str_va)
{
    put32(text, base + 0x00, 0xd10303ffu); /* sub sp, sp, #0xc0 */
    put32(text, base + 0x04, 0xa9097bfdu); /* stp x29, x30, [sp, #0x90] */
    put32(text, base + 0x60, 0x528d2e4au); /* "ri" */
    put32(text, base + 0x64, 0x72acaecau); /* "ve" */
    put32(text, base + 0x80, 0x528d6e6au); /* "sk" */
    put32(text, base + 0x9c, 0x71003a7fu); /* cmp w19, #0xe */
    put32(text, base + 0xc0, enc_adrp(0, text_va + base + 0xc0, str_va));
    put32(text, base + 0xc4, enc_add_imm(0, 0, (uint32_t)(str_va & 0xfffu)));
}

static void test_rust_resolver(void)
{
    static const char kStr[] = "is_support_big_icon_inner: result=";
    uint8_t rodata[0x1000];
    uint8_t text[0x1000];
    memset(rodata, 0, sizeof rodata);
    memset(text, 0, sizeof text);

    const uintptr_t ro_va = 0x100000;
    const uintptr_t text_va = 0x500000;
    const size_t str_off = 0x39b;
    rodata[str_off] = (uint8_t)(sizeof(kStr) - 1u);
    memcpy(rodata + str_off + 1u, kStr, sizeof(kStr) - 1u);

    /* Exact match with length-prefixed literal */
    write_rust_fn(text, text_va, 0x100, ro_va + str_off);
    assert(ld_big_icon_find_rust_support_fn(text, sizeof text, text_va,
                                            rodata, sizeof rodata, ro_va) == text_va + 0x100);

    /* Exact match with direct string address */
    memset(text, 0, sizeof text);
    write_rust_fn(text, text_va, 0x140, ro_va + str_off + 1u);
    assert(ld_big_icon_find_rust_support_fn(text, sizeof text, text_va,
                                            rodata, sizeof rodata, ro_va) == text_va + 0x140);

    /* Wrong string -> fail closed */
    rodata[str_off + 1u] = 'X';
    assert(ld_big_icon_find_rust_support_fn(text, sizeof text, text_va,
                                            rodata, sizeof rodata, ro_va) == 0);
    rodata[str_off + 1u] = 'i';

    /* Duplicate match -> fail closed */
    write_rust_fn(text, text_va, 0x400, ro_va + str_off);
    assert(ld_big_icon_find_rust_support_fn(text, sizeof text, text_va,
                                            rodata, sizeof rodata, ro_va) == 0);
}

static void write_dart_fn(uint8_t *text, size_t base)
{
    static const uint32_t kTail[7] = {
        0xf85f83a1u, 0x36200081u, 0xf85e83a1u, 0x36200041u,
        0x910082c0u, 0xf81f83a0u, 0xb801b040u,
    };
    put32(text, base + 0x00, 0xa9bf79fdu);
    put32(text, base + 0x04, 0xaa0f03fdu);
    memcpy(text + base + 0x100, kTail, sizeof kTail);
}

static void test_dart_resolver(void)
{
    uint8_t text[0x1000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x900000;

    write_dart_fn(text, 0x200);
    assert(ld_big_icon_find_dart_support_fn(text, sizeof text, text_va) == text_va + 0x200);

    /* Duplicate match -> fail closed */
    write_dart_fn(text, 0x600);
    assert(ld_big_icon_find_dart_support_fn(text, sizeof text, text_va) == 0);
}

static uint32_t enc_bl(uintptr_t pc, uintptr_t target)
{
    int64_t diff = (int64_t)target - (int64_t)pc;
    uint32_t imm26 = (uint32_t)((diff >> 2) & 0x03ffffffu);
    return 0x94000000u | imm26;
}

static void write_launcher_icon_height_stub(uint8_t *text, size_t base, uint32_t info_off)
{
    put32(text, base + 0x00, 0xa9bf79fdu);
    put32(text, base + 0x04, 0xaa0f03fdu);
    put32(text, base + 0x10, 0xd2800011u | ((info_off & 0xffffu) << 5)); /* movz x17, #info_off */
    put32(text, base + 0x14, 0xb8716820u);                                /* ldr w0, [x1, x17] */
}

static void write_pad_icon_builder_fn(uint8_t *text, size_t base, size_t callee_base, uint32_t sel)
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
    memcpy(text + base, kHead, sizeof kHead);
    put32(text, base + 8u * 4u, enc_bl(base + 8u * 4u, callee_base));
    memcpy(text + base + 9u * 4u, kMid, sizeof kMid);
    put32(text, base + 18u * 4u, 0x9100001eu | ((sel & 0xfffu) << 10));
    put32(text, base + 19u * 4u, 0xf87e7abeu);
    put32(text, base + 20u * 4u, 0xd63f03c0u);
}

static void test_pad_icon_builder_resolver(void)
{
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    uint32_t sel = 0, info_off = 0;

    write_launcher_icon_height_stub(text, 0x100, 0x15b);
    write_pad_icon_builder_fn(text, 0x400, 0x100, 0xdbf);

    assert(ld_big_icon_find_pad_icon_builder_fn(text, sizeof text, text_va,
                                                &sel, &info_off) == text_va + 0x400);
    assert(sel == 0xdbf);
    assert(info_off == 0x15b);

    /* Corrupt callee ldr -> fail closed */
    put32(text, 0x114, 0xd503201fu);
    assert(ld_big_icon_find_pad_icon_builder_fn(text, sizeof text, text_va,
                                                &sel, &info_off) == 0);
    put32(text, 0x114, 0xb8716820u);

    /* Duplicate match -> fail closed */
    write_pad_icon_builder_fn(text, 0x800, 0x100, 0xdbf);
    assert(ld_big_icon_find_pad_icon_builder_fn(text, sizeof text, text_va,
                                                &sel, &info_off) == 0);
}

static void write_notitle_icon_builder_fn(uint8_t *text, size_t base, size_t c1, size_t c2, uint32_t sel)
{
    static const uint32_t kHead[8] = {
        0xa9bf79fdu, 0xaa0f03fdu, 0xd10081efu, 0xf9400fa0u,
        0xb8417002u, 0x8b1c8042u, 0xf9400ba1u, 0xf81f83a2u,
    };
    static const uint32_t kTail[8] = {
        0xf85f83a0u, 0xb840f001u, 0x8b1c8021u, 0xb8413002u,
        0x8b1c8042u, 0xf85ff020u, 0xd34c7c00u, 0xf9400ba3u,
    };
    memcpy(text + base, kHead, sizeof kHead);
    put32(text, base + 8u * 4u, enc_bl(base + 8u * 4u, c1));
    put32(text, base + 9u * 4u, 0xf9400ba1u);
    put32(text, base + 10u * 4u, 0xfc1e83a0u);
    put32(text, base + 11u * 4u, enc_bl(base + 11u * 4u, c2));
    put32(text, base + 12u * 4u, 0xfc1e03a0u);
    memcpy(text + base + 22u * 4u, kTail, sizeof kTail);
    put32(text, base + 30u * 4u, 0x9100001eu | ((sel & 0xfffu) << 10));
    put32(text, base + 31u * 4u, 0xf87e7abeu);
    put32(text, base + 32u * 4u, 0xd63f03c0u);
}

static void test_notitle_icon_builder_resolver(void)
{
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    uint32_t sel = 0;

    write_notitle_icon_builder_fn(text, 0x400, 0x100, 0x180, 0xdbf);
    assert(ld_big_icon_find_notitle_icon_builder_fn(text, sizeof text, text_va,
                                                    &sel) == text_va + 0x400);
    assert(sel == 0xdbf);

    /* Duplicate match -> fail closed */
    write_notitle_icon_builder_fn(text, 0x900, 0x100, 0x180, 0xdbf);
    assert(ld_big_icon_find_notitle_icon_builder_fn(text, sizeof text, text_va,
                                                    &sel) == 0);
}

static void write_show_title_fn(uint8_t *text, size_t base)
{
    static const uint32_t kHead[7] = {
        0xa9bf79fdu, 0xaa0f03fdu, 0xd10041efu, 0xaa0203e0u,
        0xf81f83a2u, 0xaa0103e2u, 0xaa0303e1u,
    };
    memcpy(text + base, kHead, sizeof kHead);
    put32(text, base + 7u * 4u, enc_bl(base + 7u * 4u, base + 0x200u));
    put32(text, base + 8u * 4u, 0x36200080u);
    put32(text, base + 9u * 4u, 0xf85f83a1u);
    put32(text, base + 10u * 4u, enc_bl(base + 10u * 4u, base + 0x240u));
    put32(text, base + 11u * 4u, 0x37200380u);
    put32(text, base + 33u * 4u, 0x910082c1u);
    put32(text, base + 39u * 4u, 0x9100c2c0u);
    put32(text, base + 40u * 4u, 0xaa1d03efu);
    put32(text, base + 41u * 4u, 0xa8c179fdu);
    put32(text, base + 42u * 4u, 0xd65f03c0u);
}

static void test_show_title_resolver(void)
{
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    write_show_title_fn(text, 0x300);
    assert(ld_big_icon_find_show_title_fn(text, sizeof text, text_va) == text_va + 0x300);
    write_show_title_fn(text, 0x800);
    assert(ld_big_icon_find_show_title_fn(text, sizeof text, text_va) == 0);
}

static void write_pad_text_builder_fn(uint8_t *text, size_t base, size_t callee_base, uint32_t shrink_pp)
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
    memcpy(text + base, kHead, sizeof kHead);
    put32(text, base + 10u * 4u, enc_bl(base + 10u * 4u, callee_base));
    memcpy(text + base + 11u * 4u, kMid, sizeof kMid);
    put32(text, base + 17u * 4u, enc_bl(base + 17u * 4u, callee_base));
    put32(text, base + 18u * 4u, 0xaa1d03efu);
    put32(text, base + 19u * 4u, 0xa8c179fdu);
    put32(text, base + 20u * 4u, 0xd65f03c0u);

    put32(text, callee_base + 0x7cu, 0x37200380u);
    put32(text, callee_base + 0x80u, 0xf9400360u | (((shrink_pp / 8u) & 0xfffu) << 10));
    put32(text, callee_base + 0x84u, 0xaa1d03efu);
}

static void test_pad_text_builder_resolver(void)
{
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    uint32_t shrink = 0;
    write_pad_text_builder_fn(text, 0x400, 0x100, 0x63f0);
    assert(ld_big_icon_find_pad_text_builder_fn(text, sizeof text, text_va, &shrink) == text_va + 0x400);
    assert(shrink == 0x63f0);
    write_pad_text_builder_fn(text, 0x800, 0x100, 0x63f0);
    assert(ld_big_icon_find_pad_text_builder_fn(text, sizeof text, text_va, &shrink) == 0);
}

static void write_width_and_meta_ex(uint8_t *text, size_t w_base, size_t get_item_sz,
                                    size_t get_grid, size_t rx_val,
                                    uint32_t info_off, uint32_t width_field_off)
{
    put32(text, w_base + 0x00u, 0xa9bf79fdu);
    put32(text, w_base + 0x04u, 0xaa0f03fdu);
    put32(text, w_base + 0x08u, 0xd10081efu);
    put32(text, w_base + 0x0cu, 0xaa0103e4u);
    put32(text, w_base + 0x10u, 0xf81f83a1u);
    put32(text, w_base + 0x14u, 0xd2800011u | ((info_off & 0xffffu) << 5));
    put32(text, w_base + 0x18u, 0xb8716880u);
    put32(text, w_base + 0x1cu, 0x8b1c8000u);
    put32(text, w_base + 0x20u, 0xf841f002u);
    put32(text, w_base + 0x24u, 0xf8427003u);
    put32(text, w_base + 0x28u, 0x937f7840u);
    put32(text, w_base + 0x2cu, 0xeb80045fu);
    put32(text, w_base + 0x64u, enc_bl(w_base + 0x64u, get_item_sz));
    put32(text, w_base + 0x68u, 0xb840b001u);
    put32(text, w_base + 0x6cu, 0x8b1c8021u);
    put32(text, w_base + 0x70u, 0xf85f83a0u);
    put32(text, w_base + 0x74u, 0xf81f03a1u);
    size_t wf_pos = w_base + 0x78u;
    if (width_field_off < 0x100u) {
        put32(text, wf_pos, 0xb8400002u | ((width_field_off & 0x1ffu) << 12));
        wf_pos += 4u;
    } else {
        put32(text, wf_pos, 0xd2800011u | ((width_field_off & 0xffffu) << 5));
        put32(text, wf_pos + 4u, 0xb8716802u);
        wf_pos += 8u;
    }
    put32(text, wf_pos, 0x8b1c8042u);
    put32(text, wf_pos + 4u, 0xf9402370u);

    put32(text, get_item_sz + 0xbcu, enc_bl(get_item_sz + 0xbcu, get_grid));
    put32(text, get_item_sz + 0xc8u, 0xfc42b001u); /* cell_w = 0x2b */
    put32(text, get_item_sz + 0xd0u, 0xfc433002u); /* cell_h = 0x33 */
    put32(text, get_item_sz + 0x2f4u, 0xb846b040u); /* icons = 0x6b */
    put32(text, get_item_sz + 0x2f8u, 0x8b1c8000u);
    put32(text, get_item_sz + 0x2fcu, 0xfc417001u); /* icon_sz = 0x17 */

    put32(text, get_grid + 0x00u, 0xa9bf79fdu); /* stp x29, x30, [x15, #-0x10]! */
    put32(text, get_grid + 0x04u, 0xaa0f03fdu); /* mov x29, x15 */
    put32(text, get_grid + 0x08u, 0xd10021efu); /* sub x15, x15, #0x8 */
    put32(text, get_grid + 0x0cu, 0xf9403f40u); /* ldr x0, [x26, #0x78] */
    put32(text, get_grid + 0x10u, 0xf957f400u); /* thr off = 0x2fe8 */
    put32(text, get_grid + 0x14u, 0x6b16001fu); /* cmp w0, w22 */
    put32(text, get_grid + 0x18u, 0x540001a1u); /* b.ne +0x34 */
    put32(text, get_grid + 0x1cu, 0xf9403f40u); /* ldr x0, [x26, #0x78] */
    put32(text, get_grid + 0x20u, 0xf9528000u); /* distractor off = 0x2500 */
    put32(text, get_grid + 0x4cu, 0xb842f001u); /* rx_grid = 0x2f */
    put32(text, get_grid + 0x50u, 0x8b1c8021u);
    put32(text, get_grid + 0x54u, enc_bl(get_grid + 0x54u, rx_val));

    put32(text, rx_val + 0x3cu, 0xb8413020u); /* rx_val = 0x13 */
    put32(text, rx_val + 0x40u, 0x8b1c8000u);
}

static void write_width_and_meta(uint8_t *text, size_t w_base, size_t get_item_sz,
                                 size_t get_grid, size_t rx_val)
{
    write_width_and_meta_ex(text, w_base, get_item_sz, get_grid, rx_val, 0x15bu, 0xcfu);
}

static void write_height_fn_ex(uint8_t *text, size_t h_base, uint32_t info_off,
                               uint32_t height_field_off, size_t fsub_off)
{
    put32(text, h_base + 0x00u, 0xa9bf79fdu);
    put32(text, h_base + 0x04u, 0xaa0f03fdu);
    put32(text, h_base + 0x08u, 0xd10061efu);
    put32(text, h_base + 0x0cu, 0xaa0103e4u);
    put32(text, h_base + 0x10u, 0xf81f83a1u);
    put32(text, h_base + 0x14u, 0xd2800011u | ((info_off & 0xffffu) << 5));
    put32(text, h_base + 0x18u, 0xb8716880u);
    put32(text, h_base + 0x1cu, 0x8b1c8000u);
    put32(text, h_base + 0x20u, 0xf841f002u);
    put32(text, h_base + 0x24u, 0xf8427003u);
    put32(text, h_base + 0x28u, 0x937f7840u);
    put32(text, h_base + 0x2cu, 0xeb80045fu);
    put32(text, h_base + fsub_off, 0x1e603822u);
    put32(text, h_base + fsub_off + 0x04u, 0xf85f83a1u);
    size_t hf_pos = h_base + fsub_off + 0x08u;
    if (height_field_off < 0x100u) {
        put32(text, hf_pos, 0xb8400022u | ((height_field_off & 0x1ffu) << 12));
        hf_pos += 4u;
    } else {
        put32(text, hf_pos, 0xd2800011u | ((height_field_off & 0xffffu) << 5));
        put32(text, hf_pos + 4u, 0xb8716822u);
        hf_pos += 8u;
    }
    put32(text, hf_pos, 0x8b1c8042u);
    put32(text, hf_pos + 4u, 0xf9402370u);
}

static void write_height_fn(uint8_t *text, size_t h_base)
{
    write_height_fn_ex(text, h_base, 0x15bu, 0xd3u, 0xdcu);
}

static void test_width_height_resolvers(void)
{
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    struct ld_bi_grid_meta m;
    memset(&m, 0, sizeof m);
    uint32_t wf = 0, hf = 0;

    write_width_and_meta(text, 0x100, 0x400, 0x900, 0xb00);
    assert(ld_big_icon_find_width_site(text, sizeof text, text_va, 0x15b, &m, &wf) == text_va + 0x168);
    assert(wf == 0xcf);
    assert(ld_big_icon_find_width_site(text, sizeof text, text_va, 0x143, &m, &wf) == 0);
    assert(m.grid_ctrl_thr_off == 0x2fe8);
    assert(m.rx_grid_off == 0x2f);
    assert(m.rx_val_off == 0x13);
    assert(m.cell_w_off == 0x2b);
    assert(m.cell_h_off == 0x33);
    assert(m.icons_off == 0x6b);
    assert(m.icon_sz_off == 0x17);

    write_height_fn(text, 0xd00);
    assert(ld_big_icon_find_height_site(text, sizeof text, text_va, 0x15b, &hf) == text_va + 0xde0);
    assert(hf == 0xd3);
    assert(ld_big_icon_find_height_site(text, sizeof text, text_va, 0x143, &hf) == 0);
    write_height_fn(text, 0x1100);
    assert(ld_big_icon_find_height_site(text, sizeof text, text_va, 0x15b, &hf) == 0);

    /* Shifted field offsets (8.01.03.1675: info=0x17f, wf=0xef, hf=0xf3) and >0xff movz+ldr form. */
    memset(text, 0, sizeof text);
    wf = hf = 0;
    write_width_and_meta_ex(text, 0x100, 0x400, 0x900, 0xb00, 0x17fu, 0xefu);
    write_height_fn_ex(text, 0xd00, 0x17fu, 0xf3u, 0xe8u);
    assert(ld_big_icon_find_width_site(text, sizeof text, text_va, 0x17f, &m, &wf) == text_va + 0x168);
    assert(wf == 0xef);
    assert(ld_big_icon_find_height_site(text, sizeof text, text_va, 0x17f, &hf) == text_va + 0xdec);
    assert(hf == 0xf3);

    memset(text, 0, sizeof text);
    wf = hf = 0;
    write_width_and_meta_ex(text, 0x100, 0x400, 0x900, 0xb00, 0x19bu, 0x113u);
    write_height_fn_ex(text, 0xd00, 0x19bu, 0x117u, 0xdcu);
    assert(ld_big_icon_find_width_site(text, sizeof text, text_va, 0x19b, &m, &wf) == text_va + 0x168);
    assert(wf == 0x113);
    assert(ld_big_icon_find_height_site(text, sizeof text, text_va, 0x19b, &hf) == text_va + 0xde0);
    assert(hf == 0x117);
}

/* File-backed MAP_PRIVATE executable pages reproduce the actual failure;
 * a cross-page patch must survive discard on both pages, while a neighboring
 * unmodified/ unlocked page remains reclaimable. */
static void test_hook_page_pin(void)
{
    long page = sysconf(_SC_PAGESIZE);
    assert(page > 0);
    size_t bytes = (size_t)page * 3u;
    char file[] = "/tmp/ptu-hook-pin-XXXXXX";
    int fd = mkstemp(file);
    assert(fd >= 0);
    assert(unlink(file) == 0);
    assert(ftruncate(fd, (off_t)bytes) == 0);
    uint8_t *mem = mmap(NULL, bytes, PROT_READ | PROT_WRITE, MAP_PRIVATE, fd, 0);
    assert(mem != MAP_FAILED);
    close(fd);
    uint8_t *site = mem + page - 8;
    uint8_t patch[PTU_HOOK_PATCH_BYTES];
    memset(patch, 0x7b, sizeof patch);

    memcpy(site, patch, sizeof patch);
    assert(mprotect(mem, bytes, PROT_READ | PROT_EXEC) == 0);
    assert(madvise(mem, 2u * (size_t)page, MADV_DONTNEED) == 0);
    assert(memcmp(site, patch, sizeof patch) != 0);

    ptu_raise_memlock_soft();
    assert(ptu_pin_hook_site((uintptr_t)site));
    assert(ptu_pin_hook_site((uintptr_t)site));
    assert(mprotect(mem, bytes, PROT_READ | PROT_WRITE) == 0);
    memcpy(site, patch, sizeof patch);
    mem[2 * page] = 0x42;
    assert(mprotect(mem, bytes, PROT_READ | PROT_EXEC) == 0);
    assert(ptu_pin_hook_site((uintptr_t)site));
    for (int i = 0; i < 2; ++i) {
        assert(madvise(mem + i * page, (size_t)page, MADV_DONTNEED) == -1);
    }
    assert(memcmp(site, patch, sizeof patch) == 0);
    assert(madvise(mem + 2 * page, (size_t)page, MADV_DONTNEED) == 0);
    assert(mem[2 * page] == 0);
    assert(munmap(mem, bytes) == 0);

    /* Isolate an irreversible hard-limit reduction to the child. */
    pid_t child = fork();
    assert(child >= 0);
    if (child == 0) {
        const struct rlimit zero = {0, 0};
        assert(setrlimit(RLIMIT_MEMLOCK, &zero) == 0);
        uint8_t *p = mmap(NULL, (size_t)page, PROT_READ | PROT_WRITE,
                          MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        assert(p != MAP_FAILED);
        uintptr_t candidate = (uintptr_t)p;
        assert(!ptu_pin_hook_site(candidate));
        assert(errno == ENOMEM || errno == EPERM || errno == EAGAIN);
        assert(p[0] == 0);
        _exit(0);
    }
    int status;
    assert(waitpid(child, &status, 0) == child);
    assert(WIFEXITED(status) && WEXITSTATUS(status) == 0);
}

/* A cold launcher may start with an exhausted memlock allowance. It must
 * still install the hook, remember the patched bytes, and lock once budget
 * becomes available. Never pin reverted file bytes as though they were hooks. */
static void test_deferred_hook_pinning(void)
{
    pid_t child = fork();
    assert(child >= 0);
    if (child == 0) {
        const long page = sysconf(_SC_PAGESIZE);
        struct rlimit limits;
        assert(getrlimit(RLIMIT_MEMLOCK, &limits) == 0);
        assert(limits.rlim_max >= (rlim_t)(2 * page));
        struct rlimit small = {0, limits.rlim_max};
        assert(setrlimit(RLIMIT_MEMLOCK, &small) == 0);
        char file[] = "/tmp/ptu-defer-XXXXXX";
        int fd = mkstemp(file);
        assert(fd >= 0 && unlink(file) == 0);
        assert(ftruncate(fd, 2 * page) == 0);
        uint8_t *mem = mmap(NULL, 2 * (size_t)page, PROT_READ | PROT_WRITE, MAP_PRIVATE, fd, 0);
        assert(mem != MAP_FAILED);
        close(fd);
        memset(mem, 0x7b, PTU_HOOK_PATCH_BYTES);
        memset(mem + page, 0x6c, PTU_HOOK_PATCH_BYTES);
        assert(mprotect(mem, 2 * (size_t)page, PROT_READ | PROT_EXEC) == 0);
        struct ptu_patch_record a = {0}, b = {0};
        assert(ptu_record_patch(&a, (uintptr_t)mem) == PTU_PIN_PENDING);
        assert(ptu_record_patch(&b, (uintptr_t)(mem + page)) == PTU_PIN_PENDING);
        assert(mem[0] == 0x7b); /* quota failure did not undo installation */
        assert(madvise(mem + page, (size_t)page, MADV_DONTNEED) == 0);
        assert(mem[page] == 0);
        ptu_raise_memlock_soft();
        assert(ptu_retry_patch(&a) == PTU_PIN_LOCKED);
        assert(madvise(mem, (size_t)page, MADV_DONTNEED) == -1);
        assert(mem[0] == 0x7b);
        assert(ptu_retry_patch(&b) == PTU_PIN_CHANGED);
        assert(mem[page] == 0); /* no blind replay of machine instructions */
        assert(munmap(mem, 2 * (size_t)page) == 0);
        _exit(0);
    }
    int status;
    assert(waitpid(child, &status, 0) == child);
    assert(WIFEXITED(status) && WEXITSTATUS(status) == 0);
}

static void test_grid_meta_rejects_inline_hook_and_clean_disk_scan(void)
{
    static const uint32_t kTrampoline[4] = {
        0x58000050u, /* ldr x16, #8 */
        0xd61f0200u, /* br x16 */
        0xdeadbeefu,
        0x00000072u,
    };
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    const size_t get_grid = 0x900;
    write_width_and_meta(text, 0x100, 0x400, get_grid, 0xb00);

    /* Case 1: Inline-hooked prologue must fail closed instead of mis-reading 0x2500. */
    struct ld_bi_grid_meta m;
    uint32_t wf = 0;
    memset(&m, 0, sizeof m);
    memcpy(text + get_grid, kTrampoline, sizeof kTrampoline);
    assert(ld_big_icon_find_width_site(text, sizeof text, text_va, 0x15b, &m, &wf) == 0);

    /* Case 2: Clean prologue present but primary thr load missing before branch -> fail closed. */
    memset(text, 0, sizeof text);
    write_width_and_meta(text, 0x100, 0x400, get_grid, 0xb00);
    put32(text, get_grid + 0x0cu, 0xd503201fu); /* nop */
    assert(ld_big_icon_find_width_site(text, sizeof text, text_va, 0x15b, &m, &wf) == 0);

    /* Case 3: Clean on-disk mapping beats live MAP_PRIVATE COW inline hook
     * even when disk_off is unaligned within a page (p_offset != p_vaddr). */
    memset(text, 0, sizeof text);
    write_width_and_meta(text, 0x100, 0x400, get_grid, 0xb00);

    long raw_page = sysconf(_SC_PAGESIZE);
    assert(raw_page > 0);
    const size_t page = (size_t)raw_page;
    const size_t disk_off = page + 0x100u;
    const size_t file_sz = disk_off + sizeof text + page;

    char file[] = "/tmp/ptu-clean-scan-XXXXXX";
    int fd = mkstemp(file);
    assert(fd >= 0 && unlink(file) == 0);
    assert(ftruncate(fd, (off_t)file_sz) == 0);
    size_t written = 0;
    while (written < sizeof text) {
        ssize_t n = pwrite(fd, text + written, sizeof text - written, (off_t)(disk_off + written));
        assert(n > 0);
        written += (size_t)n;
    }

    /* Simulate live process memory with a 16-byte inline hook at get_grid. */
    size_t live_map_len = (disk_off - page) + sizeof text;
    uint8_t *live_map = mmap(NULL, live_map_len, PROT_READ | PROT_WRITE, MAP_PRIVATE, fd, (off_t)page);
    assert(live_map != MAP_FAILED);
    uint8_t *live_text = live_map + (disk_off - page);
    memcpy(live_text + get_grid, kTrampoline, sizeof kTrampoline);
    assert(ld_big_icon_find_width_site(live_text, sizeof text, text_va, 0x15b, &m, &wf) == 0);

    /* Mapping clean bytes from disk resolves exact site and true 0x2fe8 offset. */
    struct ld_bi_clean_seg clean = {0};
    assert(ld_bi_map_clean_fd(fd, file_sz, disk_off, sizeof text, page, &clean));
    memset(&m, 0, sizeof m);
    assert(ld_big_icon_find_width_site(clean.bytes, clean.size, text_va, 0x15b, &m, &wf) == text_va + 0x168);
    assert(m.grid_ctrl_thr_off == 0x2fe8);
    assert(wf == 0xcf);

    ld_bi_unmap_clean_seg(&clean);
    assert(munmap(live_map, live_map_len) == 0);
    close(fd);
}

static void write_dock_1x1_branch_site(uint8_t *text, size_t site)
{
    put32(text, site - 0x08u, 0xb841b001u); /* ldur w1, [x0, #0x1b] */
    put32(text, site - 0x04u, 0x8b1c8021u); /* add  x1, x1, x28, lsl #32 */
    put32(text, site + 0x00u, 0x37200161u); /* tbnz w1, #4, #0x2c */
    put32(text, site + 0x04u, 0xaa0003e1u); /* mov  x1, x0 */
    put32(text, site + 0x08u, 0xf85e03a3u); /* ldur x3, [x29, #-32] */
    put32(text, site + 0x0cu, 0xfc5c03a0u); /* ldur d0, [x29, #-64] */
    put32(text, site + 0x10u, 0x94000202u); /* bl   ... */
    put32(text, site + 0x14u, 0xf85f83a1u); /* ldur x1, [x29, #-8] */
    put32(text, site + 0x18u, 0xaa0003e2u); /* mov  x2, x0 */
    put32(text, site + 0x1cu, 0x940001dbu); /* bl   ... */
    put32(text, site + 0x20u, 0xaa1d03efu); /* mov  x15, x29 */
    put32(text, site + 0x24u, 0xa8c179fdu); /* ldp  x29, x30, [x15], #16 */
    put32(text, site + 0x28u, 0xd65f03c0u); /* ret */
}

static void test_dock_1x1_branch_resolver(void)
{
    uint8_t text[0x1000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;

    /* Empty / short buffer -> fail closed */
    assert(ld_big_icon_find_dock_1x1_branch_site(NULL, 0, text_va) == 0);
    assert(ld_big_icon_find_dock_1x1_branch_site(text, 0x20, text_va) == 0);

    /* Exact match */
    write_dock_1x1_branch_site(text, 0x300);
    assert(ld_big_icon_find_dock_1x1_branch_site(text, sizeof text, text_va) == text_va + 0x300);

    /* Wrong tbnz branch offset -> fail closed */
    put32(text, 0x300, 0x37200141u); /* #0x28 instead of #0x2c */
    assert(ld_big_icon_find_dock_1x1_branch_site(text, sizeof text, text_va) == 0);
    put32(text, 0x300, 0x37200161u);

    /* Duplicate match -> fail closed */
    write_dock_1x1_branch_site(text, 0x700);
    assert(ld_big_icon_find_dock_1x1_branch_site(text, sizeof text, text_va) == 0);
}

static uint32_t enc_beq(size_t pc, size_t target)
{
    int32_t diff = (int32_t)((int64_t)target - (int64_t)pc) / 4;
    return 0x54000000u | (((uint32_t)diff & 0x7ffffu) << 5);
}

static void write_sf_flight_site(uint8_t *text, size_t entry, size_t bl_off, size_t miss,
                                 size_t bl_target, int use_movn_boundary, int indirect_info)
{
    if (use_movn_boundary) {
        put32(text, entry - 8u, 0x928026f1u); /* mov x17, #-0x138 */
        put32(text, entry - 4u, 0xf8716ba1u); /* ldr x1, [x29, x17] */
    } else {
        put32(text, entry - 4u, 0xf85f03a1u); /* ldur x1, [x29, #-0x10] */
    }
    put32(text, entry + 0x00u, 0x6b16003fu); /* cmp  w1, w22 */
    put32(text, entry + 0x04u, enc_beq(entry + 0x04u, miss));
    put32(text, entry + 0x08u, 0xb8463020u); /* ldur w0, [x1, #0x63] */
    put32(text, entry + 0x0cu, 0x8b1c8000u); /* add  x0, x0, x28, lsl #32 */
    put32(text, entry + 0x10u, 0x6b16001fu); /* cmp  w0, w22 */
    put32(text, entry + 0x14u, enc_beq(entry + 0x14u, miss));

    if (indirect_info) {
        put32(text, bl_off - 0x14u, 0xf85e83a0u); /* ldur x0, [x29, #-0x18] */
        put32(text, bl_off - 0x0cu, 0xb840f001u); /* ldur w1, [x0, #0xf] */
        put32(text, bl_off - 0x08u, 0x8b1c8021u); /* add  x1, x1, x28, lsl #32 */
    } else {
        put32(text, bl_off - 0x14u, 0x928023f1u); /* mov x17, #-0x120 */
        put32(text, bl_off - 0x10u, 0xf8716ba1u); /* ldr x1, [x29, x17] */
    }
    put32(text, bl_off, enc_bl(bl_off, bl_target));
    put32(text, bl_off + 0x04u, 0x6b16001fu); /* cmp  w0, w22 */
    put32(text, bl_off + 0x08u, 0x910082d0u); /* add  x16, x22, #0x20 */
    put32(text, bl_off + 0x0cu, 0x9100c2d1u); /* add  x17, x22, #0x30 */
    put32(text, bl_off + 0x10u, 0x9a911202u); /* csel x2, x16, x17, ne */
}

static void test_sf_flight_sites_resolver(void)
{
    uint8_t text[0x2000];
    memset(text, 0, sizeof text);
    const uintptr_t text_va = 0x926940;
    struct ld_bi_sf_flight_site sites[2];

    /* Empty -> fail closed */
    assert(ld_big_icon_find_sf_flight_sites(NULL, 0, text_va, sites) == 0);
    assert(ld_big_icon_find_sf_flight_sites(text, sizeof text, text_va, sites) == 0);

    /* Only 1 site -> fail closed */
    write_sf_flight_site(text, 0x300, 0x420, 0x470, 0x100, 0, 1);
    assert(ld_big_icon_find_sf_flight_sites(text, sizeof text, text_va, sites) == 0);

    /* 2nd site with mismatched BL target -> fail closed */
    write_sf_flight_site(text, 0x900, 0xa20, 0xa80, 0x140, 1, 0);
    assert(ld_big_icon_find_sf_flight_sites(text, sizeof text, text_va, sites) == 0);

    /* 2nd site sharing same BL target -> exact 2 matches */
    write_sf_flight_site(text, 0x900, 0xa20, 0xa80, 0x100, 1, 0);
    assert(ld_big_icon_find_sf_flight_sites(text, sizeof text, text_va, sites) == 2);
    assert(sites[0].entry_va == text_va + 0x300);
    assert(sites[0].continue_va == text_va + 0x318);
    assert(sites[0].miss_va == text_va + 0x470);
    assert(sites[0].post_bl_va == text_va + 0x424);
    assert(sites[0].boundary_fp_off == -0x10);
    assert(sites[0].info_fp_off == -0x18);
    assert(sites[0].info_indir_off == 0xf);
    assert(sites[1].entry_va == text_va + 0x900);
    assert(sites[1].continue_va == text_va + 0x918);
    assert(sites[1].miss_va == text_va + 0xa80);
    assert(sites[1].post_bl_va == text_va + 0xa24);
    assert(sites[1].boundary_fp_off == -0x138);
    assert(sites[1].info_fp_off == -0x120);
    assert(sites[1].info_indir_off == 0);

    /* 3rd site -> ambiguous -> fail closed */
    write_sf_flight_site(text, 0x1200, 0x1320, 0x1380, 0x100, 1, 0);
    assert(ld_big_icon_find_sf_flight_sites(text, sizeof text, text_va, sites) == 0);
}

static void test_symbol_table_helpers(void)
{
    /* Rust v0 path matcher ignores crate hash and supports inherent-impl 'M'. */
    assert(ld_bi_rust_v0_match_path(
        "_RNvMNtNtNtCs5DYWEPpWYWd_12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25is_support_big_icon_inner",
        "12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25is_support_big_icon_inner"));
    assert(ld_bi_rust_v0_match_path(
        "_RNvMNtNtNtCsAbCd1234EfGh_12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25is_support_big_icon_inner",
        "12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25is_support_big_icon_inner"));
    assert(!ld_bi_rust_v0_match_path(
        "_RNvMNtNtNtCs5DYWEPpWYWd_12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25other_fn",
        "12app_launcher8launcher5utils14big_icon_utilsNtB2_12BigIconUtils25is_support_big_icon_inner"));
    assert(!ld_bi_rust_v0_match_path("BigIconUtils.isSupportBigIcon", "BigIconUtils.isSupportBigIcon"));
}

int main(void)
{
    test_hook_page_pin();
    test_deferred_hook_pinning();
    test_conf_parser();
    test_rust_resolver();
    test_dart_resolver();
    test_pad_icon_builder_resolver();
    test_notitle_icon_builder_resolver();
    test_show_title_resolver();
    test_pad_text_builder_resolver();
    test_width_height_resolvers();
    test_grid_meta_rejects_inline_hook_and_clean_disk_scan();
    test_dock_1x1_branch_resolver();
    test_sf_flight_sites_resolver();
    test_symbol_table_helpers();
    printf("PASS big_icon_unlock_test\n");
    return 0;
}
