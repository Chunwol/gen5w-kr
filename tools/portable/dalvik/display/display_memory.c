#include "display_memory.h"
#if defined(__linux__)
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

typedef struct {
    const DPMemoryRange *allowed;
    unsigned count;
    size_t page_size;
} Memory;

static int valid_range(uintptr_t address,size_t size) {
    return address && size && size<=UINTPTR_MAX-address;
}

static int protection(const char *p) {
    return (p[0]=='r' ? 1 : 0) | (p[1]=='w' ? 2 : 0) | (p[2]=='x' ? 4 : 0);
}

int dp_memory_range(uintptr_t address,size_t size,int required) {
    FILE *file;
    char line[768],permissions[5];
    uintptr_t cursor,end;
    int result=0;
    if (!valid_range(address,size) || required<=0 || (required&~7)) return 0;
    file=fopen("/proc/self/maps","r");
    if (!file) return 0;
    cursor=address;end=address+size;
    for (unsigned lines=0;lines<4096 && fgets(line,sizeof(line),file);lines++) {
        unsigned long first,last;
        if (sscanf(line,"%lx-%lx %4s",&first,&last,permissions)!=3) continue;
        if ((uintptr_t)last<=cursor) continue;
        if ((uintptr_t)first>cursor) break;
        if ((protection(permissions)&required)!=required) break;
        if ((uintptr_t)last>=end) {result=1;break;}
        cursor=(uintptr_t)last;
    }
    fclose(file);
    return result;
}

static int allowed(const Memory *m,uintptr_t address,size_t size) {
    if (!valid_range(address,size)) return 0;
    for (unsigned i=0;i<m->count;i++)
        if (address>=m->allowed[i].begin && address<m->allowed[i].end &&
            size<=m->allowed[i].end-address) return 1;
    return 0;
}

static int page_allowed(const Memory *m,uintptr_t page) {
    if (page&(m->page_size-1)) return 0;
    for (unsigned i=0;i<m->count;i++)
        if (m->allowed[i].begin>=page && m->allowed[i].begin-page<m->page_size) return 1;
    return 0;
}

static int query(void *context,uintptr_t page,int *out) {
    Memory *m=context;
    FILE *file;
    char line[768],permissions[5];
    int result=0;
    if (!out || !valid_range(page,m->page_size) || !page_allowed(m,page)) return 0;
    file=fopen("/proc/self/maps","r");
    if (!file) return 0;
    for (unsigned lines=0;lines<4096 && fgets(line,sizeof(line),file);lines++) {
        unsigned long first,last;
        if (sscanf(line,"%lx-%lx %4s",&first,&last,permissions)!=3) continue;
        if ((uintptr_t)first<=page && (uintptr_t)last>=page+m->page_size) {
            *out=protection(permissions);result=1;break;
        }
    }
    fclose(file);
    return result;
}

static int read_memory(void *context,uintptr_t address,unsigned char *out,size_t size) {
    Memory *m=context;
    if (!out || !allowed(m,address,size) || !dp_memory_range(address,size,1)) return 0;
    memcpy(out,(const void *)address,size);
    return 1;
}

static int write_memory(void *context,uintptr_t address,const unsigned char *data,size_t size) {
    Memory *m=context;
    if (!data || !allowed(m,address,size) || !dp_memory_range(address,size,1|2)) return 0;
    memcpy((void *)address,data,size);
    return 1;
}

static int protect(void *context,uintptr_t page,int flags) {
    Memory *m=context;
    if ((flags&~7) || !page_allowed(m,page)) return 0;
    return mprotect((void *)page,m->page_size,flags)==0;
}

static int flush(void *context,uintptr_t address,size_t size) {
    Memory *m=context;
    if (!allowed(m,address,size)) return 0;
#if defined(__ANDROID__) && defined(__arm__)
    /* Verified export of the V039 libc. Kernel handles ARM I/D cache sync. */
    extern int cacheflush(long start,long end,long flags);
    return cacheflush((long)address,(long)(address+size),0)==0;
#else
    __builtin___clear_cache((char *)address,(char *)(address+size));
    return 1;
#endif
}

int dp_memory_install(const DPWrite *writes,unsigned count,int quiescent,
                       const DPMemoryRange *ranges,unsigned nranges) {
    Memory m;
    long page_size;
    if (!writes || !count || count>DP_INSTALL_LIMIT || quiescent!=1 ||
        !ranges || !nranges || nranges>DP_INSTALL_LIMIT) return 0;
    page_size=sysconf(_SC_PAGESIZE);
    if (page_size<4096 || page_size>65536 || (page_size&(page_size-1))) return 0;
    m.allowed=ranges;m.count=nranges;m.page_size=(size_t)page_size;
    for (unsigned i=0;i<nranges;i++)
        if (!ranges[i].begin || ranges[i].end<=ranges[i].begin) return 0;
    for (unsigned i=0;i<count;i++) if (!allowed(&m,writes[i].address,writes[i].size)) return 0;
    DPInstallOps ops={&m,(size_t)page_size,read_memory,query,protect,write_memory,flush};
    return dp_install(&ops,writes,count,quiescent);
}
#else
int dp_memory_range(uintptr_t address,size_t size,int required) {
    (void)address;(void)size;(void)required;return 0;
}
int dp_memory_install(const DPWrite *w,unsigned n,int q,const DPMemoryRange *a,unsigned na) {
    (void)w;(void)n;(void)q;(void)a;(void)na;return 0;
}
#endif
