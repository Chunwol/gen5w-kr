#ifndef GEN5W_DISPLAY_MEMORY_H
#define GEN5W_DISPLAY_MEMORY_H
#include "display_install.h"

typedef struct {uintptr_t begin,end;} DPMemoryRange;

/* Read-only check against actual process mappings; required uses POSIX R/W/X
 * bits. No dereference, no protection changes, bounded /proc scan. */
int dp_memory_range(uintptr_t address,size_t size,int required);
/* Real process adapter for the tested transaction. Caller has verified module
 * hashes/loaded text and supplies ONLY the exact approved patch spans. Native
 * create must not have started. No mapping is allocated or unmapped here.
 * Unsupported OS returns declined; -1 must abort native create. */
int dp_memory_install(const DPWrite *writes,unsigned count,int quiescent,
                       const DPMemoryRange *allowed,unsigned allowed_count);
#endif
