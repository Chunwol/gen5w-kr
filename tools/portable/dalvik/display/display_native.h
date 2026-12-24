#ifndef GEN5W_DISPLAY_NATIVE_H
#define GEN5W_DISPLAY_NATIVE_H
#include "display_native_prepare.h"
#include "display_session.h"
/* Attach only once, after the verified native transaction, BEFORE create.
 * No constructor/JNI_OnLoad installs these hooks or advertises viewAreas. */
int dp_display_targets(uint32_t out[DP_HOOK_COUNT]);
int dp_display_attach(DPNativePrepared *,int initial_area);
int dp_display_before_create(int initial_area);
/* Only after UI suspension + completed OEM Delete (all callback records gone).
 * Leaves installed trampolines intact, but every seam becomes stock passthrough.
 * No live session/UUID/input/command/window may cross this mode boundary. */
int dp_display_legacy(void);
int dp_display_surface(uintptr_t window,uint64_t epoch,uintptr_t *old_window);
int dp_display_snapshot(DPSnapshot *);
int dp_display_desire(int area);
int dp_display_layout(const DPFrameLabel *,int observed_width,int observed_height);
int dp_display_touch(uint64_t generation,uint64_t serial,float x,float y,float *sx,float *sy);
typedef int (*DPSendTouch)(void *context,float source_x,float source_y,int press);
int dp_display_input(uint64_t generation,uint64_t serial,float x,float y,int press,
                        DPSendTouch send,void *context);
/* Call on dedicated managed command thread, serialized with before/Delete/
 * after. Native callbacks never wait on that managed lock. */
int dp_display_poll(void);
/* Screen streams the phone has torn down inside a live session, for the frozen-screen recovery. */
int dp_display_screen_teardowns(void);
int dp_display_before_delete(void);
void dp_display_after_delete(void);
#endif
