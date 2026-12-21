#if defined(__arm__) && defined(__linux__)
#define _GNU_SOURCE
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

typedef void *(*GetVideoSinkFn)(JNIEnv *, jobject);
typedef int (*QueueOutgoingFn)(void *, uint8_t, void *, uint32_t);
typedef int (*MediaRouteFn)(void *, uint8_t, uint16_t, const void *);

static pthread_mutex_t aa_lock = PTHREAD_MUTEX_INITIALIZER;
static int aa_state; /* 0=uninitialized, 1=ready, -1=failed */
static void *aa_handle;
static GetVideoSinkFn get_video_sink_fn;
static QueueOutgoingFn queue_outgoing_fn;
static MediaRouteFn orig_route_fn;
static volatile uint32_t aa_ack_count;

static int aa_video_route_hook(void *self, uint8_t channel, uint16_t msg_type, const void *io_buf) {
    if (msg_type == 0x800au || msg_type == 0x8012u) {
        __atomic_add_fetch(&aa_ack_count, 1u, __ATOMIC_RELEASE);
    }
    return orig_route_fn ? orig_route_fn(self, channel, msg_type, io_buf) : -253;
}

static int receiver_loaded_in_maps(void) {
    FILE *file = fopen("/proc/self/maps", "r");
    char line[512];
    int found = 0;
    if (!file) return 0;
    for (unsigned i = 0; i < 4096 && fgets(line, sizeof(line), file); i++) {
        if (strstr(line, "libautoreceiver_infobank.so")) {
            found = 1;
            break;
        }
    }
    fclose(file);
    return found;
}

static int install_vtable_hook(uintptr_t *slot, uintptr_t expected, uintptr_t replacement) {
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size < 4096 || page_size > 65536 || (page_size & (page_size - 1))) return 0;
    uintptr_t addr = (uintptr_t)slot;
    uintptr_t page = addr & ~(uintptr_t)(page_size - 1);
    size_t span = (addr + sizeof(uintptr_t) > page + (size_t)page_size)
                      ? (size_t)page_size * 2u
                      : (size_t)page_size;
    if (*slot == replacement) return 1;
    if (*slot != expected) return 0;
    if (mprotect((void *)page, span, PROT_READ | PROT_WRITE) != 0) return 0;
    __atomic_store_n(slot, replacement, __ATOMIC_RELEASE);
    __sync_synchronize();
    (void)mprotect((void *)page, span, PROT_READ);
    return *slot == replacement;
}

static int ensure_aa_ready(void) {
    int current = __atomic_load_n(&aa_state, __ATOMIC_ACQUIRE);
    if (current != 0) return current == 1;

    pthread_mutex_lock(&aa_lock);
    current = aa_state;
    if (current != 0) {
        pthread_mutex_unlock(&aa_lock);
        return current == 1;
    }
    if (!receiver_loaded_in_maps()) {
        pthread_mutex_unlock(&aa_lock);
        return 0;
    }
    aa_handle = dlopen("/system/lib/libautoreceiver_infobank.so", RTLD_LAZY | RTLD_LOCAL);
    if (!aa_handle) aa_handle = dlopen("libautoreceiver_infobank.so", RTLD_LAZY | RTLD_LOCAL);
    if (!aa_handle) {
        aa_state = -1;
        pthread_mutex_unlock(&aa_lock);
        return 0;
    }
    *(void **)(&get_video_sink_fn) = dlsym(aa_handle, "_Z12getVideoSinkP7_JNIEnvP8_jobject");
    *(void **)(&queue_outgoing_fn) = dlsym(aa_handle, "_ZN13MessageRouter13queueOutgoingEhPvj");
    *(void **)(&orig_route_fn) = dlsym(aa_handle, "_ZN13MediaSinkBase12routeMessageEhtRK10shared_ptrI8IoBufferE");
    uintptr_t *vtable = (uintptr_t *)dlsym(aa_handle, "_ZTV9VideoSink");
    if (!get_video_sink_fn || !queue_outgoing_fn || !orig_route_fn || !vtable ||
        !install_vtable_hook(vtable + 7, (uintptr_t)orig_route_fn, (uintptr_t)aa_video_route_hook)) {
        aa_state = -1;
        pthread_mutex_unlock(&aa_lock);
        return 0;
    }
    __atomic_store_n(&aa_state, 1, __ATOMIC_RELEASE);
    pthread_mutex_unlock(&aa_lock);
    return 1;
}

static size_t put_varint(uint8_t *dst, uint32_t value) {
    size_t n = 0;
    while (value >= 0x80u) {
        dst[n++] = (uint8_t)((value & 0x7fu) | 0x80u);
        value >>= 7;
    }
    dst[n++] = (uint8_t)value;
    return n;
}

static size_t put_uint_field(uint8_t *dst, uint8_t tag, uint32_t value) {
    dst[0] = tag;
    return 1u + put_varint(dst + 1, value);
}

static size_t encode_insets(uint8_t *dst, uint32_t right_inset) {
    size_t n = 0;
    n += put_uint_field(dst + n, 0x08u, 0u);
    n += put_uint_field(dst + n, 0x10u, 0u);
    n += put_uint_field(dst + n, 0x18u, 0u);
    n += put_uint_field(dst + n, 0x20u, right_inset);
    return n;
}

static size_t encode_ui_config_packet(uint8_t *wire, uint32_t margin_w, uint32_t margin_h, uint32_t right_inset) {
    uint8_t margins[16];
    uint8_t insets[32];
    uint8_t uiconfig[96];

    size_t mlen = 0;
    mlen += put_uint_field(margins + mlen, 0x08u, margin_w);
    mlen += put_uint_field(margins + mlen, 0x10u, margin_h);

    size_t ilen = encode_insets(insets, right_inset);

    size_t ulen = 0;
    uiconfig[ulen++] = 0x0au;
    ulen += put_varint(uiconfig + ulen, (uint32_t)mlen);
    memcpy(uiconfig + ulen, margins, mlen);
    ulen += mlen;

    uiconfig[ulen++] = 0x12u;
    ulen += put_varint(uiconfig + ulen, (uint32_t)ilen);
    memcpy(uiconfig + ulen, insets, ilen);
    ulen += ilen;

    uiconfig[ulen++] = 0x1au;
    ulen += put_varint(uiconfig + ulen, (uint32_t)ilen);
    memcpy(uiconfig + ulen, insets, ilen);
    ulen += ilen;

    size_t wlen = 0;
    wire[wlen++] = 0x80u;
    wire[wlen++] = 0x09u;
    wire[wlen++] = 0x0au;
    wlen += put_varint(wire + wlen, (uint32_t)ulen);
    memcpy(wire + wlen, uiconfig, ulen);
    wlen += ulen;
    return wlen;
}

JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_aaNativeReady(JNIEnv *env, jclass type) {
    (void)env;
    (void)type;
    return ensure_aa_ready() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL Java_kr_gen5w_portable_DisplayNative_aaUiAckCount(JNIEnv *env, jclass type) {
    (void)env;
    (void)type;
    return (jint)__atomic_load_n(&aa_ack_count, __ATOMIC_ACQUIRE);
}

JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_aaSendUiConfig(
    JNIEnv *env, jclass type, jobject video_sink, jint margin_w, jint margin_h, jint right_inset) {
    (void)type;
    if (!video_sink || margin_w < 0 || margin_w > 4096 || margin_h < 0 || margin_h > 4096 ||
        right_inset < 0 || right_inset > 4096) {
        return JNI_FALSE;
    }
    if (!ensure_aa_ready()) return JNI_FALSE;
    void *vs = get_video_sink_fn(env, video_sink);
    if (!vs) return JNI_FALSE;
    uint8_t opened = *((uint8_t *)vs + 4);
    uint8_t channel = *((uint8_t *)vs + 5);
    void *router = *(void **)((char *)vs + 8);
    if (!opened || !router) return JNI_FALSE;

    uint8_t packet[128];
    size_t plen = encode_ui_config_packet(packet, (uint32_t)margin_w, (uint32_t)margin_h, (uint32_t)right_inset);
    if (plen < 2 || plen > sizeof(packet)) return JNI_FALSE;
    queue_outgoing_fn(router, channel, packet, (uint32_t)plen);
    return JNI_TRUE;
}
#endif
