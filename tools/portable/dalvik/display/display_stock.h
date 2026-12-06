#ifndef GEN5W_DISPLAY_STOCK_H
#define GEN5W_DISPLAY_STOCK_H
#include <stddef.h>

enum {
    DP_STOCK_VENDOR = 1, DP_STOCK_CORE = 2, DP_STOCK_UTILS = 3,
    DP_STOCK_RENDERER = 4, DP_STOCK_PLAYER = 5, DP_STOCK_ANDROID = 6,
    DP_STOCK_CORE_UTILS = 7, DP_STOCK_VPU = 8
};

/* Raw immutable file bytes, never a pathname prefix or version label. */
int dp_stock_verify(int profile, const unsigned char *file, size_t size);
/* Additionally verify every executable PT_LOAD against its loaded bytes.
 * image is a bounded/readable load-image fixture, or a base address whose
 * executable ranges the runtime caller has independently checked readable.
 * Writable segments/GOT are relocated by the loader and are NOT compared. */
int dp_stock_validate(int profile, const unsigned char *file, size_t size,
                      const unsigned char *image, size_t image_size);
#endif
