/* The road the stock navigation engine has matched the car to, read inside com.mnsoft.navi.
 *
 * One call into libExSLNavi.so: Navi::VI::CService::GetVehiclePosition(), the engine's own way to copy its position.
 * It takes the position lock, copies the record and lets go, and the engine calls it from several threads itself.
 * The facts below (offsets, field layout, what the call does) were read from the V039 260902 engine; the code that
 * is run is compared byte for byte first, so any other engine is left alone. Nothing is loaded or created. The one
 * thing the call keeps in the engine is when it saw the position change, for the engine's own smooth display.
 * The idea to ask the engine is from HMG_Phone_Projection_TBT by ch0iiih (AGPL-3.0); none of its code is used. */
#include <stdint.h>
#include <stddef.h>
#include <string.h>
#include "../sha256.h"

#define NP_VALUES 14
#define NP_OK 0
#define NP_NOT_LOADED (-1)
#define NP_OTHER_ENGINE (-2)
#define NP_NOT_READY (-3)
#define NP_NO_ROAD (-4)
#define NP_OVERRUN (-5)

/* Navi::VI::CService::GetVehiclePosition, what it runs of the engine's own position code, and the end of that code's
 * life (CPositionInfo::Finalize), whose order np_running relies on. */
#define NP_GET_POSITION 0x2d775d8u
#define NP_GET_CONSTRUCTOR 0x2451380u
#define NP_LIFECYCLE_INSTANCE 0x463aaa4u
#define NP_POSITION_COMPONENT 0x7200u
#define NP_CODE_BYTES 4364u
static const struct { uint32_t at, size; } np_code[] = {
    {0x2d775d8, 66}, {0x24c518c, 936}, {0x24c42dc, 6}, {0x24c5534, 18}, {0x24c4e1a, 660}, {0x24bb9ac, 236},
    {0x24513dc, 32}, {0x24513a8, 52}, {0x2451430, 36}, {0x24513fc, 50}, {0x2451380, 40}, {0x2d3dc30, 252},
    {0x2d3dd2c, 124}, {0x24c469a, 12}, {0x24c46a6, 12}, {0x24c46b2, 10}, {0x24c478a, 26}, {0x24512d0, 48},
    {0x29920b8, 8}, {0x24b0ef8, 192}, {0x24b0fb8, 648}, {0x24b5124, 900}};
static const char np_code_sha256[] = "7312cfb62e510adc42c3d69aee219a126f1a1546a79a09809b25fb3f9cd6141f";

/* The engine writes 0x123 bytes; the guard behind the record shows whether it ever writes more. */
#define NP_RECORD 0x140
#define NP_GUARD 0x40
#define NP_FILL 0xa5

static uint32_t np_u32(const uint8_t *p) {
    return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24;
}
static uint16_t np_u16(const uint8_t *p) { return (uint16_t)(p[0] | p[1] << 8); }
static uint64_t np_u64(const uint8_t *p) { return (uint64_t)np_u32(p) | (uint64_t)np_u32(p + 4) << 32; }

/* longitude, latitude (1/360000 degree), heading, speed, parcel, link, direction (1 = towards the link's end),
 * place on the link and its length (engine units), position type, overpass, underpass, road type, link type. */
static int np_decode(const uint8_t *r, int64_t out[NP_VALUES]) {
    unsigned i;
    for (i = 0; i < NP_GUARD; i++) if (r[NP_RECORD + i] != NP_FILL) return NP_OVERRUN;
    out[0] = (int32_t)np_u32(r + 4);
    out[1] = (int32_t)np_u32(r + 8);
    out[2] = np_u16(r + 0x0c);
    out[3] = np_u16(r + 0x0e);
    out[4] = (int64_t)np_u64(r + 0x6c);
    out[5] = (int64_t)np_u64(r + 0x74);
    out[6] = r[0x90];
    out[7] = np_u32(r + 0x88);
    out[8] = np_u32(r + 0x84);
    out[9] = r[0x8f];
    out[10] = r[0x81];
    out[11] = r[0x82];
    out[12] = r[0x8c];
    out[13] = r[0x8d];
    return out[4] == -1 || out[5] == -1 ? NP_NO_ROAD : NP_OK;
}

/* CConstructor keeps its component in a list: {vtable, list, not-single}, list {_, next, prev}, node {next, prev,
 * component}. Asking for one that is not there yet would create it, so only an existing single one is asked for. */
static const uint8_t *np_component(const uintptr_t *constructor) {
    const uintptr_t *list, *head, *node;
    if (!constructor || (constructor[2] & 0xffffffffu)) return 0;
    list = (const uintptr_t *)constructor[1];
    if (!list) return 0;
    head = list + 1;
    node = (const uintptr_t *)head[0];
    return node && node != head ? (const uint8_t *)node[2] : 0;
}

/* The component (CPositionInfoManager) exists before its position object works and after it has stopped working, and the
 * getter then runs into a null pointer: the app ends its engine when the unit goes off or the map card drops out, and
 * may start it again in the same process. CPositionInfo sets 0x4a when its thread starts, after everything the getter
 * reads has been made. Finalize takes it back first and then waits for the thread in steps of 100 ms before it frees
 * anything, far longer than one query takes. 0x1b4 is the pointer the getter does not check itself. */
static int np_running(const uint8_t *manager) {
    const uint8_t *info;
    uintptr_t source;
    if (!manager) return 0;
    memcpy(&info, manager + 0xc, sizeof(info));
    if (!info || !info[0x4a]) return 0;
    memcpy(&source, info + 0x1b4, sizeof(source));
    return source != 0;
}

static int np_same_code(uintptr_t base, uint8_t *copy) {
    char hex[65];
    size_t n, used = 0;
    for (n = 0; n < sizeof(np_code) / sizeof(np_code[0]); n++) {
        if (used + np_code[n].size > NP_CODE_BYTES) return 0;
        memcpy(copy + used, (const void *)(base + np_code[n].at), np_code[n].size);
        used += np_code[n].size;
    }
    if (used != NP_CODE_BYTES) return 0;
    sha256(copy, used, hex);
    return !strcmp(hex, np_code_sha256);
}

#ifndef NP_HOST_TEST
#define _GNU_SOURCE
#include <dlfcn.h>
#include <jni.h>
#include "display/display_memory.h"

static uintptr_t np_base;
static int np_refused;

/* Finds the engine only when the app has loaded it already (RTLD_DEFAULT never loads). */
static int np_find_engine(void) {
    static uint8_t copy[NP_CODE_BYTES];
    Dl_info info;
    const char *tail;
    size_t n;
    void *p;
    if (np_refused) return np_refused;
    if (np_base) return NP_OK;
    p = dlsym(RTLD_DEFAULT, "_ZN4Navi2VI8CService18GetVehiclePositionEv");
    if (!p) return NP_NOT_LOADED;
    if (!dladdr(p, &info) || !info.dli_fname || !info.dli_fbase) return np_refused = NP_OTHER_ENGINE;
    tail = strrchr(info.dli_fname, '/');
    tail = tail ? tail + 1 : info.dli_fname;
    if (strcmp(tail, "libExSLNavi.so") || (uintptr_t)p != (uintptr_t)info.dli_fbase + NP_GET_POSITION + 1u)
        return np_refused = NP_OTHER_ENGINE;
    for (n = 0; n < sizeof(np_code) / sizeof(np_code[0]); n++)
        if (!dp_memory_range((uintptr_t)info.dli_fbase + np_code[n].at, np_code[n].size, 5))
            return np_refused = NP_OTHER_ENGINE;
    if (!np_same_code((uintptr_t)info.dli_fbase, copy)) return np_refused = NP_OTHER_ENGINE;
    np_base = (uintptr_t)info.dli_fbase;
    return NP_OK;
}

/* Called by one thread of the navigation process. */
JNIEXPORT jint JNICALL Java_kr_gen5w_portable_NaviPosition_query(JNIEnv *env, jclass type, jlongArray values) {
    union { uint64_t align; uint8_t bytes[NP_RECORD + NP_GUARD]; } record;
    int64_t out[NP_VALUES];
    uintptr_t instance, constructor;
    int status;
    (void)type;
    if (!values || (*env)->GetArrayLength(env, values) != NP_VALUES) return NP_OTHER_ENGINE;
    status = np_find_engine();
    if (status != NP_OK) return status;
    instance = *(uintptr_t *)(np_base + NP_LIFECYCLE_INSTANCE);
    if (!instance) return NP_NOT_READY;
    constructor = ((uintptr_t (*)(uintptr_t, uint32_t))(np_base + NP_GET_CONSTRUCTOR + 1u))(instance, NP_POSITION_COMPONENT);
    memset(record.bytes, NP_FILL, sizeof(record.bytes));
    if (!np_running(np_component((const uintptr_t *)constructor))) return NP_NOT_READY;
    /* CVehiclePosition CService::GetVehiclePosition(): the result's address comes first, the object is not used. */
    ((void (*)(void *, void *))(np_base + NP_GET_POSITION + 1u))(record.bytes, 0);
    status = np_decode(record.bytes, out);
    if (status == NP_OVERRUN) return np_refused = NP_OVERRUN;
    if (status != NP_OK) return status;
    (*env)->SetLongArrayRegion(env, values, 0, NP_VALUES, (const jlong *)out);
    return (*env)->ExceptionCheck(env) ? NP_OTHER_ENGINE : NP_OK;
}
#endif
