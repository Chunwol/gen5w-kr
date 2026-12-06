#include "display_stock.h"
#include "../../sha256.h"
#include <string.h>

#define MAX_FILE ((size_t)16 * 1024 * 1024)
#define MAX_IMAGE ((size_t)64 * 1024 * 1024)

static const char *const identities[] = {
    0,
    "303d13c830308b207406bf5be11dc1042995e9a63549f7865b5027b531998854",
    "3924bfb709e7c84a72b196a17b470edc3e5920de5e41cd699a8a289952af1585",
    "8bbb98a853748654e802a473bce5e79fd9bd9d04f26270262c2c8edca6545787",
    "f5bcd944eeb2141fa69905a31a0e4e8ccf4608baf7b67905ff0b8483a4f8e3dd",
    "12b6ce1c7d0ad395c0ba0e60a3221e76ee220dc42aec8a552809e2d365edea42",
    "c5e099dcec35557c06051a610fc35b4a0ce1c87fa921bc5519fa7c7f4c5dc34e",
    "94d62db87d9e5dbf2214a99a4a9518329a983732b1931f629474921defc12283",
    "cc9f61055c8170e7f563d84a2e8ca367f2a6497ddd4b8bef6a7d73bbd5ce6678"
};

static uint32_t u32(const unsigned char *p) {
    return (uint32_t)p[0] | (uint32_t)p[1] << 8 |
           (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}

static unsigned u16(const unsigned char *p) { return p[0] | (unsigned)p[1] << 8; }

static int range(size_t start, size_t count, size_t end) {
    return start <= end && count <= end - start;
}

int dp_stock_verify(int profile, const unsigned char *file, size_t size) {
    char digest[65];
    if (!file || size < 52 || size > MAX_FILE || profile < 1 ||
        (size_t)profile >= sizeof(identities) / sizeof(identities[0])) return 0;
    if (memcmp(file, "\177ELF\1\1\1", 7) || u16(file + 16) != 3 ||
        u16(file + 18) != 40 || u32(file + 20) != 1) return 0;
    sha256(file, size, digest);
    return !memcmp(digest, identities[profile], 65);
}

int dp_stock_validate(int profile, const unsigned char *file, size_t size,
                      const unsigned char *image, size_t image_size) {
    size_t phoff;
    unsigned count, seen = 0;
    if (!image || image_size > MAX_IMAGE || !dp_stock_verify(profile, file, size)) return 0;
    phoff = u32(file + 28);
    count = u16(file + 44);
    if (u16(file + 42) != 32 || !count || count > 128 ||
        !range(phoff, (size_t)count * 32, size)) return 0;
    for (unsigned n = 0; n < count; n++) {
        const unsigned char *ph = file + phoff + n * 32;
        size_t offset = u32(ph + 4), va = u32(ph + 8);
        size_t length = u32(ph + 16), memory = u32(ph + 20);
        if (u32(ph) != 1 || !(u32(ph + 24) & 1)) continue;
        if (!(u32(ph + 24) & 4) || !length || memory < length ||
            !range(offset, length, size) || !range(va, memory, image_size)) return 0;
        if (memcmp(image + va, file + offset, length)) return 0;
        for (size_t i = length; i < memory; i++) if (image[va + i]) return 0;
        seen++;
    }
    return seen != 0;
}
