#ifndef GEN5W_DISPLAY_BIND_H
#define GEN5W_DISPLAY_BIND_H
#include "display_protocol.h"

/* The runtime owner must first verify the module identity, executable bytes,
 * and readable export/data ranges. This resolver is NOT a global RTLD_DEFAULT
 * lookup: it is restricted to that verified CoreUtils module and held lifetime.
 * No containers are allocated and *out is untouched on any binding failure. */
typedef void *(*DPResolve)(void *context,const char *name);
int dp_cf_bind(DPCF *out,void *context,DPResolve resolve);
#endif
