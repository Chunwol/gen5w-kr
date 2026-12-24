#if defined(__arm__) && defined(__linux__)
#define _GNU_SOURCE
#include "display_native.h"
#include "display_platform.h"
#include "display_stock.h"
#include "display_memory.h"
#include <jni.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>

static DPNativePrepared prepared;
static pthread_mutex_t prepare_mutex=PTHREAD_MUTEX_INITIALIZER;
static void *player_handle,*android_handle;
static void *(*window_from_surface)(JNIEnv *,jobject);
static void (*window_release)(void *);
static jclass surface_class,service_class;
static int active;
static int last_prepare_reason;
typedef int (*JniLogPrint)(int,const char *,const char *,...);
static void *log_handle;
static JniLogPrint log_print_fn;
static void jni_log_prepare(int area,int result,int reason,int status,int is_active) {
    JniLogPrint fn=(JniLogPrint)(uintptr_t)prepared.system_exports[1];
    if (!fn) fn=log_print_fn;
    if (!fn) {
        if (!log_handle) log_handle=dlopen("/system/lib/liblog.so",RTLD_NOW|RTLD_LOCAL);
        if (!log_handle) log_handle=dlopen("liblog.so",RTLD_NOW|RTLD_LOCAL);
        if (log_handle) *(void **)(&log_print_fn)=dlsym(log_handle,"__android_log_print");
        fn=log_print_fn;
    }
    if (fn) fn(4,"Gen5wDisplay","prepare area=%d res=%d reason=%d status=%d active=%d",
               area,result,reason,status,is_active);
}

static int load_player(void) {
    static const char *const paths[]={"/system/lib/libDirect.Player.Wrapper.so",
        "/system/vendor/lib/libDirect.Player.Wrapper.so","/vendor/lib/libDirect.Player.Wrapper.so"};
    if (player_handle) return 1;
    for (unsigned n=0;n<sizeof(paths)/sizeof(paths[0]);n++) {
        FILE *f=fopen(paths[n],"rb");struct stat metadata;unsigned char *raw=0;int verified=0;
        if (!f) continue;
        if (!fstat(fileno(f),&metadata) && S_ISREG(metadata.st_mode) &&
            metadata.st_size>=52 && metadata.st_size<=16*1024*1024) {
            size_t size=(size_t)metadata.st_size;raw=malloc(size);
            if (raw && fread(raw,1,size,f)==size && fgetc(f)==EOF)
                verified=dp_stock_verify(DP_STOCK_PLAYER,raw,size);
        }
        free(raw);fclose(f);
        if (!verified) continue;
        player_handle=dlopen(paths[n],RTLD_NOW|RTLD_LOCAL);
        if (player_handle) return 1;
    }
    return 0;
}
static int window_api(JNIEnv *env) {
    if (!android_handle) android_handle=dlopen("/system/lib/libandroid.so",RTLD_NOW|RTLD_LOCAL);
    if (!android_handle) return 0;
    *(void **)(&window_from_surface)=dlsym(android_handle,"ANativeWindow_fromSurface");
    *(void **)(&window_release)=dlsym(android_handle,"ANativeWindow_release");
    if (!window_from_surface || !window_release ||
        !dp_memory_range((uintptr_t)window_from_surface&~(uintptr_t)1,4,5) ||
        !dp_memory_range((uintptr_t)window_release&~(uintptr_t)1,4,5)) return 0;
    if (!surface_class) {
        jclass local=(*env)->FindClass(env,"android/view/Surface");
        if (!local) return 0;
        surface_class=(*env)->NewGlobalRef(env,local);(*env)->DeleteLocalRef(env,local);
    }
    return surface_class!=0;
}
JNIEXPORT jint JNICALL Java_kr_gen5w_portable_DisplayNative_prepare(JNIEnv *env,jclass type,jint area) {
    (void)type;int result=0;DPModule main_module,renderer;
    memset(&main_module,0,sizeof(main_module));memset(&renderer,0,sizeof(renderer));
    pthread_mutex_lock(&prepare_mutex);
    if (area!=0 && area!=1) {last_prepare_reason=1;goto done;}
    if (prepared.status<0) {last_prepare_reason=2;result=-1;goto done;}
    if (prepared.status==1) {
        if (active && dp_display_before_create(area)) {last_prepare_reason=0;result=1;}
        else {last_prepare_reason=12;result=-1;}
        goto done;
    }
    /* Never load/initialize the OEM engine on AA or in a late/foreign process.
     * Managed CarPlayService's initializer must already have loaded it. */
    if (!dp_module_hold(DP_STOCK_ANDROID,&main_module)) {last_prepare_reason=3;goto done;}
    if (!load_player()) {last_prepare_reason=4;goto done;}
    if (!dp_module_hold(DP_STOCK_RENDERER,&renderer)) {last_prepare_reason=5;goto done;}
    if (!window_api(env)) {last_prepare_reason=6;goto done;}
    uint32_t targets[DP_HOOK_COUNT],system[3];
    if (!dp_display_targets(targets)) {last_prepare_reason=7;goto done;}
    if (!dp_platform_bind(&renderer,system)) {last_prepare_reason=8;goto done;}
    result=dp_native_prepare(&prepared,targets,system,1);
    if (result==1) {
        if (!dp_display_attach(&prepared,area)) {last_prepare_reason=11;result=-1;goto done;}
        active=1;
        if (!dp_display_before_create(area)) {last_prepare_reason=12;result=-1;}
        else {last_prepare_reason=0;}
    } else {
        int sub=dp_native_prepare_reason();
        last_prepare_reason=(result==0)?(sub?sub:9):10;
    }
done:
    jni_log_prepare(area,result,last_prepare_reason,prepared.status,active);
    dp_module_close(&renderer);dp_module_close(&main_module);
    pthread_mutex_unlock(&prepare_mutex);return result;
}
JNIEXPORT jint JNICALL Java_kr_gen5w_portable_DisplayNative_lastPrepareReason(JNIEnv *env,jclass type) {
    (void)env;(void)type;return last_prepare_reason;
}
JNIEXPORT jlongArray JNICALL Java_kr_gen5w_portable_DisplayNative_snapshot(JNIEnv *env,jclass type) {
    (void)type;DPSnapshot s;
    if (!active || !dp_display_snapshot(&s)) return 0;
    const DPGeometry *g=&s.header.geometry;
    jlong values[15]={(jlong)s.generation,(jlong)s.serial,s.phase,s.desired,s.pending,s.negotiated,
        (jlong)s.header.generation,(jlong)s.header.serial,g->coded_w,g->coded_h,g->x,g->y,g->w,g->h,s.frame_ready};
    jlongArray out=(*env)->NewLongArray(env,15);
    if (out) (*env)->SetLongArrayRegion(env,out,0,15,values);return out;
}
JNIEXPORT jint JNICALL Java_kr_gen5w_portable_DisplayNative_prepareLegacy(JNIEnv *env,jclass type) {
    (void)env;(void)type;int result=0;
    pthread_mutex_lock(&prepare_mutex);
    if (prepared.status<0) result=-1;
    else if (prepared.status==1) result=active && dp_display_legacy()?1:-1;
    pthread_mutex_unlock(&prepare_mutex);return result;
}
JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_desire(JNIEnv *env,jclass type,jint area) {
    (void)env;(void)type;return active && dp_display_desire(area)?JNI_TRUE:JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_bindSurface(
    JNIEnv *env,jclass type,jobject surface,jlong epoch) {
    (void)type;uintptr_t old=0;void *window=0;
    if (!active || epoch<=0 || !surface_class || !window_release) return JNI_FALSE;
    if (surface) {
        if (!(*env)->IsInstanceOf(env,surface,surface_class)) return JNI_FALSE;
        window=window_from_surface(env,surface);if (!window) return JNI_FALSE;
    }
    int ok=dp_display_surface((uintptr_t)window,(uint64_t)epoch,&old);
    if (ok) {if (old) window_release((void *)old);}
    else if (window) window_release(window);
    return ok?JNI_TRUE:JNI_FALSE;
}
JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_layout(
    JNIEnv *env,jclass type,jlongArray snapshot,jint width,jint height) {
    (void)type;jlong v[14];DPFrameLabel label;
    if (!active || !snapshot || (*env)->GetArrayLength(env,snapshot)!=15) return JNI_FALSE;
    (*env)->GetLongArrayRegion(env,snapshot,0,14,v);
    if ((*env)->ExceptionCheck(env) || v[6]<=0 || v[7]<=0) return JNI_FALSE;
    for (unsigned n=8;n<14;n++) if (v[n]<0 || v[n]>16384) return JNI_FALSE;
    label.generation=(uint64_t)v[6];label.serial=(uint64_t)v[7];
    label.geometry=(DPGeometry){(uint32_t)v[8],(uint32_t)v[9],(uint32_t)v[10],
        (uint32_t)v[11],(uint32_t)v[12],(uint32_t)v[13]};
    return dp_display_layout(&label,width,height)?JNI_TRUE:JNI_FALSE;
}
static int valid_service(JNIEnv *env,jobject service) {
    if (!service) return 0;
    if (service_class) return (*env)->IsInstanceOf(env,service,service_class);
    jclass local=(*env)->GetObjectClass(env,service);
    jclass class_type=(*env)->FindClass(env,"java/lang/Class");
    if (!local || !class_type) return 0;
    jmethodID get_name=(*env)->GetMethodID(env,class_type,"getName","()Ljava/lang/String;");
    jstring name=get_name?(*env)->CallObjectMethod(env,local,get_name):0;int ok=0;
    if (name && !(*env)->ExceptionCheck(env)) {
        const char *value=(*env)->GetStringUTFChars(env,name,0);
        if (value) {ok=!strcmp(value,"com.daudio.app.dipo.telechips.CarPlayService");
            (*env)->ReleaseStringUTFChars(env,name,value);}
    }
    if (ok) service_class=(*env)->NewGlobalRef(env,local);
    if (name) (*env)->DeleteLocalRef(env,name);
    (*env)->DeleteLocalRef(env,class_type);(*env)->DeleteLocalRef(env,local);
    return ok && service_class;
}
typedef struct {JNIEnv *env;jobject service;} Touch;
static int send_touch(void *context,float x,float y,int press) {
    typedef jint (*NativeTouch)(JNIEnv *,jobject,jfloat,jfloat,jboolean);
    Touch *t=context;
    jint status=((NativeTouch)(uintptr_t)prepared.touch)(t->env,t->service,x,y,press?JNI_TRUE:JNI_FALSE);
    return (*t->env)->ExceptionCheck(t->env)?-1:status;
}
JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_input(
    JNIEnv *env,jclass type,jobject service,jlong generation,jlong serial,jfloat x,jfloat y,jboolean press) {
    (void)type;
    if (!active || generation<=0 || serial<=0 || !prepared.touch || !valid_service(env,service)) return JNI_FALSE;
    Touch t={env,service};
    return dp_display_input((uint64_t)generation,(uint64_t)serial,x,y,press!=JNI_FALSE,send_touch,&t)?JNI_TRUE:JNI_FALSE;
}
JNIEXPORT jint JNICALL Java_kr_gen5w_portable_DisplayNative_poll(JNIEnv *env,jclass type) {
    (void)env;(void)type;return active?dp_display_poll():0;
}
JNIEXPORT jint JNICALL Java_kr_gen5w_portable_DisplayNative_screenTeardowns(JNIEnv *env,jclass type) {
    (void)env;(void)type;return active?dp_display_screen_teardowns():-1;
}
JNIEXPORT jboolean JNICALL Java_kr_gen5w_portable_DisplayNative_beforeDelete(JNIEnv *env,jclass type) {
    (void)env;(void)type;return dp_display_before_delete()?JNI_TRUE:JNI_FALSE;
}
JNIEXPORT void JNICALL Java_kr_gen5w_portable_DisplayNative_afterDelete(JNIEnv *env,jclass type) {
    (void)env;(void)type;if (active) dp_display_after_delete();
}
#endif
