#ifndef GEN5W_DISPLAY_PROTOCOL_H
#define GEN5W_DISPLAY_PROTOCOL_H
#include <stdint.h>

typedef void *DPRef;
/* API19/ARM CoreFoundation ABI. Bind only from verified stock CoreUtils.
 * Container callbacks are mandatory so inserted keys/values are retained. */
typedef struct {
    DPRef (*dict_create)(DPRef,int32_t,const void *,const void *);
    DPRef (*dict_copy)(DPRef,int32_t,DPRef);
    DPRef (*dict_get)(DPRef,DPRef);
    void (*dict_set)(DPRef,DPRef,DPRef);
    DPRef (*array_create)(DPRef,int32_t,const void *);
    DPRef (*array_copy)(DPRef,int32_t,DPRef);
    int32_t (*array_count)(DPRef);
    DPRef (*array_get)(DPRef,int32_t);
    void (*array_append)(DPRef,DPRef);
    DPRef (*string_create)(DPRef,const char *,uint32_t);
    DPRef (*number_create)(DPRef,int32_t,const void *);
    uint8_t (*number_get)(DPRef,int32_t,void *);
    uint32_t (*type_id)(DPRef);
    uint8_t (*equal)(DPRef,DPRef);
    DPRef (*retain)(DPRef);
    void (*release)(DPRef);
    uint32_t dict_type,array_type,string_type,number_type;
    const void *dict_keys,*dict_values,*array_values;
    DPRef true_value,false_value;
} DPCF;

/* Returned non-NULL objects are owned by the caller. Inputs are never mutated.
 * NULL means malformed/unsupported/allocation failure, never "negotiated".
 * views requires an already configured 1920x720 stock display and its UUID. */
DPRef dp_cf_views(const DPCF *cf,DPRef display,int initial_area);
/* 1 offered, 0 absent, -1 malformed/API/allocation error. */
int dp_cf_supports_views(const DPCF *cf,DPRef request);
DPRef dp_cf_setup(const DPCF *cf,DPRef request,DPRef response);
DPRef dp_cf_command(const DPCF *cf,DPRef display_uuid,int area);
#endif
