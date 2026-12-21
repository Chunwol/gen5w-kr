/* Authored bounded process-local iAP2 wired 0x5204 LaneGuidance tee. No OEM code.
 * Uses nonblocking AF_UNIX abstract socket \0gen5wkr.aa.tbt with SO_PEERCRED UID check. */
typedef unsigned int u32;
static int call(int nr, int a, int b, int c, int d, int e) {
    register int r0 __asm__("r0")=a, r1 __asm__("r1")=b;
    register int r2 __asm__("r2")=c, r3 __asm__("r3")=d;
    register int r4 __asm__("r4")=e;
    register int r7 __asm__("r7")=nr;
    __asm__ volatile("svc 0" : "+r"(r0) : "r"(r1),"r"(r2),"r"(r3),"r"(r4),"r"(r7) : "memory","cc");
    return r0;
}
static int core_peer(int fd) {
    /* ARM EABI stat64: st_uid at byte 24. Authenticate peer UID against kr.gen5w.core. */
    unsigned char info[104];
    unsigned credentials[3], size=sizeof(credentials);
    if (call(195, (int)"/data/data/kr.gen5w.core", (int)info, 0, 0, 0)) return 0;
    unsigned uid = (unsigned)info[24] | (unsigned)info[25] << 8 |
                   (unsigned)info[26] << 16 | (unsigned)info[27] << 24;
    return !call(295, fd, 1, 17, (int)credentials, (int)&size) &&
           size == sizeof(credentials) && credentials[1] == uid;
}
static void be32(unsigned char *p, u32 n) {
    p[0] = (unsigned char)(n >> 24);
    p[1] = (unsigned char)(n >> 16);
    p[2] = (unsigned char)(n >> 8);
    p[3] = (unsigned char)n;
}
__attribute__((visibility("hidden"))) void iap2_lane_emit(const unsigned char *data, int length) {
    if (!data || length <= 0 || length > 4090) return;
    u32 total = (u32)(length + 6);
    unsigned char address[32]; /* AF_UNIX, abstract namespace */
    address[0] = 1; address[1] = 0; address[2] = 0;
    const char *name = "gen5wkr.aa.tbt";
    unsigned i = 0;
    while (name[i]) { address[i + 3] = (unsigned char)name[i]; i++; }
    unsigned char header[14] = {
        'C', 'P', 'L', '1',
        0, 0, 0, 0,
        0x40, 0x40,
        (unsigned char)((total >> 8) & 0xff), (unsigned char)(total & 0xff),
        0x52, 0x04
    };
    be32(header + 4, total);
    int fd = call(281, 1, 1 | 0x800 | 0x80000, 0, 0, 0);
    if (fd < 0) return;
    if (!call(283, fd, (int)address, (int)(i + 3), 0, 0) && core_peer(fd) &&
        call(289, fd, (int)header, 14, 0x4040, 0) == 14) {
        (void)call(289, fd, (int)data, length, 0x4040, 0);
    }
    (void)call(6, fd, 0, 0, 0, 0);
}
