#include "display_prepare.h"
#include "display_thumb.h"
#include <string.h>

static uint32_t u32(const unsigned char *p) {
    return (uint32_t)p[0]|(uint32_t)p[1]<<8|(uint32_t)p[2]<<16|(uint32_t)p[3]<<24;
}
static void put32(unsigned char *p,uint32_t value) {
    for (unsigned i=0;i<4;i++) p[i]=(unsigned char)(value>>(i*8));
}
int dp_prepare_plan(const DPImage images[8],const uint32_t targets[DP_HOOK_COUNT],
                    const uint32_t expected[7],uint32_t tramp,DPPreparePlan *out) {
    static const unsigned modules[DP_HOOK_COUNT]={0,0,1,1,3,3,3,3,1,3,3,3,1,1};
    static const uint32_t offsets[DP_HOOK_COUNT]={0x15f14,0x15fcc,0x1ff30,0x1ff28,
        0xcf2c,0xcf4c,0xce64,0x7400,0x10f58,0x72d8,0x7bc0,0x61e8,0xf6c8,0x146a0};
    DPPreparePlan plan;
    if (!images || !targets || !expected || !out || !tramp || (tramp&3) ||
        tramp>UINT32_MAX-DP_ENTRY_HOOKS*32) return 0;
    for (unsigned n=0;n<8;n++) {
        const DPImage *m=images+n;
        if (!m->base || (m->base&4095) || !m->bytes || !m->size ||
            m->size>64*1024*1024 || m->size>UINT32_MAX-m->base) return 0;
        if (tramp<m->base+m->size && tramp+DP_ENTRY_HOOKS*32>m->base) return 0;
        for (unsigned j=0;j<n;j++)
            if (m->base<images[j].base+images[j].size &&
                m->base+m->size>images[j].base) return 0;
    }
    memset(&plan,0,sizeof(plan));
    for (unsigned i=0;i<DP_HOOK_COUNT;i++) {
        const DPImage *m=images+modules[i];uint32_t offset=offsets[i],target=targets[i]&~1u;
        unsigned size=i<7?4:8;
        if (!(targets[i]&1) || !target || (target>=tramp && target<tramp+DP_ENTRY_HOOKS*32) ||
            offset>=m->size || size>m->size-offset) return 0;
        for (unsigned n=0;n<8;n++)
            if (target>=images[n].base && target<images[n].base+images[n].size) return 0;
        DPWrite *w=plan.writes+i;
        w->address=m->base+offset;w->size=size;w->code=i>=7;
        memcpy(w->expected,m->bytes+offset,size);
        if (i<7) {
            if (!expected[i] || u32(w->expected)!=expected[i]) return 0;
            put32(w->replacement,targets[i]);plan.originals[i]=expected[i];
        } else {
            DPThumbPlan t;
            if (!dp_thumb_plan((int)i-6,m->bytes+offset,m->size-offset,
                                m->base+offset,targets[i],&t)) return 0;
            memcpy(w->replacement,t.patch,8);
            memcpy(plan.trampolines[i-7],t.trampoline,t.length);
            plan.originals[i]=(tramp+(i-7)*32)|1u;
        }
    }
    *out=plan;return 1;
}
