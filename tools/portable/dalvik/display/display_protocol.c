#include "display_protocol.h"

#define UTF8 UINT32_C(0x08000100)
#define SINT64 4

static int api_valid(const DPCF *a) {
    return a && a->dict_create && a->dict_copy && a->dict_get && a->dict_set &&
        a->array_create && a->array_copy && a->array_count && a->array_get &&
        a->array_append && a->string_create && a->number_create && a->number_get &&
        a->type_id && a->equal && a->retain && a->release && a->dict_type &&
        a->array_type && a->string_type && a->number_type && a->dict_keys &&
        a->dict_values && a->array_values && a->true_value && a->false_value;
}

static int has_type(const DPCF *a,DPRef value,uint32_t type) {
    return value && a->type_id(value)==type;
}

static DPRef dictionary(const DPCF *a) {
    return a->dict_create(0,0,a->dict_keys,a->dict_values);
}

static DPRef string(const DPCF *a,const char *text) {
    return a->string_create(0,text,UTF8);
}

static int put(const DPCF *a,DPRef d,const char *name,DPRef value) {
    DPRef key;
    if (!value || !(key=string(a,name))) return 0;
    a->dict_set(d,key,value);
    a->release(key);
    return 1;
}

/* Consume owned value on success AND failure. */
static int put_owned(const DPCF *a,DPRef d,const char *name,DPRef value) {
    int ok;
    if (!value) return 0;
    ok=put(a,d,name,value);
    a->release(value);
    return ok;
}

static int put_number(const DPCF *a,DPRef d,const char *name,int64_t n) {
    return put_owned(a,d,name,a->number_create(0,SINT64,&n));
}

static DPRef get(const DPCF *a,DPRef d,const char *name,int *ok) {
    DPRef key=string(a,name),value;
    if (!key) {*ok=0;return 0;}
    value=a->dict_get(d,key);
    a->release(key);
    return value;
}

static int number_is(const DPCF *a,DPRef d,const char *name,int64_t expected) {
    int ok=1;
    int64_t n=0;
    DPRef value=get(a,d,name,&ok);
    return ok && has_type(a,value,a->number_type) &&
        a->number_get(value,SINT64,&n) && n==expected;
}

static DPRef rectangle(const DPCF *a,int width) {
    DPRef d=dictionary(a);
    if (!d) return 0;
    if (put_number(a,d,"originXPixels",0) && put_number(a,d,"originYPixels",0) &&
        put_number(a,d,"widthPixels",width) && put_number(a,d,"heightPixels",720)) return d;
    a->release(d);
    return 0;
}

static DPRef area(const DPCF *a,int width) {
    DPRef d=rectangle(a,width),safe;
    if (!d) return 0;
    safe=rectangle(a,width);
    if (!safe) {a->release(d);return 0;}
    if (!put(a,safe,"drawUIOutsideSafeArea",a->false_value)) {
        a->release(safe);a->release(d);return 0;
    }
    if (put_owned(a,d,"safeArea",safe) &&
        put(a,d,"viewAreaTransitionControl",a->false_value) &&
        put_number(a,d,"viewAreaStatusBarEdge",0) &&
        put(a,d,"viewAreaSupportsFocusTransfer",a->false_value)) return d;
    a->release(d);
    return 0;
}

static DPRef adjacent(const DPCF *a,int index) {
    DPRef array=a->array_create(0,0,a->array_values),value;
    int64_t n=1-index;
    if (!array) return 0;
    value=a->number_create(0,SINT64,&n);
    if (!value) {a->release(array);return 0;}
    a->array_append(array,value);
    a->release(value);
    return array;
}

DPRef dp_cf_views(const DPCF *a,DPRef display,int initial_area) {
    DPRef d,views,value;
    int ok=1;
    if (!api_valid(a) || (initial_area!=0 && initial_area!=1) ||
        !has_type(a,display,a->dict_type) ||
        !number_is(a,display,"widthPixels",1920) ||
        !number_is(a,display,"heightPixels",720)) return 0;
    value=get(a,display,"uuid",&ok);
    if (!ok || !has_type(a,value,a->string_type)) return 0;
    d=a->dict_copy(0,0,display);
    if (!d) return 0;
    views=a->array_create(0,0,a->array_values);
    if (!views) {a->release(d);return 0;}
    for (int i=0;i<2;i++) {
        value=area(a,i ? 1280 : 1920);
        if (!value) {a->release(views);a->release(d);return 0;}
        a->array_append(views,value);
        a->release(value);
    }
    if (put_owned(a,d,"viewAreas",views) &&
        put_number(a,d,"initialViewArea",initial_area) &&
        put_owned(a,d,"adjacentViewAreas",adjacent(a,initial_area))) return d;
    a->release(d);
    return 0;
}

int dp_cf_supports_views(const DPCF *a,DPRef request) {
    DPRef features,needle;
    int ok=1,found=0;
    int32_t count;
    if (!api_valid(a) || !has_type(a,request,a->dict_type)) return -1;
    features=get(a,request,"features",&ok);
    if (!ok) return -1;
    if (!features) return 0;
    if (!has_type(a,features,a->array_type)) return -1;
    count=a->array_count(features);
    if (count<0 || count>64 || !(needle=string(a,"viewAreas"))) return -1;
    for (int32_t i=0;i<count;i++) {
        DPRef value=a->array_get(features,i);
        if (!has_type(a,value,a->string_type)) {a->release(needle);return -1;}
        if (a->equal(value,needle)) found=1;
    }
    a->release(needle);
    return found;
}

DPRef dp_cf_setup(const DPCF *a,DPRef request,DPRef response) {
    DPRef old,enabled,needle,result;
    int ok=1,found=0;
    int32_t count;
    if (dp_cf_supports_views(a,request)!=1 || !has_type(a,response,a->dict_type)) return 0;
    old=get(a,response,"enabledFeatures",&ok);
    if (!ok || (old && !has_type(a,old,a->array_type))) return 0;
    enabled=old ? a->array_copy(0,0,old) : a->array_create(0,0,a->array_values);
    if (!enabled) return 0;
    count=a->array_count(enabled);
    if (count<0 || count>64) {a->release(enabled);return 0;}
    needle=string(a,"viewAreas");
    if (!needle) {a->release(enabled);return 0;}
    for (int32_t i=0;i<count;i++) {
        DPRef value=a->array_get(enabled,i);
        if (!has_type(a,value,a->string_type)) {
            a->release(needle);a->release(enabled);return 0;
        }
        if (a->equal(value,needle)) found=1;
    }
    if (!found) a->array_append(enabled,needle);
    a->release(needle);
    result=a->dict_copy(0,0,response);
    if (!result) {a->release(enabled);return 0;}
    if (put_owned(a,result,"enabledFeatures",enabled)) return result;
    a->release(result);
    return 0;
}

DPRef dp_cf_command(const DPCF *a,DPRef display_uuid,int index) {
    DPRef params,result;
    if (!api_valid(a) || (index!=0 && index!=1) ||
        !has_type(a,display_uuid,a->string_type)) return 0;
    params=dictionary(a);
    if (!params) return 0;
    if (!put(a,params,"uuid",display_uuid) || !put_number(a,params,"viewAreaIndex",index) ||
        !put_number(a,params,"animationDurationMillis",300) ||
        !put_owned(a,params,"adjacentViewAreas",adjacent(a,index))) {
        a->release(params);return 0;
    }
    result=dictionary(a);
    if (!result) {a->release(params);return 0;}
    if (!put_owned(a,result,"type",string(a,"updateViewArea"))) {
        a->release(params);a->release(result);return 0;
    }
    if (put_owned(a,result,"params",params)) return result;
    a->release(result);
    return 0;
}
