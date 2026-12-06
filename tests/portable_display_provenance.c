/* Old zero-PTS output must never inherit the newest view-area serial. */
#include "../tools/portable/dalvik/display/display_provenance.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

static DPFrameLabel old={7,1,{1920,720,0,0,1920,720}};
static DPFrameLabel next={7,2,{1920,720,0,0,1280,720}};

static void same(const DPFrameLabel *a,const DPFrameLabel *b) {
    assert(a->generation==b->generation&&a->serial==b->serial);
    assert(!memcmp(&a->geometry,&b->geometry,sizeof(a->geometry)));
}
static void packet_ranges(void) {
    DPProvenance p={0};DPFrameLabel out,before;
    memset(&before,0xa5,sizeof(before));out=before;
    assert(dp_packet_put(&p,0x1000,64,&old));
    assert(!dp_packet_put(&p,0x1000,64,&next)); /* still queued */
    assert(dp_packet_get(&p,0x1010,48,&out));same(&out,&old);
    assert(dp_packet_put(&p,0x1020,32,&next)); /* consumed old allocation overlaps */
    out=before;assert(!dp_packet_get(&p,0x1000,64,&out));assert(!memcmp(&out,&before,sizeof(out)));
    assert(dp_packet_get(&p,0x1028,16,&out));same(&out,&next);
    assert(!dp_packet_get(&p,0x1020,33,&out));
    assert(!dp_packet_put(&p,UINTPTR_MAX-7,16,&next));
    assert(!dp_packet_put(&p,0,16,&next));
    assert(!dp_packet_put(&p,0x1020,32,NULL));
    assert(!dp_packet_get(&p,0x1020,16,&out)); /* invalid new source cannot inherit old */
    assert(!dp_packet_get(&p,0x1020,0,&out));
    assert(!dp_packet_put(NULL,0x1000,16,&next));
}
static void bounded_packets(void) {
    DPProvenance p={0};DPFrameLabel out;
    for(unsigned i=0;i<128;i++)assert(dp_packet_put(&p,0x1000+i*32,16,&old));
    assert(!dp_packet_put(&p,0x5000,16,&next));
    assert(dp_packet_get(&p,0x1000+127*32,16,&out));same(&out,&old);
    assert(dp_packet_put(&p,0x5000,16,&next));
    assert(!dp_packet_get(&p,0x1000+127*32,16,&out));
    assert(dp_packet_get(&p,0x1000,16,&out));same(&out,&old);
    assert(dp_packet_get(&p,0x5000,16,&out));same(&out,&next);
    dp_provenance_reset(&p);
    assert(!dp_packet_get(&p,0x1000,16,&out));
}
static void reordered_decoder_indices(void) {
    DPProvenance p={0};DPFrameLabel out,before;
    memset(&before,0xa5,sizeof(before));out=before;
    assert(dp_decoder_put(&p,0x9000,3,&old));
    assert(dp_decoder_put(&p,0x9000,17,&next));
    assert(dp_decoder_put(&p,0xa000,3,&next));
    assert(dp_decoder_take(&p,0x9000,17,1,&out));same(&out,&next);
    assert(dp_decoder_take(&p,0x9000,3,1,&out));same(&out,&old);
    assert(dp_decoder_take(&p,0xa000,3,1,&out));same(&out,&next);
    out=before;assert(!dp_decoder_take(&p,0x9000,3,1,&out));
    assert(!memcmp(&out,&before,sizeof(out)));
    assert(dp_decoder_put(&p,0x9000,3,&next));
    assert(!dp_decoder_take(&p,0x9000,3,0,&out));
    assert(!dp_decoder_take(&p,0x9000,3,1,&out)); /* failed native lookup consumed stale label */
    assert(dp_decoder_put(&p,0x9000,3,&old));
    assert(dp_decoder_put(&p,0x9000,3,NULL));
    assert(!dp_decoder_take(&p,0x9000,3,1,&out));
    assert(!dp_decoder_put(&p,0x9000,-1,&old));
    assert(!dp_decoder_put(&p,0x9000,32,&old));
    assert(!dp_decoder_put(&p,0,3,&old));
    assert(dp_decoder_put(&p,0x9000,31,&next));
    assert(dp_decoder_take(&p,0x9000,31,1,&out));same(&out,&next);
    for(unsigned i=0;i<4;i++) {
        dp_provenance_reset(&p);
        for(unsigned j=0;j<4;j++)assert(dp_decoder_put(&p,0x9000+j*4096,3,&old));
        assert(!dp_decoder_put(&p,0xf000,3,&next));
        dp_decoder_reset(&p,0x9000+i*4096);
        assert(dp_decoder_put(&p,0xf000,3,&next));
    }
    dp_provenance_reset(&p);assert(!dp_decoder_take(&p,0xf000,3,1,&out));
}
static void old_output_cannot_open_touch(void) {
    DPProvenance p={0};DPFrameLabel decoded,input;
    DPState s={0};float x=-1,y=-1;int area=-1;uint64_t serial=0;
    assert(dp_begin(&s,7,0,100));
    assert(!dp_ack(&s,7,1,DP_FRAME,&old.geometry,100));
    assert(!dp_ack(&s,7,1,DP_CROP,&old.geometry,100));
    assert(dp_ack(&s,7,1,DP_LAYOUT,&old.geometry,100));
    assert(dp_desire(&s,7,1,101));
    assert(dp_next_command(&s,7,101,&area,&serial)&&area==1&&serial==2);
    assert(dp_packet_put(&p,0x1000,64,&old));
    assert(dp_packet_put(&p,0x2000,64,&next));
    assert(dp_packet_get(&p,0x1000,64,&input));
    assert(dp_decoder_put(&p,0x9000,3,&input));
    assert(dp_packet_get(&p,0x2000,64,&input));
    assert(dp_decoder_put(&p,0x9000,17,&input));
    assert(dp_decoder_take(&p,0x9000,3,1,&decoded));
    assert(!dp_ack(&s,decoded.generation,decoded.serial,DP_FRAME,&decoded.geometry,102));
    assert(!dp_touch(&s,7,1,102,1279,719,&x,&y)&&x==-1&&y==-1);
    assert(dp_decoder_take(&p,0x9000,17,1,&decoded));
    assert(!dp_ack(&s,decoded.generation,decoded.serial,DP_FRAME,&decoded.geometry,103));
    assert(!dp_ack(&s,7,2,DP_CROP,&decoded.geometry,103));
    assert(!dp_touch(&s,7,2,103,1279,719,&x,&y));
    assert(dp_ack(&s,7,2,DP_LAYOUT,&decoded.geometry,103));
    assert(dp_touch(&s,7,2,104,1279,719,&x,&y)&&x==1279&&y==719);
    dp_provenance_reset(&p);dp_stop(&s,7);
    assert(!dp_decoder_take(&p,0x9000,17,1,&decoded));
    assert(!dp_touch(&s,7,2,105,1279,719,&x,&y));
}

int main(void) {
    packet_ranges();bounded_packets();reordered_decoder_indices();old_output_cannot_open_touch();
    puts("PASS provenance: packet subranges/overlap/reuse, bounded queues/decoder pools, reordered indices, stale-frame touch refusal, reset");
    return 0;
}
