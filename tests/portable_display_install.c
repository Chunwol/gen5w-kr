/* No live process writes. Simulate readable pages and inspect actual bytes. */
#include "../tools/portable/dalvik/display/display_install.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

typedef struct {
    unsigned char bytes[12288];
    int permissions[3];
    int operation,fail_at,failed,writes,protects,flushes,poison_rollback;
} Memory;

static int fault(Memory *m) {
    int fail=m->operation++==m->fail_at;
    if(fail)m->failed=1;
    return fail;
}
static int page(uintptr_t address) {return (int)((address-0x1000)/4096);}
static int valid(uintptr_t address,size_t count) {
    return address>=0x1000&&address<=0x4000&&count<=0x4000-address;
}
static int read_memory(void *ctx,uintptr_t address,unsigned char *out,size_t count) {
    Memory *m=ctx;
    if(fault(m)||!valid(address,count))return 0;
    assert(m->permissions[page(address)]&1);
    memcpy(out,m->bytes+address-0x1000,count);return 1;
}
static int query(void *ctx,uintptr_t address,int *out) {
    Memory *m=ctx;if(fault(m)||address<0x1000||address>=0x4000)return 0;
    assert(!(address&4095));*out=m->permissions[page(address)];return 1;
}
static int protect(void *ctx,uintptr_t address,int flags) {
    Memory *m=ctx;int fail=fault(m);assert(!(address&4095));
    m->permissions[page(address)]=flags;m->protects++;
    return !fail; /* A failed operation may nevertheless change permissions. */
}
static int write_memory(void *ctx,uintptr_t address,const unsigned char *data,size_t count) {
    Memory *m=ctx;int fail=fault(m);assert(valid(address,count));
    assert(m->permissions[page(address)]&2);m->writes++;
    if(m->failed&&m->poison_rollback)return 0;
    memcpy(m->bytes+address-0x1000,data,fail ? count/2 : count);
    return !fail;
}
static int flush(void *ctx,uintptr_t address,size_t count) {
    Memory *m=ctx;assert(valid(address,count));m->flushes++;return !fault(m);
}
static void initialize(Memory *m) {
    memset(m,0,sizeof(*m));memset(m->bytes,0x42,sizeof(m->bytes));
    m->permissions[0]=5;m->permissions[1]=1;m->permissions[2]=3;m->fail_at=-1;
}
static DPInstallOps ops(Memory *m) {
    DPInstallOps o={m,4096,read_memory,query,protect,write_memory,flush};return o;
}
static void patches(DPWrite p[4]) {
    memset(p,0,sizeof(DPWrite)*4);
    for(int i=0;i<4;i++) {
        p[i].address=i==0 ? 0x1100 : i==1 ? 0x2100 : i==2 ? 0x2200 : 0x3100;
        p[i].size=i==0 ? 8 : 4;p[i].code=i==0;
        memset(p[i].expected,0x42,8);memset(p[i].replacement,0x87,8);
    }
}
static void original(const Memory *m) {
    for(unsigned i=0;i<sizeof(m->bytes);i++)assert(m->bytes[i]==0x42);
    assert(m->permissions[0]==5&&m->permissions[1]==1&&m->permissions[2]==3);
}

int main(void) {
    Memory m;DPWrite p[4];initialize(&m);patches(p);
    DPInstallOps o=ops(&m);
    assert(dp_install(&o,p,4,1)==1);
    int operations=m.operation;
    for(int i=0;i<4;i++)assert(!memcmp(m.bytes+p[i].address-0x1000,p[i].replacement,p[i].size));
    assert(m.permissions[0]==5&&m.permissions[1]==1&&m.permissions[2]==3);
    assert(m.writes==4&&m.flushes==1);
    /* Every one-shot fault, including partial write and permission change,
     * must return a proved original state, not a half-installed "success". */
    for(int fail=0;fail<operations;fail++) {
        initialize(&m);m.fail_at=fail;o=ops(&m);
        int result=dp_install(&o,p,4,1);
        assert(result==0);original(&m);
    }
    initialize(&m);o=ops(&m);assert(!dp_install(&o,p,4,0));
    assert(!m.operation);original(&m);
    for(int mode=0;mode<6;mode++) {
        initialize(&m);o=ops(&m);patches(p);
        if(mode==0)p[1].address=p[0].address;
        if(mode==1)p[0].address++;
        if(mode==2)p[1].size=8;
        if(mode==3)p[0].code=2;
        if(mode==4)o.page_size=1234;
        if(mode==5)p[0].expected[0]=0x41;
        assert(!dp_install(&o,p,4,1));original(&m);assert(!m.writes&&!m.protects);
    }
    /* Persistent rollback failure must be explicit UNSAFE, never safe fallback. */
    int unsafe=0;
    for(int fail=0;fail<operations;fail++) {
        initialize(&m);o=ops(&m);patches(p);m.fail_at=fail;m.poison_rollback=1;
        int result=dp_install(&o,p,4,1);
        if(result==-1)unsafe++;
        else {assert(result==0);original(&m);}
    }
    assert(unsafe>0);
    DPWrite many[17];
    for(int i=0;i<17;i++) {
        memset(&many[i],0,sizeof(many[i]));
        many[i].code=i<6;
        many[i].size=i<6 ? 8 : 4;
        many[i].address=i<6 ? 0x1100+(uintptr_t)i*32 : 0x2100+(uintptr_t)(i-6)*4;
        memset(many[i].expected,0x42,8);memset(many[i].replacement,0x87,8);
    }
    initialize(&m);o=ops(&m);assert(dp_install(&o,many,13,1)==1);
    int many_operations=m.operation;
    for(int fail=0;fail<many_operations;fail++) {
        initialize(&m);o=ops(&m);m.fail_at=fail;
        assert(dp_install(&o,many,13,1)==0);original(&m);
    }
    initialize(&m);o=ops(&m);assert(!dp_install(&o,many,17,1));
    assert(!m.operation);original(&m);
    printf("PASS install transaction: %d fault positions, exact bytes/permissions, partial writes, same-page GOT, unsafe rollback refusal\n",operations);
    printf("PASS native-sized transaction: 13 mixed hooks, %d fault positions, 17-write limit refusal\n",many_operations);
    return 0;
}
