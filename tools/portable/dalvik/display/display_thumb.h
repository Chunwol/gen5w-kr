#ifndef GEN5W_DISPLAY_THUMB_H
#define GEN5W_DISPLAY_THUMB_H
#include <stddef.h>
#include <stdint.h>

typedef struct {
    unsigned char patch[8], trampoline[24];
    uint32_t length,resume_size;
} DPThumbPlan;

/* Exact V039 prologues only. Pure byte generation, NEVER a process-memory
 * writer. A caller still needs full-library hash/ELF/range validation, an
 * activation point before target execution, and protected install/rollback.
 * Profiles: 1 crop, 2 setup, 3 render-local, 4 Render, 5 Decode, 6 teardown,
 * 7 screen ProcessFrames.
 * Target must be a Thumb wrapper (compile with target("thumb") if the rest
 * of the engine is ARM). Trampoline needs 24 bytes and 4-byte alignment.
 * Some prologues consume 12 original bytes although the entry patch is 8;
 * resuming in the middle of an original 32-bit instruction is forbidden. */
int dp_thumb_plan(int profile, const unsigned char *original, size_t size,
                  uint32_t entry, uint32_t target, DPThumbPlan *out);
#endif
