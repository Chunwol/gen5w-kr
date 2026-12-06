#ifndef GEN5W_DISPLAY_MODULES_H
#define GEN5W_DISPLAY_MODULES_H
#include <stddef.h>
#include <stdint.h>

typedef struct {
    uintptr_t base;
    size_t size;
    void *handle;
    int profile;
    char path[512];
} DPModule;

/* Discover exactly one already-mapped immutable stock image. Verify device /
 * inode, full file hash and every loaded RX segment. NEVER loads a library,
 * modifies it, or accepts a deleted/ambiguous basename. Failure leaves out.
 * hold adds a loader reference only AFTER successful inspection. */
int dp_module_inspect(int profile,DPModule *out);
int dp_module_hold(int profile,DPModule *out);
void dp_module_close(DPModule *module);
void *dp_module_address(const DPModule *module,size_t offset,size_t size,int required);
/* dlsym must resolve into THIS image's PT_LOAD, not an imported dependency. */
void *dp_module_symbol(const DPModule *module,const char *name);
#endif
