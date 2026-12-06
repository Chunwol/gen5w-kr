#ifndef GEN5W_DISPLAY_PROVENANCE_H
#define GEN5W_DISPLAY_PROVENANCE_H
#include "display_state.h"

typedef struct {uint64_t generation,serial;DPGeometry geometry;} DPFrameLabel;
typedef struct {
    uintptr_t address;
    size_t size;
    unsigned used,consumed;
    DPFrameLabel label;
} DPPacketLabel;
typedef struct {
    uintptr_t control;
    uint32_t valid;
    DPFrameLabel labels[32];
} DPDecoderLabels;
typedef struct {
    DPPacketLabel packets[128];
    DPDecoderLabels decoders[4];
} DPProvenance;

/* Caller serializes access. Labels carry validated geometry by VALUE, never a
 * pointer to a header that can be overwritten by the next configuration.
 * No memory at packet/control addresses is dereferenced by this module.
 * Unknown/overflow is a refusal, not a guess using the newest session label. */
void dp_provenance_reset(DPProvenance *p);
/* Copy-boundary producer. A NULL/invalid label invalidates overlapping cached
 * allocations to prevent a new untracked buffer inheriting a previous label. */
int dp_packet_put(DPProvenance *p,uintptr_t data,size_t size,const DPFrameLabel *label);
/* Decoder can consume a subrange after advancing past NAL headers. Mark the
 * packet consumed so bounded storage can be reused; retries may still read it
 * until eviction. A missing label is always refused, never reconstructed. */
int dp_packet_get(DPProvenance *p,uintptr_t data,size_t size,DPFrameLabel *out);
void dp_decoder_reset(DPProvenance *p,uintptr_t control);
/* Associate an actually decoded buffer index; NULL invalidates that index. */
int dp_decoder_put(DPProvenance *p,uintptr_t control,int index,const DPFrameLabel *label);
/* Consume at the native display-index lookup. Failure clears an old label and
 * never changes *out. Native success must be explicitly observed, not assumed. */
int dp_decoder_take(DPProvenance *p,uintptr_t control,int index,int native_success,DPFrameLabel *out);
#endif
