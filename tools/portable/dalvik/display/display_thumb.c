#include "display_thumb.h"
#include <string.h>

static void word(unsigned char *p, uint32_t value) {
    for (unsigned i = 0; i < 4; i++) p[i] = (unsigned char)(value >> (i * 8));
}

static void absolute_jump(unsigned char *p, uint32_t thumb_target) {
    static const unsigned char load_pc[4] = {0xdf, 0xf8, 0x00, 0xf0};
    memcpy(p, load_pc, sizeof(load_pc));
    word(p + 4, thumb_target);
}

int dp_thumb_plan(int profile, const unsigned char *original, size_t size,
                  uint32_t entry, uint32_t target, DPThumbPlan *out) {
    static const unsigned char crop[8] = {0x30,0xb5,0x04,0x46,0x00,0x68,0x87,0xb0};
    static const unsigned char setup[8] = {0x2d,0xe9,0xf0,0x4f,0xdf,0xf8,0xb8,0x4b};
    static const unsigned char local[8] = {0x2d,0xe9,0xf3,0x41,0x12,0x4f,0x06,0x46};
    static const unsigned char render[12] = {0x2d,0xe9,0xf0,0x47,0x9a,0x46,0x90,0xf8,0x3c,0x30,0x88,0xb0};
    static const unsigned char decode[12] = {0x2d,0xe9,0xf0,0x4f,0x1d,0x46,0xdf,0xf8,0x38,0x34,0x16,0x46};
    static const unsigned char teardown[8] = {0x2d,0xe9,0xf0,0x4f,0x2d,0xed,0x02,0x8b};
    static const unsigned char frames[8] = {0x2d,0xe9,0xf0,0x4f,0xdf,0xf8,0x34,0x36};
    const unsigned char *known;
    unsigned span=8,jump=8;
    DPThumbPlan plan;
    switch (profile) {
        case 1:known=crop;break;
        case 2:known=setup;break;
        case 3:known=local;break;
        case 4:known=render;span=12;break;
        case 5:known=decode;span=12;break;
        case 6:known=teardown;break;
        case 7:known=frames;break;
        default:return 0;
    }
    if (!original || !out || size < span || !entry || (entry & 7) ||
        entry > UINT32_MAX - span || !(target & 1) ||
        ((target & ~UINT32_C(1)) >= entry &&
         (target & ~UINT32_C(1)) < entry + span)) return 0;
    if (memcmp(original, known, span)) return 0;
    memset(&plan, 0, sizeof(plan));
    absolute_jump(plan.patch, target);
    plan.resume_size=span;
    if (profile == 1 || profile == 6) {
        memcpy(plan.trampoline, known, 8);
        plan.length = 16;
    } else if (profile == 2) {
        /* Original LDR.W r4,[PC,#0xbb8] reads the literal 0xebd0. Preserve
         * that value, not its PC-relative instruction at a different address.
         * The following ADD r4,PC stays in the original body at original PC. */
        static const unsigned char relocated[8] = {0x2d,0xe9,0xf0,0x4f,0xdf,0xf8,0x08,0x40};
        memcpy(plan.trampoline, relocated, sizeof(relocated));
        word(plan.trampoline + 16, UINT32_C(0xebd0));
        plan.length = 20;
    } else if (profile == 7) {
        /* Same shape as setup: LDR.W r3,[PC,#0x634] reads the literal 0xb486. */
        static const unsigned char relocated[8] = {0x2d,0xe9,0xf0,0x4f,0xdf,0xf8,0x08,0x30};
        memcpy(plan.trampoline, relocated, sizeof(relocated));
        word(plan.trampoline + 16, UINT32_C(0xb486));
        plan.length = 20;
    } else if (profile == 3) {
        /* LDR16 r7,[PC,#72] -> LDR.W r7 from our literal pool. */
        static const unsigned char relocated[12] = {
            0x2d,0xe9,0xf3,0x41,0xdf,0xf8,0x0c,0x70,0x06,0x46,0x00,0xbf};
        memcpy(plan.trampoline,relocated,sizeof(relocated));
        word(plan.trampoline+20,UINT32_C(1000000));
        jump=12;plan.length=24;
    } else if (profile == 4) {
        memcpy(plan.trampoline,render,12);
        jump=12;plan.length=20;
    } else {
        /* MOV r6,r2 is independent of the PC-relative r3 load. Move it
         * before LDR.W r3 so both the jump and literal remain word-aligned. */
        static const unsigned char relocated[12] = {
            0x2d,0xe9,0xf0,0x4f,0x1d,0x46,0x16,0x46,0xdf,0xf8,0x08,0x30};
        memcpy(plan.trampoline,relocated,sizeof(relocated));
        word(plan.trampoline+20,UINT32_C(0x6c10));
        jump=12;plan.length=24;
    }
    absolute_jump(plan.trampoline + jump, (entry + span) | 1);
    *out = plan;
    return 1;
}
