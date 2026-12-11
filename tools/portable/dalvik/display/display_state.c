#include "display_state.h"
#include <string.h>

static int finite_float(float value) {
    union { float f; uint32_t u; } bits;
    bits.f = value;
    return (bits.u & UINT32_C(0x7f800000)) != UINT32_C(0x7f800000);
}

static int pixel(const unsigned char *p, uint32_t *out) {
    union { float f; uint32_t u; } bits;
    bits.u = (uint32_t)p[0] | (uint32_t)p[1] << 8 |
             (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
    /* Range check precedes the float->integer cast (NaN/overflow are UB). */
    if (!finite_float(bits.f) || bits.f < 0 || bits.f > 16384) return 0;
    *out = (uint32_t)bits.f;
    return (float)*out == bits.f;
}

int dp_parse_config(const unsigned char *data, size_t size, DPGeometry *out) {
    DPGeometry r;
    if (!data || !out || size < 128) return -1;
    if (!pixel(data + 0x10, &r.coded_w) || !pixel(data + 0x14, &r.coded_h) ||
        !pixel(data + 0x20, &r.x) || !pixel(data + 0x24, &r.y) ||
        !pixel(data + 0x28, &r.w) || !pixel(data + 0x2c, &r.h) ||
        !r.coded_w || !r.coded_h) return -1;
    if (!(r.x | r.y | r.w | r.h)) return 0;
    if (!r.w || !r.h || r.x > r.coded_w || r.y > r.coded_h ||
        r.w > r.coded_w - r.x || r.h > r.coded_h - r.y) return -1;
    *out = r;
    return 1;
}

static int area_valid(int area) { return area == 0 || area == 1; }

static int target_geometry(const DPGeometry *r, int area) {
    return r && area_valid(area) && (r->coded_w == 1280 || r->coded_w == 1920) &&
           r->coded_h == 720 && !r->x && !r->y && r->h == 720 &&
           r->w == (area ? 1280u : 1920u) && r->w <= r->coded_w;
}

int dp_tick(DPState *s, uint64_t generation, uint64_t now) {
    if (!s || !generation || generation != s->generation ||
        (s->phase != DP_WAITING && s->phase != DP_COMMITTED)) return 0;
    /* Independent render, packet and UI threads can sample CLOCK_MONOTONIC
     * in one order and acquire the session mutex in another. */
    if (now < s->last_now) now = s->last_now;
    if (now == UINT64_MAX || (s->phase == DP_WAITING && now >= s->deadline)) {
        s->phase = DP_FAILED;
        s->ready = 0;
        return 0;
    }
    s->last_now = now;
    return 1;
}

int dp_begin(DPState *s, uint64_t generation, int area, uint64_t now) {
    if (!s || !generation || generation <= s->generation || !area_valid(area) ||
        now > UINT64_MAX - DP_TIMEOUT_MS) return 0;
    memset(s, 0, sizeof(*s));
    s->generation = generation;
    s->serial = 1;
    s->desired = s->pending = area;
    s->committed = -1;
    s->phase = DP_WAITING;
    s->last_now = now;
    s->deadline = now + DP_TIMEOUT_MS;
    return 1;
}

int dp_desire(DPState *s, uint64_t generation, int area, uint64_t now) {
    if (!area_valid(area) || !dp_tick(s, generation, now)) return 0;
    s->desired = area;
    return 1;
}

int dp_next_command(DPState *s, uint64_t generation, uint64_t now,
                    int *area, uint64_t *serial) {
    if (!area || !serial || !dp_tick(s, generation, now) ||
        s->phase != DP_COMMITTED || s->desired == s->committed) return 0;
    now = s->last_now;
    if (s->serial == UINT64_MAX || now > UINT64_MAX - DP_TIMEOUT_MS) {
        s->phase = DP_FAILED;
        return 0;
    }
    s->serial++;
    s->pending = s->desired;
    s->ready = 0;
    memset(&s->candidate, 0, sizeof(s->candidate));
    s->deadline = now + DP_TIMEOUT_MS;
    s->phase = DP_WAITING;
    *area = s->pending;
    *serial = s->serial;
    return 1;
}

int dp_ack(DPState *s, uint64_t generation, uint64_t serial, unsigned boundary,
           const DPGeometry *geometry, uint64_t now) {
    if (!s || generation != s->generation || serial != s->serial ||
        (boundary != DP_FRAME && boundary != DP_CROP && boundary != DP_LAYOUT) ||
        !dp_tick(s, generation, now) || s->phase != DP_WAITING ||
        !target_geometry(geometry, s->pending)) return 0;
    /* Do not combine a layout/crop for one coded buffer with another frame. */
    if (s->ready && memcmp(&s->candidate, geometry, sizeof(*geometry))) s->ready = 0;
    s->candidate = *geometry;
    s->ready |= (int32_t)boundary;
    if (s->ready != (DP_FRAME | DP_CROP | DP_LAYOUT)) return 0;
    s->geometry = s->candidate;
    s->committed = s->pending;
    s->committed_serial = s->serial;
    s->phase = DP_COMMITTED;
    return 1;
}

int dp_stop(DPState *s, uint64_t generation) {
    if (!s || !generation || generation != s->generation) return 0;
    s->phase = DP_STOPPED;
    s->ready = 0;
    return 1;
}

int dp_rebind(DPState *s,uint64_t generation,uint64_t now) {
    if (!dp_tick(s,generation,now)) return 0;
    now=s->last_now;
    if (s->serial==UINT64_MAX || now>UINT64_MAX-DP_TIMEOUT_MS) {
        s->phase=DP_FAILED;s->ready=0;return 0;
    }
    s->serial++;s->phase=DP_WAITING;s->ready=0;s->deadline=now+DP_TIMEOUT_MS;
    memset(&s->candidate,0,sizeof(s->candidate));return 1;
}

int dp_touch(DPState *s, uint64_t generation, uint64_t serial, uint64_t now,
             float x, float y, float *source_x, float *source_y) {
    if (!source_x || !source_y || !dp_tick(s, generation, now) ||
        s->phase != DP_COMMITTED || s->desired != s->committed ||
        serial != s->committed_serial || !finite_float(x) || !finite_float(y) ||
        x < 0 || y < 0 || x >= s->geometry.w || y >= s->geometry.h) return 0;
    /* Only identical active-area/Surface sizes are committed in this version.
     * Native HID range normalization belongs at the separately verified ABI. */
    *source_x = (float)s->geometry.x + x;
    *source_y = (float)s->geometry.y + y;
    return 1;
}
