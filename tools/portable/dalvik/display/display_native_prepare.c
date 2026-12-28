#define _GNU_SOURCE
#include "display_native_prepare.h"
#include "display_bind.h"
#include "display_memory.h"
#include <string.h>
#if defined(__linux__)
#include <sys/mman.h>
#include <unistd.h>

static int last_native_reason;
int dp_native_prepare_reason(void) {return last_native_reason;}
static void *resolve_cf(void *m,const char *name) {return dp_module_symbol(m,name);}
static int flush(uintptr_t begin,size_t size) {
#if defined(__ANDROID__) && defined(__arm__)
    extern int cacheflush(long,long,long);
    return cacheflush((long)begin,(long)(begin+size),0)==0;
#else
    __builtin___clear_cache((char *)begin,(char *)(begin+size));return 1;
#endif
}
int dp_native_prepare(DPNativePrepared *out,const uint32_t targets[DP_HOOK_COUNT],
                       const uint32_t system_exports[3],int quiescent) {
    DPNativePrepared p;DPImage images[8];DPPreparePlan plan;
    DPMemoryRange ranges[DP_HOOK_COUNT];uint32_t expected[7];
    int installed=0;long page;
    last_native_reason=0;
    if (!out || !targets || !system_exports) {last_native_reason=109;return 0;}
    if (out->status==-1) return -1;
    if (out->status==1)
        return !memcmp(out->targets,targets,sizeof(out->targets))?1:-1;
    if (out->status || quiescent!=1) {last_native_reason=109;return 0;}
    for (unsigned n=0;n<DP_HOOK_COUNT;n++)
        if (!(targets[n]&1) || !dp_memory_range(targets[n]&~(uintptr_t)1,4,5)) {last_native_reason=109;return 0;}
    for (unsigned n=0;n<3;n++)
        if (!system_exports[n] || !dp_memory_range(system_exports[n]&~(uintptr_t)1,4,5)) {last_native_reason=109;return 0;}
    memset(&p,0,sizeof(p));
    for (unsigned n=0;n<8;n++) {
        if (!dp_module_hold((int)n+1,p.modules+n) || p.modules[n].base>UINT32_MAX) {last_native_reason=101+(int)n;goto done;}
        images[n].base=(uint32_t)p.modules[n].base;
        images[n].bytes=(const unsigned char *)p.modules[n].base;images[n].size=p.modules[n].size;
    }
    if (!dp_cf_bind(&p.cf,p.modules+6,resolve_cf)) {last_native_reason=110;goto done;}
    p.send_command=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+1,"AirPlayReceiverSessionSendCommand");
    p.touch=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+5,
        "_Z36TccCarPlayNativeMethod_OnTouchScreenP7_JNIEnvP8_jobjectffh");
    p.socket_read=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+6,"NetSocket_ReadInternal");
    if (!p.send_command || !p.touch || !p.socket_read ||
        (uintptr_t)dp_module_symbol(p.modules+3,"_ZN10RendererIf10SkipRenderEP30TCC_PLATFORM_PRIVATE_PMEM_INFO")!=
            p.modules[3].base+0x703d ||
        (uintptr_t)dp_module_symbol(p.modules+3,"_ZN10RendererIf9SetConfigE16RENDER_INDEXTYPEPv")!=
            p.modules[3].base+0x7451) {last_native_reason=111;goto done;}
    expected[0]=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+1,"AirPlayReceiverServerSetDelegate");
    expected[1]=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+1,"AirPlayReceiverSessionSetDelegate");
    expected[2]=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+2,"ScreenStreamSetWidthHeight");
    expected[3]=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+2,"ScreenStreamProcessData");
    expected[4]=system_exports[0];
    expected[5]=(uint32_t)(uintptr_t)dp_module_symbol(p.modules+7,"vdec_disp_pic_info");
    expected[6]=system_exports[1];
    page=sysconf(_SC_PAGESIZE);
    if (page<4096 || page>65536 || (page&(page-1))) {last_native_reason=112;goto done;}
    p.trampoline_size=(size_t)page;
    p.trampolines=mmap(0,p.trampoline_size,PROT_READ|PROT_WRITE,MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
    if (p.trampolines==MAP_FAILED) {p.trampolines=0;last_native_reason=112;goto done;}
    if ((uintptr_t)p.trampolines>UINT32_MAX ||
        !dp_prepare_plan(images,targets,expected,(uint32_t)(uintptr_t)p.trampolines,&plan)) {last_native_reason=112;goto done;}
    memcpy(p.trampolines,plan.trampolines,sizeof(plan.trampolines));
    if (!flush((uintptr_t)p.trampolines,sizeof(plan.trampolines)) ||
        mprotect(p.trampolines,p.trampoline_size,PROT_READ|PROT_EXEC) ||
        !dp_memory_range((uintptr_t)p.trampolines,p.trampoline_size,5) ||
        dp_memory_range((uintptr_t)p.trampolines,p.trampoline_size,2)) {last_native_reason=113;goto done;}
    for (unsigned n=0;n<DP_HOOK_COUNT;n++) {
        unsigned module=n<2?0:(n<4 || n==DP_SETUP_ENTRY || n>=DP_TEARDOWN_ENTRY?1:3);
        DPWrite *w=plan.writes+n;
        if (!dp_module_address(p.modules+module,w->address-p.modules[module].base,
                                w->size,w->code?5:1)) {last_native_reason=114;goto done;}
        ranges[n].begin=w->address;ranges[n].end=w->address+w->size;
    }
    memcpy(p.originals,plan.originals,sizeof(p.originals));
    memcpy(p.targets,targets,sizeof(p.targets));
    memcpy(p.system_exports,system_exports,sizeof(p.system_exports));
    /* Publish forwarders before the first write. The owner proves no target
     * executes yet; this ordering also prevents an uninitialized callback. */
    p.status=2;*out=p;
    installed=dp_memory_install(plan.writes,DP_HOOK_COUNT,quiescent,ranges,DP_HOOK_COUNT);
    if (installed) {out->status=installed;return installed;}
    last_native_reason=115;
    memset(out,0,sizeof(*out));
done:
    if (p.trampolines) munmap(p.trampolines,p.trampoline_size);
    for (unsigned n=0;n<8;n++) dp_module_close(p.modules+n);
    return 0;
}
#else
int dp_native_prepare(DPNativePrepared *p,const uint32_t *t,const uint32_t *s,int q) {
    (void)p;(void)t;(void)s;(void)q;return 0;
}
int dp_native_prepare_reason(void) {return 0;}
#endif
