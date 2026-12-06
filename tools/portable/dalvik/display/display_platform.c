#define _GNU_SOURCE
#include "display_platform.h"
#include "display_memory.h"
#include <string.h>
#if defined(__linux__)
#include <dlfcn.h>
static int known(const Dl_info *info,int logger) {
    if (!info->dli_fname || !info->dli_fbase) return 0;
    const char *name=strrchr(info->dli_fname,'/');name=name?name+1:info->dli_fname;
    return logger?(!strcmp(name,"libcutils.so") || !strcmp(name,"liblog.so")):!strcmp(name,"libc.so");
}
static int executable(uintptr_t address) {
    return address && address<=UINT32_MAX && dp_memory_range(address&~(uintptr_t)1,4,5) &&
        !dp_memory_range(address&~(uintptr_t)1,4,2);
}
int dp_platform_bind(const DPModule *renderer,uint32_t out[3]) {
    Dl_info actual,paired;uint32_t values[3];void *handles[2]={0,0};int ok=0;
    if (!renderer || renderer->profile!=4 || !renderer->handle || !out) return 0;
    const uint32_t *copy=dp_module_address(renderer,0xcf2c,4,1);
    const uint32_t *print=dp_module_address(renderer,0xce64,4,1);
    if (!copy || !print) return 0;
    uintptr_t words[2]={*copy,*print};const char *names[2]={"memcpy","__android_log_print"};
    for (unsigned n=0;n<2;n++) {
        memset(&actual,0,sizeof(actual));
        if (!executable(words[n]) || !dladdr((void *)words[n],&actual) || !known(&actual,n==1)) goto done;
        handles[n]=dlopen(actual.dli_fname,RTLD_NOW|RTLD_LOCAL);
        if (!handles[n] || (uintptr_t)dlsym(handles[n],names[n])!=words[n]) goto done;
        values[n]=(uint32_t)words[n];
        if (n==1) {
            uintptr_t vprint=(uintptr_t)dlsym(handles[n],"__android_log_vprint");
            memset(&paired,0,sizeof(paired));
            if (!executable(vprint) || !dladdr((void *)vprint,&paired) ||
                paired.dli_fbase!=actual.dli_fbase || !known(&paired,1)) goto done;
            values[2]=(uint32_t)vprint;
        }
    }
    memcpy(out,values,sizeof(values));ok=1;
done:
    for (unsigned n=0;n<2;n++) if (handles[n]) dlclose(handles[n]);
    return ok;
}
#else
int dp_platform_bind(const DPModule *m,uint32_t out[3]) {(void)m;(void)out;return 0;}
#endif
