#define _GNU_SOURCE
#include "display_modules.h"
#include "display_memory.h"
#include "display_stock.h"
#include <string.h>
#if defined(__linux__)
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/stat.h>
#include <sys/sysmacros.h>

static const char *const names[]={0,"libCarPlay.so","libCarPlayCore.so",
    "libCarPlayUtils.so","libtcc.video.call.direct.interface.so",
    "libDirect.Player.Wrapper.so","libCarPlayAndroid.so",
    "libCarPlayCoreUtils.so","libOMX.TCC.VPUDec.so"};
typedef struct {
    unsigned long first,last,offset;
    unsigned major,minor;
    unsigned long long inode;
    int flags;
    char path[512];
} Mapping;
static unsigned u16(const unsigned char *p) {return p[0]|(unsigned)p[1]<<8;}
static uint32_t u32(const unsigned char *p) {
    return (uint32_t)p[0]|(uint32_t)p[1]<<8|(uint32_t)p[2]<<16|(uint32_t)p[3]<<24;
}
static int valid(int p) {return p>=1 && p<=8;}
static int parse(const char *line,Mapping *m) {
    char permissions[5];int n=0;
    if (sscanf(line,"%lx-%lx %4s %lx %x:%x %llu %n",&m->first,&m->last,
               permissions,&m->offset,&m->major,&m->minor,&m->inode,&n)!=7 ||
        n<=0 || !m->first || m->last<=m->first || !m->inode) return 0;
    size_t size=strcspn(line+n,"\r\n");
    if (!size || size>=sizeof(m->path) || line[n]!='/') return 0;
    memcpy(m->path,line+n,size);m->path[size]=0;
    if (strstr(m->path," (deleted)")) return 0;
    m->flags=(permissions[0]=='r'?1:0)|(permissions[1]=='w'?2:0)|(permissions[2]=='x'?4:0);
    return 1;
}
static int same(const Mapping *a,const Mapping *b) {
    return a->inode==b->inode && a->major==b->major && a->minor==b->minor &&
        !strcmp(a->path,b->path);
}
static int find(int profile,Mapping *out) {
    FILE *maps=fopen("/proc/self/maps","r");char line[1024];
    Mapping m;int found=0,bad=0;
    if (!maps) return 0;
    unsigned lines=0;
    while (lines++<4096 && fgets(line,sizeof(line),maps)) {
        if (!strchr(line,'\n')) {bad=1;break;}
        if (!parse(line,&m)) continue;
        const char *tail=strrchr(m.path,'/');
        if (!tail || strcmp(tail+1,names[profile]) || m.offset) continue;
        if (found) {bad=1;break;}
        if (!(m.flags&1)) {bad=1;break;}
        *out=m;found=1;
    }
    if (!feof(maps) && lines>=4096) bad=1;
    fclose(maps);return found && !bad;
}
static int mapped_text(const Mapping *owner,uintptr_t address,size_t size,size_t offset) {
    FILE *maps=fopen("/proc/self/maps","r");char line[1024];Mapping m;
    uintptr_t cursor=address,end=address+size;int ok=0;
    if (!maps || end<address) {if (maps) fclose(maps);return 0;}
    for (unsigned n=0;n<4096 && fgets(line,sizeof(line),maps);n++) {
        if (!parse(line,&m) || m.last<=cursor) continue;
        if (m.first>cursor) break;
        if (m.flags!=5 || !same(owner,&m) ||
            m.offset+(cursor-m.first)!=offset+(cursor-address)) break;
        if (m.last>=end) {ok=1;break;}
        cursor=m.last;
    }
    fclose(maps);return ok;
}
static int stat_matches(const struct stat *s,const Mapping *m) {
    return S_ISREG(s->st_mode) && (unsigned long long)s->st_ino==m->inode &&
        (unsigned)major(s->st_dev)==m->major && (unsigned)minor(s->st_dev)==m->minor &&
        s->st_size>=52 && s->st_size<=16*1024*1024;
}
int dp_module_inspect(int profile,DPModule *out) {
    Mapping m;DPModule result;FILE *file;struct stat before,after;
    unsigned char *raw=0;size_t size,span=0;int ok=0;
    if (!out || !valid(profile) || !find(profile,&m)) return 0;
    file=fopen(m.path,"rb");if (!file) return 0;
    if (fstat(fileno(file),&before) || !stat_matches(&before,&m)) goto done;
    size=(size_t)before.st_size;raw=malloc(size);if (!raw) goto done;
    if (fread(raw,1,size,file)!=size || fgetc(file)!=EOF ||
        fstat(fileno(file),&after) || !stat_matches(&after,&m) ||
        before.st_mtime!=after.st_mtime || before.st_ctime!=after.st_ctime ||
        before.st_size!=after.st_size || !dp_stock_verify(profile,raw,size)) goto done;
    size_t phoff=u32(raw+28);unsigned count=u16(raw+44);
    if (u16(raw+42)!=32 || !count || count>128 || phoff>size || count>(size-phoff)/32) goto done;
    for (unsigned n=0;n<count;n++) {
        const unsigned char *ph=raw+phoff+n*32;
        if (u32(ph)!=1) continue;
        size_t va=u32(ph+8),memory=u32(ph+20),length=u32(ph+16),offset=u32(ph+4);
        if (!memory || va>64*1024*1024 || memory>64*1024*1024-va ||
            length>memory || offset>size || length>size-offset ||
            va+memory>UINTPTR_MAX-m.first) goto done;
        if (span<va+memory) span=va+memory;
        if ((u32(ph+24)&1) && (!length || memory!=length ||
            !mapped_text(&m,m.first+va,length,offset))) goto done;
    }
    if (!span || !dp_stock_validate(profile,raw,size,(const unsigned char *)m.first,span)) goto done;
    memset(&result,0,sizeof(result));result.base=m.first;result.size=span;result.profile=profile;
    memcpy(result.path,m.path,strlen(m.path)+1);*out=result;ok=1;
done:
    free(raw);fclose(file);return ok;
}
void *dp_module_address(const DPModule *m,size_t offset,size_t size,int required) {
    if (!m || !valid(m->profile) || !m->base || !size || required<=0 || (required&~7) ||
        offset>=m->size || size>m->size-offset || m->size>UINTPTR_MAX-m->base ||
        !dp_memory_range(m->base,52,1)) return 0;
    const unsigned char *raw=(const unsigned char *)m->base;
    size_t phoff=u32(raw+28);unsigned count=u16(raw+44);
    if (memcmp(raw,"\177ELF\1\1\1",7) || u16(raw+42)!=32 || count>128 || !count ||
        phoff>m->size || count>(m->size-phoff)/32 ||
        !dp_memory_range(m->base+phoff,count*32,1)) return 0;
    for (unsigned n=0;n<count;n++) {
        const unsigned char *ph=raw+phoff+n*32;
        size_t va=u32(ph+8),length=u32(ph+20);
        if (u32(ph)==1 && offset>=va && offset-va<length && size<=length-(offset-va) &&
            dp_memory_range(m->base+offset,size,required)) return (void *)(m->base+offset);
    }
    return 0;
}
int dp_module_hold(int profile,DPModule *out) {
    DPModule before,after;void *handle;
    if (!out || !dp_module_inspect(profile,&before)) return 0;
    handle=dlopen(before.path,RTLD_NOW|RTLD_LOCAL);if (!handle) return 0;
    if (!dp_module_inspect(profile,&after) || before.base!=after.base ||
        before.size!=after.size || strcmp(before.path,after.path)) {dlclose(handle);return 0;}
    after.handle=handle;*out=after;return 1;
}
void dp_module_close(DPModule *m) {
    if (m) {if (m->handle) dlclose(m->handle);memset(m,0,sizeof(*m));}
}
void *dp_module_symbol(const DPModule *m,const char *name) {
    void *p;
    if (!m || !m->handle || !name || !*name) return 0;
    p=dlsym(m->handle,name);
    uintptr_t address=(uintptr_t)p & ~(uintptr_t)1;
    if (address<m->base || !dp_module_address(m,address-m->base,1,1)) return 0;
    return p;
}
#else
int dp_module_inspect(int p,DPModule *m) {(void)p;(void)m;return 0;}
int dp_module_hold(int p,DPModule *m) {(void)p;(void)m;return 0;}
void dp_module_close(DPModule *m) {if (m) memset(m,0,sizeof(*m));}
void *dp_module_address(const DPModule *m,size_t o,size_t s,int r) {
    (void)m;(void)o;(void)s;(void)r;return 0;
}
void *dp_module_symbol(const DPModule *m,const char *n) {(void)m;(void)n;return 0;}
#endif
