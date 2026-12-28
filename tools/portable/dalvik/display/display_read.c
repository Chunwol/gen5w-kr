#include "display_read.h"
#include <string.h>

int dp_read_patient(DPSocketRead read,void *socket,size_t minimum,size_t maximum,unsigned char *buffer,
                    size_t *length,int flags,DPReadGap *gap,void (*waiting)(void *),void *context) {
    size_t done=0;unsigned run=0;int rc;
    memset(gap,0,sizeof(*gap));
    for (;;) {
        size_t part=0;
        rc=read(socket,minimum>done?minimum-done:0,maximum-done,buffer+done,&part,flags,DP_READ_SLICE);
        if (part>maximum-done) part=maximum-done;
        done+=part;
        if (rc!=DP_READ_TIMEOUT) break;
        if (part) run=0;
        if (!gap->slices++ && waiting) waiting(context);
        if (++run>gap->longest) gap->longest=run;
        if (done>=minimum) {rc=0;break;}
        if (run>=DP_READ_SLICES) break;
    }
    gap->length=done;
    if (length) *length=done;
    return rc;
}
