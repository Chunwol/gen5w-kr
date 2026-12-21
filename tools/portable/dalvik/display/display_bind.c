#include "display_bind.h"

int dp_cf_bind(DPCF *out,void *context,DPResolve resolve) {
    DPCF a;
    typedef uint32_t (*TypeGetter)(void);
    TypeGetter boolean_type;
    DPRef *boolean;
    uint32_t ids[4],bool_id;
    if (!out || !resolve) return 0;
#define BIND(field,symbol) do { \
    a.field=(__typeof__(a.field))resolve(context,symbol); \
    if (!a.field) return 0; \
} while (0)
    BIND(dict_create,"CFDictionaryCreateMutable");
    BIND(dict_copy,"CFDictionaryCreateMutableCopy");
    BIND(dict_get,"CFDictionaryGetValue");
    BIND(dict_set,"CFDictionarySetValue");
    BIND(array_create,"CFArrayCreateMutable");
    BIND(array_copy,"CFArrayCreateMutableCopy");
    BIND(array_count,"CFArrayGetCount");
    BIND(array_get,"CFArrayGetValueAtIndex");
    BIND(array_append,"CFArrayAppendValue");
    BIND(string_create,"CFStringCreateWithCString");
    BIND(number_create,"CFNumberCreate");
    BIND(number_get,"CFNumberGetValue");
    BIND(type_id,"CFGetTypeID");
    BIND(equal,"CFEqual");
    BIND(retain,"CFRetain");
    BIND(release,"CFRelease");
#undef BIND
#define TYPE(field,symbol) do { \
    TypeGetter getter=(TypeGetter)resolve(context,symbol); \
    if (!getter || !(a.field=getter())) return 0; \
} while (0)
    TYPE(dict_type,"CFDictionaryGetTypeID");
    TYPE(array_type,"CFArrayGetTypeID");
    TYPE(string_type,"CFStringGetTypeID");
    TYPE(number_type,"CFNumberGetTypeID");
#undef TYPE
    boolean_type=(TypeGetter)resolve(context,"CFBooleanGetTypeID");
    if (!boolean_type || !(bool_id=boolean_type())) return 0;
    a.dict_keys=resolve(context,"kCFLDictionaryKeyCallBacksCFLTypes");
    a.dict_values=resolve(context,"kCFLDictionaryValueCallBacksCFLTypes");
    a.array_values=resolve(context,"kCFLArrayCallBacksCFLTypes");
    boolean=resolve(context,"kCFLBooleanTrue");
    if (!boolean || !(a.true_value=*boolean)) return 0;
    boolean=resolve(context,"kCFLBooleanFalse");
    if (!boolean || !(a.false_value=*boolean)) return 0;
    if (!a.dict_keys || !a.dict_values || !a.array_values ||
        a.true_value==a.false_value || a.type_id(a.true_value)!=bool_id ||
        a.type_id(a.false_value)!=bool_id) return 0;
    ids[0]=a.dict_type;ids[1]=a.array_type;ids[2]=a.string_type;ids[3]=a.number_type;
    for (unsigned i=0;i<4;i++) {
        if (ids[i]==bool_id) return 0;
        for (unsigned j=0;j<i;j++) if (ids[j]==ids[i]) return 0;
    }
    *out=a;
    return 1;
}
