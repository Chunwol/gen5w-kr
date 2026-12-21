#ifndef GEN5W_DISPLAY_INSTALL_H
#define GEN5W_DISPLAY_INSTALL_H
#include <stddef.h>
#include <stdint.h>
#define DP_INSTALL_LIMIT 16

typedef struct {
    uintptr_t address;
    unsigned size,code;
    unsigned char expected[8],replacement[8];
} DPWrite;

typedef struct {
    void *context;
    size_t page_size;
    int (*read)(void *,uintptr_t,unsigned char *,size_t);
    int (*query)(void *,uintptr_t,int *);
    int (*protect)(void *,uintptr_t,int);
    int (*write)(void *,uintptr_t,const unsigned char *,size_t);
    int (*flush)(void *,uintptr_t,size_t);
} DPInstallOps;

/* Operations return 1 on success; a failed write/protect MAY have side effects.
 * query/protect refer to a complete aligned page. Protections are POSIX R=1,
 * W=2,X=4. Core ops have no OS dependency, allocation, or global state.
 *
 * Caller must prove all target identity/ranges and that target code cannot be
 * executing (before native create). Merely atomic writes are NOT enough.
 * At most sixteen nonoverlapping, one-page 4-byte GOT / 8-byte code writes.
 *
 * 1: read-back-verified installed bytes and original permissions.
 * 0: declined before mutation OR exact original bytes/permissions restored.
 * -1: rollback not provable; ABORT native create, retain live trampoline memory.
 * No runtime uninstall is implied: callbacks may retain wrapper addresses. */
int dp_install(const DPInstallOps *ops,const DPWrite *writes,unsigned count,int quiescent);
#endif
