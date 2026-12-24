#ifndef GEN5W_DISPLAY_PREPARE_H
#define GEN5W_DISPLAY_PREPARE_H
#include "display_install.h"
#include "display_modules.h"
#include "display_protocol.h"

enum {DP_SERVER_DELEGATE,DP_SESSION_DELEGATE,DP_WIDTH_HEIGHT,DP_PROCESS_DATA,
      DP_PACKET_COPY,DP_VPU_INFO,DP_RENDER_LOG,DP_CROP_ENTRY,DP_SETUP_ENTRY,
      DP_RENDER_LOCAL_ENTRY,DP_RENDER_ENTRY,DP_DECODE_ENTRY,DP_TEARDOWN_ENTRY,
      DP_FRAMES_ENTRY,DP_HOOK_COUNT};
#define DP_ENTRY_HOOKS (DP_HOOK_COUNT-DP_CROP_ENTRY)
typedef struct {uint32_t base;const unsigned char *bytes;size_t size;} DPImage;
typedef struct {
    DPWrite writes[DP_HOOK_COUNT];
    unsigned char trampolines[DP_ENTRY_HOOKS][32];
    uint32_t originals[DP_HOOK_COUNT];
} DPPreparePlan;

/* Pure combined plan for all seven module-local GOT and seven exact entry hooks.
 * Images have ALREADY passed stock + loaded-text verification. expected_got
 * must be resolved from the independently verified owning modules. All target
 * wrappers are authored Thumb entries, outside stock/trampoline images.
 * Output unchanged on failure. No writes / allocations / module loads. */
int dp_prepare_plan(const DPImage images[8],const uint32_t targets[DP_HOOK_COUNT],
                    const uint32_t expected_got[7],uint32_t trampoline_base,
                    DPPreparePlan *out);
#endif
