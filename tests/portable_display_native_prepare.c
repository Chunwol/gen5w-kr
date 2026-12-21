#include "../tools/portable/dalvik/display/display_native_prepare.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

int main(void) {
    DPNativePrepared p,before;
    uint32_t targets[DP_HOOK_COUNT]={0},system[3]={0};
    memset(&p,0,sizeof(p));before=p;
    assert(dp_native_prepare(&p,targets,system,0)==0);
    assert(!memcmp(&p,&before,sizeof(p)));
    assert(dp_native_prepare(&p,targets,system,1)==0);
    assert(!memcmp(&p,&before,sizeof(p)));
    assert(dp_native_prepare(0,targets,system,1)==0);
    assert(dp_native_prepare(&p,0,system,1)==0);
    assert(dp_native_prepare(&p,targets,0,1)==0);
    p.status=-1;
    assert(dp_native_prepare(&p,targets,system,1)==-1);
    puts("native prepare declines absent/unsafe/nonquiescent inputs without mutation PASS");
    return 0;
}
