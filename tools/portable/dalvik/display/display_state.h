/* Authored geometry core. Caller serializes access on its session owner queue. */
#ifndef GEN5W_DISPLAY_STATE_H
#define GEN5W_DISPLAY_STATE_H
#include <stddef.h>
#include <stdint.h>
#define DP_TIMEOUT_MS UINT64_C(5000)

typedef struct {
    uint32_t coded_w, coded_h, x, y, w, h;
} DPGeometry;

enum { DP_STOPPED = 0, DP_WAITING = 1, DP_COMMITTED = 2, DP_FAILED = 3 };
enum { DP_FRAME = 1, DP_CROP = 2, DP_LAYOUT = 4 };

typedef struct {
    uint64_t generation, serial, committed_serial, deadline, last_now;
    int32_t phase, desired, pending, committed, ready;
    DPGeometry candidate, geometry;
} DPState;

/* Config header only: caller must qualify opcode 1. 1 valid, 0 legacy (no
 * active rect), -1 malformed. Failure never changes *out. Wire floats are LE. */
int dp_parse_config(const unsigned char *data, size_t size, DPGeometry *out);
/* Start only after native negotiation. Zero-initialize State before first use;
 * generation must strictly increase even after stop. Initial three boundaries
 * are still required; begin does not claim the decoder or Surface is ready. */
int dp_begin(DPState *s, uint64_t generation, int area, uint64_t now);
int dp_desire(DPState *s, uint64_t generation, int area, uint64_t now);
/* Returns 1 once per flight, writes requested area and serial on success only. */
int dp_next_command(DPState *s, uint64_t generation, uint64_t now,
                    int *area, uint64_t *serial);
/* Each observer must capture generation+serial when starting its operation,
 * never stamp an old callback with the newest serial. Returns 1 on commit. */
int dp_ack(DPState *s, uint64_t generation, uint64_t serial, unsigned boundary,
           const DPGeometry *geometry, uint64_t now);
int dp_tick(DPState *s, uint64_t generation, uint64_t now);
int dp_stop(DPState *s, uint64_t generation);
/* New Surface / presentation epoch, NOT a protocol command. Invalidate all
 * three previous observations and close input until future frames, crop and
 * layout match a fresh serial. Existing pending area/desired intent survives. */
int dp_rebind(DPState *s,uint64_t generation,uint64_t now);
/* Pixel-to-source mapping, not native HID normalization. No output on refusal. */
int dp_touch(DPState *s, uint64_t generation, uint64_t serial, uint64_t now,
             float x, float y, float *source_x, float *source_y);
#endif
