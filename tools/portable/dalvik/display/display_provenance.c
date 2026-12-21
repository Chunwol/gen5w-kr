#include "display_provenance.h"
#include <string.h>

static int label_valid(const DPFrameLabel *l) {return l && l->generation && l->serial;}

static int packet_range(uintptr_t data,size_t size) {
    return data && size && size<=16u*1024u*1024u && size<=UINTPTR_MAX-data;
}

static int overlaps(const DPPacketLabel *p,uintptr_t data,size_t size) {
    return p->used && data<p->address+p->size && p->address<data+size;
}

void dp_provenance_reset(DPProvenance *p) {if (p) memset(p,0,sizeof(*p));}

int dp_packet_put(DPProvenance *p,uintptr_t data,size_t size,const DPFrameLabel *label) {
    unsigned free_slot=128,consumed=128;
    if (!p || !packet_range(data,size)) return 0;
    if (!label_valid(label)) {
        for (unsigned i=0;i<128;i++)
            if (overlaps(&p->packets[i],data,size)) p->packets[i].used=0;
        return 0;
    }
    for (unsigned i=0;i<128;i++) {
        DPPacketLabel *packet=&p->packets[i];
        if (overlaps(packet,data,size) && !packet->consumed) return 0;
        if (!packet->used && free_slot==128) free_slot=i;
        if (packet->used && packet->consumed && consumed==128) consumed=i;
    }
    if (free_slot==128) free_slot=consumed;
    if (free_slot==128) return 0;
    for (unsigned i=0;i<128;i++)
        if (overlaps(&p->packets[i],data,size)) p->packets[i].used=0;
    p->packets[free_slot].address=data;
    p->packets[free_slot].size=size;
    p->packets[free_slot].used=1;
    p->packets[free_slot].consumed=0;
    p->packets[free_slot].label=*label;
    return 1;
}

int dp_packet_get(DPProvenance *p,uintptr_t data,size_t size,DPFrameLabel *out) {
    if (!p || !out || !packet_range(data,size)) return 0;
    for (unsigned i=0;i<128;i++) {
        DPPacketLabel *packet=&p->packets[i];
        if (packet->used && data>=packet->address && size<=packet->size &&
            data-packet->address<=packet->size-size) {
            *out=packet->label;
            packet->consumed=1;
            return 1;
        }
    }
    return 0;
}

static DPDecoderLabels *decoder(DPProvenance *p,uintptr_t control) {
    for (unsigned i=0;i<4;i++) if (p->decoders[i].control==control) return &p->decoders[i];
    return 0;
}

void dp_decoder_reset(DPProvenance *p,uintptr_t control) {
    DPDecoderLabels *pool;
    if (!p || !control) return;
    pool=decoder(p,control);
    if (pool) memset(pool,0,sizeof(*pool));
}

int dp_decoder_put(DPProvenance *p,uintptr_t control,int index,const DPFrameLabel *label) {
    DPDecoderLabels *pool;
    uint32_t bit;
    if (!p || !control || index<0 || index>=32) return 0;
    bit=UINT32_C(1)<<(unsigned)index;
    pool=decoder(p,control);
    if (!label_valid(label)) {
        if (pool) pool->valid&=~bit;
        return 1;
    }
    if (!pool) {
        for (unsigned i=0;i<4;i++) if (!p->decoders[i].control) {
            pool=&p->decoders[i];pool->control=control;break;
        }
    }
    if (!pool) return 0;
    pool->labels[index]=*label;
    pool->valid|=bit;
    return 1;
}

int dp_decoder_take(DPProvenance *p,uintptr_t control,int index,int native_success,DPFrameLabel *out) {
    DPDecoderLabels *pool;
    uint32_t bit;
    if (!p || !out || !control || index<0 || index>=32) return 0;
    pool=decoder(p,control);
    bit=UINT32_C(1)<<(unsigned)index;
    if (!pool || !(pool->valid&bit)) return 0;
    pool->valid&=~bit;
    if (native_success!=1 || !label_valid(&pool->labels[index])) return 0;
    *out=pool->labels[index];
    return 1;
}
