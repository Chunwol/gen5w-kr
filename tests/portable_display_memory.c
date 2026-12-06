#define _GNU_SOURCE
#include "../tools/portable/dalvik/display/display_memory.h"
#include <assert.h>
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <sys/wait.h>
#include <unistd.h>

static void cannot_write(unsigned char *address) {
    pid_t child=fork();assert(child>=0);
    if(!child) {
        struct rlimit no_core={0,0};setrlimit(RLIMIT_CORE,&no_core);
        *(volatile unsigned char*)address=0x66;
        _exit(9);
    }
    int status=0;assert(waitpid(child,&status,0)==child);
    assert(WIFSIGNALED(status));
    assert(WTERMSIG(status)==SIGSEGV||WTERMSIG(status)==SIGBUS);
}

int main(void) {
    long page=sysconf(_SC_PAGESIZE);assert(page>=4096);
    unsigned char *memory=mmap(NULL,(size_t)page*3,PROT_READ|PROT_WRITE,
                                MAP_PRIVATE|MAP_ANONYMOUS,-1,0);
    assert(memory!=MAP_FAILED);memset(memory,0x42,(size_t)page*3);
    assert(!mprotect(memory,(size_t)page,PROT_READ|PROT_EXEC));
    assert(!mprotect(memory+page,(size_t)page,PROT_READ));
    DPWrite writes[3];DPMemoryRange allowed[3];memset(writes,0,sizeof(writes));
    for(int i=0;i<3;i++) {
        writes[i].address=(uintptr_t)memory+(i ? (uintptr_t)page : 0)+0x100+(uintptr_t)i*32;
        writes[i].code=i==0;writes[i].size=i==0 ? 8 : 4;
        memset(writes[i].expected,0x42,8);memset(writes[i].replacement,0x87,8);
        allowed[i].begin=writes[i].address;allowed[i].end=writes[i].address+writes[i].size;
    }
    assert(dp_memory_range((uintptr_t)memory,8,1|4));
    assert(!dp_memory_range((uintptr_t)memory,8,2));
    assert(!dp_memory_install(writes,3,0,allowed,3));
    assert(!dp_memory_install(writes,3,1,allowed,1)); /* namespace excludes two writes */
    for(int i=0;i<3;i++)assert(!memcmp((void*)writes[i].address,writes[i].expected,writes[i].size));
    assert(dp_memory_install(writes,3,1,allowed,3)==1);
    for(int i=0;i<3;i++)assert(!memcmp((void*)writes[i].address,writes[i].replacement,writes[i].size));
    assert(dp_memory_range((uintptr_t)memory,8,1|4));
    assert(!dp_memory_range((uintptr_t)memory,8,2));
    assert(dp_memory_range((uintptr_t)(memory+page),8,1));
    assert(!dp_memory_range((uintptr_t)(memory+page),8,2));
    /* Independently prove actual kernel protection, not just our maps parser. */
    cannot_write(memory);cannot_write(memory+page);
    memory[page*2]=0x61;assert(memory[page*2]==0x61);
    assert(dp_memory_range((uintptr_t)(memory+page*2),8,1|2));
    assert(!dp_memory_range(0,8,1));
    assert(!dp_memory_range(UINTPTR_MAX-3,8,1));
    assert(!dp_memory_range((uintptr_t)memory,0,1));
    assert(!dp_memory_range((uintptr_t)memory,8,0));
    /* Real kernel EACCES, not a mocked mprotect error: shared O_RDONLY map. */
    char name[]="/tmp/gen5w-memory-ro-XXXXXX";
    int fd=mkstemp(name);assert(fd>=0);
    assert(!ftruncate(fd,page));
    unsigned char fill[512];memset(fill,0x42,sizeof(fill));
    assert(write(fd,fill,sizeof(fill))==(ssize_t)sizeof(fill));close(fd);
    fd=open(name,O_RDONLY);assert(fd>=0);assert(!unlink(name));
    unsigned char *readonly=mmap(NULL,(size_t)page,PROT_READ,MAP_SHARED,fd,0);
    assert(readonly!=MAP_FAILED);close(fd);
    DPWrite denied={0};denied.address=(uintptr_t)readonly+0x100;denied.size=4;
    memset(denied.expected,0x42,8);memset(denied.replacement,0x87,8);
    DPMemoryRange one={denied.address,denied.address+4};
    assert(dp_memory_install(&denied,1,1,&one,1)==0);
    assert(!memcmp((void*)denied.address,denied.expected,4));
    assert(!dp_memory_range((uintptr_t)readonly,8,2));
    assert(!munmap(readonly,(size_t)page));assert(!munmap(memory,(size_t)page*3));
    puts("PASS real OS install: scoped mmap bytes, restored RX/RO enforced by kernel, writable neighbor, denied shared-map rollback");
    return 0;
}
