#ifndef GEN5W_DISPLAY_NATIVE_PREPARE_H
#define GEN5W_DISPLAY_NATIVE_PREPARE_H
#include "display_prepare.h"
typedef struct {
    int status;
    DPModule modules[8];
    DPCF cf;
    uint32_t originals[DP_HOOK_COUNT],targets[DP_HOOK_COUNT];
    void *trampolines;
    size_t trampoline_size;
    uint32_t system_exports[3];
    uint32_t send_command,touch,socket_read;
} DPNativePrepared;

/* Process-lifetime object, zero initialized. Caller serializes this operation
 * BEFORE any native create, and independently resolves/verifies these system
 * exports: memcpy and actual same-owner __android_log_print/vprint (use
 * dp_platform_bind; NOT unconditional liblog lookup). Only the exact
 * seven GOT slots and seven entries are modified. No disk or audio changes.
 * All 8 native images must already be loaded (managed owner loads Player).
 * 1 installed; 0 safely declined; -1 unsafe rollback: MUST ABORT native create.
 * On installed/unsafe results mappings and loader references live until exit;
 * there is intentionally no runtime uninstall/free API. */
int dp_native_prepare(DPNativePrepared *prepared,const uint32_t targets[DP_HOOK_COUNT],
                       const uint32_t system_exports[3],int quiescent);
int dp_native_prepare_reason(void);
#endif
