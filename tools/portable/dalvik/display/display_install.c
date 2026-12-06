#include "display_install.h"
#include <string.h>

typedef struct {uintptr_t address;int protection;} Page;

static int matches(const DPInstallOps *o,const DPWrite *w,const unsigned char *want) {
    unsigned char bytes[8];
    return o->read(o->context,w->address,bytes,w->size) && !memcmp(bytes,want,w->size);
}

static unsigned page_index(uintptr_t address,const Page *pages,unsigned count) {
    for (unsigned i=0;i<count;i++) if (pages[i].address==address) return i;
    return count;
}

static int rollback(const DPInstallOps *o,const DPWrite *w,unsigned count,
                    const Page *pages,unsigned npages,const unsigned char *touched) {
    int cache_ok=1,verified=1;
    /* Some permissions may already have been restored when failure happened.
     * Original snapshots were taken for ALL pages before the first mutation. */
    for (unsigned i=0;i<npages;i++) {
        int needed=0;
        for (unsigned j=0;j<count;j++)
            if (touched[j] && (w[j].address & ~(uintptr_t)(o->page_size-1))==pages[i].address) needed=1;
        if (needed) o->protect(o->context,pages[i].address,pages[i].protection|2);
    }
    for (unsigned reverse=count;reverse;reverse--) {
        unsigned i=reverse-1;
        uintptr_t page=w[i].address & ~(uintptr_t)(o->page_size-1);
        unsigned char current[8];
        int protection=0,known=1;
        if (!touched[i]) continue;
        if (o->query(o->context,page,&protection) && (protection&2) &&
            o->read(o->context,w[i].address,current,w[i].size)) {
            /* Never overwrite a value that cannot be one of our partial writes. */
            for (unsigned b=0;b<w[i].size;b++)
                if (current[b]!=w[i].expected[b] && current[b]!=w[i].replacement[b]) known=0;
            if (known && memcmp(current,w[i].expected,w[i].size))
                o->write(o->context,w[i].address,w[i].expected,w[i].size);
        }
        if (w[i].code && !o->flush(o->context,w[i].address,w[i].size)) cache_ok=0;
    }
    for (unsigned i=0;i<npages;i++) o->protect(o->context,pages[i].address,pages[i].protection);
    /* Prove final state even if an OS operation reported failure after doing
     * the requested work. An rc alone does not establish recovery. */
    for (unsigned i=0;i<count;i++) if (!matches(o,&w[i],w[i].expected)) verified=0;
    for (unsigned i=0;i<npages;i++) {
        int protection=0;
        if (!o->query(o->context,pages[i].address,&protection) ||
            protection!=pages[i].protection) verified=0;
    }
    return verified && cache_ok ? 0 : -1;
}

int dp_install(const DPInstallOps *o,const DPWrite *w,unsigned count,int quiescent) {
    Page pages[DP_INSTALL_LIMIT];
    unsigned npages=0;
    unsigned char touched[DP_INSTALL_LIMIT]={0};
    if (!o || !w || !count || count>DP_INSTALL_LIMIT || quiescent!=1 ||
        o->page_size<4096 || o->page_size>65536 || (o->page_size&(o->page_size-1)) ||
        !o->read || !o->query || !o->protect || !o->write || !o->flush) return 0;
    for (unsigned i=0;i<count;i++) {
        if (w[i].code>1 || w[i].size!=(w[i].code ? 8u : 4u) ||
            w[i].address<o->page_size || w[i].address%w[i].size ||
            w[i].address>UINTPTR_MAX-w[i].size ||
            (w[i].address&(o->page_size-1))>o->page_size-w[i].size ||
            !memcmp(w[i].expected,w[i].replacement,w[i].size)) return 0;
        for (unsigned j=0;j<i;j++)
            if (w[i].address<w[j].address+w[j].size &&
                w[j].address<w[i].address+w[i].size) return 0;
    }
    for (unsigned i=0;i<count;i++) {
        uintptr_t page=w[i].address & ~(uintptr_t)(o->page_size-1);
        unsigned index=page_index(page,pages,npages);
        if (index==npages) {
            pages[index].address=page;
            if (!o->query(o->context,page,&pages[index].protection)) return 0;
            npages++;
        }
        int prot=pages[index].protection;
        if ((w[i].code ? prot!=5 : (prot!=1 && prot!=3)) ||
            !matches(o,&w[i],w[i].expected)) return 0;
    }
    for (unsigned i=0;i<npages;i++)
        if (!o->protect(o->context,pages[i].address,pages[i].protection|2))
            return rollback(o,w,count,pages,npages,touched);
    for (unsigned i=0;i<count;i++) {
        if (!matches(o,&w[i],w[i].expected)) return rollback(o,w,count,pages,npages,touched);
        touched[i]=1;
        if (!o->write(o->context,w[i].address,w[i].replacement,w[i].size) ||
            !matches(o,&w[i],w[i].replacement) ||
            (w[i].code && !o->flush(o->context,w[i].address,w[i].size)))
            return rollback(o,w,count,pages,npages,touched);
    }
    for (unsigned i=0;i<npages;i++) {
        int protection=0;
        if (!o->protect(o->context,pages[i].address,pages[i].protection) ||
            !o->query(o->context,pages[i].address,&protection) ||
            protection!=pages[i].protection)
            return rollback(o,w,count,pages,npages,touched);
    }
    for (unsigned i=0;i<count;i++)
        if (!matches(o,&w[i],w[i].replacement)) return rollback(o,w,count,pages,npages,touched);
    return 1;
}
