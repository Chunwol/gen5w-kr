/* Mock only CoreFoundation object primitives; exercise real protocol builders.
 * Reference-count and allocation-failure checks catch lifetime leaks, not just
 * dictionary shape. None of this asserts an actual iPhone accepted the schema. */
#include "../tools/portable/dalvik/display/display_protocol.h"
#include "../tools/portable/dalvik/display/display_bind.h"
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct Node {
    int refs, type, count;
    char text[96];
    int64_t number;
    struct Node *keys[32], *values[80];
} Node;

static int live, allocations, fail_at = -1;
static char dict_keys, dict_values, array_values;
static Node true_value = {.refs=1,.type=5,.number=1};
static Node false_value = {.refs=1,.type=5};

static Node *node(int type) {
    if (allocations++ == fail_at) return NULL;
    Node *n = calloc(1, sizeof(*n));
    assert(n);
    n->type = type; n->refs = 1; live++;
    return n;
}
static DPRef retain(DPRef value) { Node *n=value; assert(n && n->refs>0); n->refs++; return n; }
static void release(DPRef value) {
    Node *n=value; assert(n && n->refs>0);
    if (--n->refs) return;
    assert(n != &true_value && n != &false_value);
    for (int i=0;i<n->count;i++) {
        if (n->type==1) release(n->keys[i]);
        release(n->values[i]);
    }
    free(n); live--;
}
static uint32_t type_id(DPRef value) { return value ? (uint32_t)((Node*)value)->type : 0; }
static uint8_t equal(DPRef a, DPRef b) {
    Node *x=a,*y=b;
    return x && y && x->type==3 && y->type==3 && !strcmp(x->text,y->text);
}
static DPRef dict_create(DPRef allocator,int32_t capacity,const void *keys,const void *values) {
    assert(!allocator && !capacity && keys==&dict_keys && values==&dict_values);
    return node(1);
}
static DPRef dict_get(DPRef value,DPRef key) {
    Node *n=value,*k=key; assert(n && n->type==1 && k && k->type==3);
    for (int i=0;i<n->count;i++) if (!strcmp(n->keys[i]->text,k->text)) return n->values[i];
    return NULL;
}
static void dict_set(DPRef value,DPRef key,DPRef item) {
    Node *n=value,*k=key; assert(n && n->type==1 && k && k->type==3 && item);
    int index=n->count;
    for (int i=0;i<n->count;i++) if (!strcmp(n->keys[i]->text,k->text)) {index=i;break;}
    assert(index<32);
    retain(key);retain(item);
    if (index<n->count) {release(n->keys[index]);release(n->values[index]);}
    else n->count++;
    n->keys[index]=key;n->values[index]=item;
}
static DPRef dict_copy(DPRef allocator,int32_t capacity,DPRef source) {
    assert(!allocator && !capacity); Node *s=source,*n=node(1);
    if (n) for (int i=0;i<s->count;i++) dict_set(n,s->keys[i],s->values[i]);
    return n;
}
static DPRef array_create(DPRef allocator,int32_t capacity,const void *callbacks) {
    assert(!allocator && !capacity && callbacks==&array_values);return node(2);
}
static void append(DPRef value,DPRef item) {
    Node *n=value;assert(n && n->type==2 && n->count<80 && item);
    n->values[n->count++]=retain(item);
}
static DPRef array_copy(DPRef allocator,int32_t capacity,DPRef source) {
    assert(!allocator && !capacity);Node *s=source,*n=node(2);
    if (n) for (int i=0;i<s->count;i++) append(n,s->values[i]);
    return n;
}
static int32_t array_count(DPRef value) {Node *n=value;assert(n&&n->type==2);return n->count;}
static DPRef array_get(DPRef value,int32_t index) {
    Node *n=value;assert(n&&n->type==2&&index>=0&&index<n->count);return n->values[index];
}
static DPRef string_create(DPRef allocator,const char *text,uint32_t encoding) {
    assert(!allocator && encoding==0x08000100);Node *n=node(3);
    if (n) {assert(strlen(text)<sizeof(n->text));strcpy(n->text,text);}return n;
}
static DPRef number_create(DPRef allocator,int32_t kind,const void *number) {
    assert(!allocator&&kind==4);Node *n=node(4);
    if(n)memcpy(&n->number,number,8);
    return n;
}
static uint8_t number_get(DPRef value,int32_t kind,void *number) {
    Node *n=value;assert(n&&n->type==4&&kind==4);memcpy(number,&n->number,8);return 1;
}
static DPCF api = {
    dict_create,dict_copy,dict_get,dict_set,array_create,array_copy,array_count,array_get,append,
    string_create,number_create,number_get,type_id,equal,retain,release,
    1,2,3,4,&dict_keys,&dict_values,&array_values,&true_value,&false_value
};

static Node *str(const char *s) {return string_create(NULL,s,0x08000100);}
static Node *num(int64_t v) {return number_create(NULL,4,&v);}
static Node *dict(void) {return dict_create(NULL,0,&dict_keys,&dict_values);}
static Node *array(void) {return array_create(NULL,0,&array_values);}
static Node *get(Node *d,const char *key) {Node *k=str(key),*v=dict_get(d,k);release(k);return v;}
static void set(Node *d,const char *key,Node *value) {
    Node *k=str(key);dict_set(d,k,value);release(k);release(value);
}
static int64_t integer(Node *d,const char *key) {Node *n=get(d,key);assert(n&&n->type==4);return n->number;}
static Node *display(void) {
    Node *d=dict();set(d,"widthPixels",num(1920));set(d,"heightPixels",num(720));
    set(d,"uuid",str("e5f7a68d-7b0f-4305-984b-974f677a150b"));
    set(d,"untouched",str("stock value"));return d;
}

static uint32_t dictionary_type(void) {return 1;}
static uint32_t array_type(void) {return 2;}
static uint32_t string_type(void) {return 3;}
static uint32_t number_type(void) {return 4;}
static uint32_t boolean_type(void) {return 5;}
static DPRef boolean_true=&true_value,boolean_false=&false_value;
typedef struct {int fail,called;} Resolver;
static void *resolve(void *context,const char *name) {
    Resolver *r=context;
    if(r->called++==r->fail)return NULL;
#define SYMBOL(text,value) if(!strcmp(name,text))return (void*)(value)
    SYMBOL("CFDictionaryCreateMutable",dict_create);
    SYMBOL("CFDictionaryCreateMutableCopy",dict_copy);
    SYMBOL("CFDictionaryGetValue",dict_get);
    SYMBOL("CFDictionarySetValue",dict_set);
    SYMBOL("CFArrayCreateMutable",array_create);
    SYMBOL("CFArrayCreateMutableCopy",array_copy);
    SYMBOL("CFArrayGetCount",array_count);
    SYMBOL("CFArrayGetValueAtIndex",array_get);
    SYMBOL("CFArrayAppendValue",append);
    SYMBOL("CFStringCreateWithCString",string_create);
    SYMBOL("CFNumberCreate",number_create);
    SYMBOL("CFNumberGetValue",number_get);
    SYMBOL("CFGetTypeID",type_id);
    SYMBOL("CFEqual",equal);
    SYMBOL("CFRetain",retain);
    SYMBOL("CFRelease",release);
    SYMBOL("CFDictionaryGetTypeID",dictionary_type);
    SYMBOL("CFArrayGetTypeID",array_type);
    SYMBOL("CFStringGetTypeID",string_type);
    SYMBOL("CFNumberGetTypeID",number_type);
    SYMBOL("CFBooleanGetTypeID",boolean_type);
    SYMBOL("kCFLDictionaryKeyCallBacksCFLTypes",&dict_keys);
    SYMBOL("kCFLDictionaryValueCallBacksCFLTypes",&dict_values);
    SYMBOL("kCFLArrayCallBacksCFLTypes",&array_values);
    SYMBOL("kCFLBooleanTrue",&boolean_true);
    SYMBOL("kCFLBooleanFalse",&boolean_false);
#undef SYMBOL
    assert(!"unexpected symbol name");return NULL;
}

int main(void) {
    DPCF bound;
    Resolver resolver={-1,0};
    assert(dp_cf_bind(&bound,&resolver,resolve));
    assert(resolver.called==26);
    api=bound; /* All subsequent protocol tests consume the actual binder. */
    for(int fail=0;fail<26;fail++) {
        DPCF before,out;memset(&before,0xa5,sizeof(before));out=before;
        resolver.fail=fail;resolver.called=0;
        assert(!dp_cf_bind(&out,&resolver,resolve));
        assert(!memcmp(&out,&before,sizeof(out)));
    }
    assert(!dp_cf_bind(NULL,&resolver,resolve)&&!dp_cf_bind(&bound,&resolver,NULL));
    resolver.fail=-1;resolver.called=0;
    boolean_true=&false_value;assert(!dp_cf_bind(&bound,&resolver,resolve));
    boolean_true=num(3);assert(!dp_cf_bind(&bound,&resolver,resolve));release(boolean_true);
    boolean_true=&true_value;
    Node *original=display();
    for(int initial=0;initial<2;initial++) {
        Node *result=dp_cf_views(&api,original,initial);assert(result);
        assert(!get(original,"viewAreas"));
        assert(!strcmp(get(result,"untouched")->text,"stock value"));
        assert(integer(result,"initialViewArea")==initial);
        Node *adj=get(result,"adjacentViewAreas"),*areas=get(result,"viewAreas");
        assert(adj->count==1&&adj->values[0]->number==1-initial);
        assert(areas->count==2);
        for(int i=0;i<2;i++) {
            Node *a=areas->values[i],*safe=get(a,"safeArea");
            assert(integer(a,"originXPixels")==0&&integer(a,"originYPixels")==0);
            assert(integer(a,"widthPixels")== (i ? 1280 : 1920));
            assert(integer(a,"heightPixels")==720);
            assert(integer(safe,"widthPixels")== (i ? 1280 : 1920));
            assert(get(a,"viewAreaTransitionControl")==&false_value);
            assert(get(safe,"drawUIOutsideSafeArea")==&false_value);
        }
        release(result);
    }
    assert(!dp_cf_views(&api,original,2));
    set(original,"widthPixels",num(1280));assert(!dp_cf_views(&api,original,1));
    set(original,"widthPixels",num(1920));
    Node *uuid=get(original,"uuid");
    for(int area=0;area<2;area++) {
        Node *command=dp_cf_command(&api,uuid,area);assert(command);
        assert(!strcmp(get(command,"type")->text,"updateViewArea"));
        Node *p=get(command,"params");
        assert(get(p,"uuid")==uuid&&!get(p,"displayUUID"));
        assert(integer(p,"viewAreaIndex")==area&&integer(p,"animationDurationMillis")==300);
        Node *adj=get(p,"adjacentViewAreas");assert(adj->count==1&&adj->values[0]->number==1-area);
        release(command);
    }
    assert(!dp_cf_command(&api,uuid,2));
    Node *request=dict(),*response=dict(),*features=array(),*enabled=array(),*item=str("viewAreas");
    append(features,item);release(item);item=str("altScreen");append(features,item);release(item);
    set(request,"features",features);
    item=str("legacyAudio");append(enabled,item);release(item);set(response,"enabledFeatures",enabled);
    set(response,"timingPort",num(1234));set(response,"eventPort",num(5678));
    assert(dp_cf_supports_views(&api,request)==1);
    Node *result=dp_cf_setup(&api,request,response);assert(result);
    assert(integer(result,"timingPort")==1234&&integer(result,"eventPort")==5678);
    enabled=get(result,"enabledFeatures");assert(enabled->count==2);
    assert(!strcmp(enabled->values[0]->text,"legacyAudio"));
    assert(!strcmp(enabled->values[1]->text,"viewAreas"));
    assert(get(response,"enabledFeatures")->count==1&&!get(result,"features"));
    Node *again=dp_cf_setup(&api,request,result);assert(again);
    assert(get(again,"enabledFeatures")->count==2);release(again);release(result);
    Node *unsupported=dict();assert(dp_cf_supports_views(&api,unsupported)==0);
    assert(!dp_cf_setup(&api,unsupported,response));
    set(unsupported,"features",num(1));assert(dp_cf_supports_views(&api,unsupported)==-1);
    features=array();item=num(1);append(features,item);release(item);
    set(unsupported,"features",features);assert(dp_cf_supports_views(&api,unsupported)==-1);
    features=array();item=str("viewAreas");
    for(int i=0;i<65;i++)append(features,item);
    release(item);set(unsupported,"features",features);
    assert(dp_cf_supports_views(&api,unsupported)==-1);
    release(unsupported);
    /* Fail every constructor position; neither original graph nor ownership
     * may be damaged when a partial tree is abandoned. */
    int baseline=live,injected=0;
    for(int mode=0;mode<3;mode++)for(int failure=0;failure<140;failure++) {
        allocations=0;fail_at=failure;
        Node *value= mode==0 ? dp_cf_views(&api,original,1) :
                     mode==1 ? dp_cf_command(&api,uuid,1) : dp_cf_setup(&api,request,response);
        int reached=allocations>failure;
        fail_at=-1;
        if(reached) {assert(!value);injected++;}
        else assert(value);
        if(value)release(value);
        assert(live==baseline);
    }
    DPCF broken=api;broken.release=NULL;
    assert(!dp_cf_views(&broken,original,1)&&!dp_cf_command(&broken,uuid,1));
    assert(dp_cf_supports_views(&broken,request)==-1);
    release(request);release(response);release(original);
    assert(live==0&&true_value.refs==1&&false_value.refs==1);
    printf("PASS protocol: two areas, adjacency/UUID, feature intersection, stock values, %d injected failures across 420 positions, ownership\n",injected);
    return 0;
}
