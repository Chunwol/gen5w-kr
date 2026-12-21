#ifndef GEN5W_DISPLAY_PLATFORM_H
#define GEN5W_DISPLAY_PLATFORM_H
#include "display_modules.h"
/* Renderer has already been held and verified. Resolve memcpy and the
 * logger's PAIRED print/vprint from the actual GOT owners. Android V039 can
 * bind __android_log_print to libcutils rather than liblog. Never forward a
 * libcutils call through a different liblog implementation. Known libc/log
 * owners only; any mismatch leaves output unchanged and declines activation.
 * Caller holds the renderer/dependency loader references across all use. */
int dp_platform_bind(const DPModule *renderer,uint32_t out[3]);
#endif
