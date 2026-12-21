/* Run with host ASan+UBSan. Random bits must never reach an unchecked cast. */
#include "../tools/portable/dalvik/display/display_state.h"
#include <assert.h>
#include <string.h>

static uint32_t rng = 0x583129ab;
static uint32_t random_word(void) {
    rng ^= rng << 13;
    rng ^= rng >> 17;
    rng ^= rng << 5;
    return rng;
}

int main(void) {
    unsigned char header[128];
    DPGeometry out, before;
    memset(&before, 0xa5, sizeof(before));
    for (unsigned k = 0; k < 200000; k++) {
        for (unsigned p = 0; p < sizeof(header); p += 4) {
            uint32_t word = random_word();
            memcpy(header + p, &word, 4);
        }
        out = before;
        int result = dp_parse_config(header, k % 129, &out);
        if (result != 1) assert(!memcmp(&out, &before, sizeof(out)));
        else {
            assert(out.coded_w && out.coded_h && out.w && out.h);
            assert(out.x + out.w <= out.coded_w);
            assert(out.y + out.h <= out.coded_h);
        }
    }
    for (uint64_t epoch = 1; epoch < 10000; epoch++) {
        DPState s = {0};
        DPGeometry r = {1920, 720, 0, 0, 1280, 720};
        float x = -1, y = -1;
        assert(dp_begin(&s, epoch, 1, 0));
        assert(!dp_touch(&s, epoch, 1, 0, 3, 4, &x, &y));
        assert(x == -1 && y == -1);
        assert(!dp_ack(&s, epoch, 1, DP_FRAME, &r, 1));
        assert(!dp_ack(&s, epoch, 1, DP_LAYOUT, &r, 2));
        assert(dp_ack(&s, epoch, 1, DP_CROP, &r, 3));
        assert(dp_touch(&s, epoch, 1, 4, 1279, 719, &x, &y));
        assert(x == 1279 && y == 719);
        assert(dp_desire(&s, epoch, 0, 5));
        int area = -1;
        uint64_t serial = 0;
        assert(dp_next_command(&s, epoch, 5, &area, &serial));
        assert(area == 0 && serial == 2);
        assert(!dp_touch(&s, epoch, 1, 6, 1279, 719, &x, &y));
        assert(dp_stop(&s, epoch));
        assert(!dp_ack(&s, epoch, serial, DP_FRAME, &r, 7));
    }
    return 0;
}
