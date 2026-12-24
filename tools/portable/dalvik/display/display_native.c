#if defined(__arm__) && defined(__linux__)
#include "display_native.h"
#include "display_memory.h"
#include "display_read.h"
#include <stdio.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

#define THUMB __attribute__((target("thumb"),noinline))
static DPNativePrepared *native;
static DPSession owner;
static pthread_key_t tls_key;
static int initial_area,attached;
static int dynamic_enabled;
static pthread_mutex_t records_mutex=PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t log_mutex=PTHREAD_MUTEX_INITIALIZER;
static unsigned log_srv_count,log_setup_count,log_video_count,log_render_count,log_cmd_count;
static unsigned log_video_rejected_count;
static unsigned log_mismatch_logged;
/* Negotiation evidence. The 2026-12-10 car drive spent the per-process caps (16 / 32) on stream SETUPs and
 * /info replays, so the SETUP that decides viewAreas never reached the log. Each CarPlay session now gets
 * its own budgets (log_new_session), and one hard per-process ceiling bounds the total. */
static unsigned log_neg_count,log_info_count,log_total;
#define DP_LOG_TOTAL_CAP 768u
static int last_video_valid,last_video_parsed,last_video_accepted,last_video_stream_changed;
static DPGeometry last_video_g;
static int last_render_mode=-1;
static uint64_t last_ack_gen,last_ack_ser;
typedef struct {uintptr_t object,words[15];} Delegate;
static Delegate servers[4],sessions[16];
static int dynamic_mode(void) {return __atomic_load_n(&dynamic_enabled,__ATOMIC_ACQUIRE);}
static __attribute__((format(printf,1,2))) void dp_log_info(const char *fmt,...) {
    typedef int (*LogV)(int,const char *,const char *,va_list);
    if (!native || !native->system_exports[2]) return;
    va_list args;va_start(args,fmt);
    ((LogV)(uintptr_t)native->system_exports[2])(4,"Gen5wDisplay",fmt,args);
    va_end(args);
}
/* One line from a per-session budget and from the per-process ceiling. */
static int log_take(unsigned *counter,unsigned cap) {
    int ok=0;
    pthread_mutex_lock(&log_mutex);
    if (*counter<cap && log_total<DP_LOG_TOTAL_CAP) {(*counter)++;log_total++;ok=1;}
    pthread_mutex_unlock(&log_mutex);
    return ok;
}
static void log_new_session(void) {
    pthread_mutex_lock(&log_mutex);
    log_srv_count=log_setup_count=log_neg_count=log_info_count=log_video_count=log_render_count=0;
    log_video_rejected_count=log_mismatch_logged=0;
    pthread_mutex_unlock(&log_mutex);
}
static int records_empty(void) {
    int empty=1;
    pthread_mutex_lock(&records_mutex);
    for (unsigned n=0;n<4;n++) if (servers[n].object) empty=0;
    for (unsigned n=0;n<16;n++) if (sessions[n].object) empty=0;
    pthread_mutex_unlock(&records_mutex);return empty;
}
typedef struct {
    DPFrameLabel packet,input,decoded,render;
    int packet_valid,input_valid,decoded_valid,in_render,crop_ok,local_called,queue_error;
    struct ScreenStats *screen;
} Local;
static uint64_t now_ms(void) {
    struct timespec t;
    if (clock_gettime(CLOCK_MONOTONIC,&t) || t.tv_sec<0 || t.tv_nsec<0 ||
        t.tv_nsec>=1000000000L || (uint64_t)t.tv_sec>UINT64_MAX/1000) return UINT64_MAX;
    return (uint64_t)t.tv_sec*1000+(unsigned long)t.tv_nsec/1000000;
}
static Local *local(void) {
    Local *l=pthread_getspecific(tls_key);
    if (!l) {
        l=calloc(1,sizeof(*l));
        if (l && pthread_setspecific(tls_key,l)) {free(l);l=0;}
    }
    return l;
}
static uintptr_t original(unsigned index) {return native?native->originals[index]:0;}
static uintptr_t record_get(Delegate *records,unsigned count,uintptr_t object,unsigned slot) {
    uintptr_t value=0;
    pthread_mutex_lock(&records_mutex);
    for (unsigned n=0;n<count;n++) if (records[n].object==object) {value=records[n].words[slot];break;}
    pthread_mutex_unlock(&records_mutex);return value;
}
static int record_set(Delegate *records,unsigned count,uintptr_t object,const uintptr_t *words,unsigned size) {
    int index=-1;
    pthread_mutex_lock(&records_mutex);
    for (unsigned n=0;n<count;n++) {
        if (records[n].object==object) {index=(int)n;break;}
        if (!records[n].object && index<0) index=(int)n;
    }
    if (index>=0) {records[index].object=object;memcpy(records[index].words,words,size*sizeof(*words));}
    pthread_mutex_unlock(&records_mutex);return index>=0;
}
static void record_remove(Delegate *records,unsigned count,uintptr_t object) {
    pthread_mutex_lock(&records_mutex);
    for (unsigned n=0;n<count;n++) if (records[n].object==object) memset(records+n,0,sizeof(*records));
    pthread_mutex_unlock(&records_mutex);
}
static DPRef get_key(DPRef dictionary,const char *name) {
    const DPCF *c=&native->cf;
    DPRef key=c->string_create(0,name,0x08000100),value=0;
    if (key) {value=c->dict_get(dictionary,key);c->release(key);}return value;
}
static int equal_key(DPRef key,const char *name) {
    const DPCF *c=&native->cf;int equal=0;
    DPRef expected=c->string_create(0,name,0x08000100);
    if (expected) {equal=c->equal(key,expected);c->release(expected);}return equal;
}
/* 1 when the array holds the string, 0 when it does not, -1 when it is not an array (or on failure). */
static int array_has(DPRef array,const char *name) {
    const DPCF *c=&native->cf;int found=0;
    if (!array || c->type_id(array)!=c->array_type) return -1;
    DPRef needle=c->string_create(0,name,0x08000100);
    if (!needle) return -1;
    int32_t n=c->array_count(array);
    for (int32_t i=0;i<n && i<64;i++) {
        DPRef value=c->array_get(array,i);
        if (value && c->type_id(value)==c->string_type && c->equal(value,needle)) {found=1;break;}
    }
    c->release(needle);return found;
}
static THUMB DPRef server_copy(void *server,DPRef key,DPRef qualifier,int *error,void *context) {
    typedef DPRef (*Copy)(void *,DPRef,DPRef,int *,void *);
    Copy fn=(Copy)record_get(servers,4,(uintptr_t)server,3);
    if (!fn) return 0;
    DPRef result=fn(server,key,qualifier,error,context);
    const DPCF *c=&native->cf;
    int dyn=dynamic_mode();
    int is_displays=equal_key(key,"displays");
    int is_ext=!is_displays && equal_key(key,"extendedFeatures");
    if (!is_displays && !is_ext) return result;
    int err=error?*error:0;
    uint32_t res_type=result?c->type_id(result):0;
    int32_t cnt=(res_type==c->array_type)?c->array_count(result):-1;
    if (is_ext) {
        if (log_take(&log_info_count,24))
            dp_log_info("srv_copy key=extendedFeatures err=%d type=%u cnt=%d va=%d dyn=%d",err,res_type,(int)cnt,
                        array_has(result,"viewAreas"),dyn);
        return result;
    }
    long long w=-1,h=-1;
    /* exp: dp_cf_views built the expanded display; us: the display UUID was stored for the session. */
    int uuid_ok=0,inj=0,exp=0,us=0;
    DPRef final_res=result;
    if (!err && cnt==1) {
        DPRef display=c->array_get(result,0);
        if (display && c->type_id(display)==c->dict_type) {
            int64_t val=0;
            DPRef vw=get_key(display,"widthPixels"),vh=get_key(display,"heightPixels");
            DPRef u=get_key(display,"uuid");
            if (vw && c->type_id(vw)==c->number_type && c->number_get(vw,4,&val)) w=(long long)val;
            if (vh && c->type_id(vh)==c->number_type && c->number_get(vh,4,&val)) h=(long long)val;
            uuid_ok=(u && c->type_id(u)==c->string_type)?1:0;
        }
        if (dyn && result) {
            DPRef expanded=dp_cf_views(c,display,initial_area);
            if (expanded) {
                exp=1;
                DPRef uuid=get_key(expanded,"uuid");
                DPRef array=c->array_create(0,0,c->array_values);
                if (array && uuid && (us=dp_session_uuid(&owner,uuid,now_ms()))) {
                    c->array_append(array,expanded);c->release(expanded);c->release(result);
                    final_res=array;inj=1;
                } else {
                    if (array) c->release(array);
                    c->release(expanded);
                }
            }
        }
    }
    if (log_take(&log_info_count,24))
        dp_log_info("srv_copy key=displays err=%d type=%u cnt=%d w=%lld h=%lld uuid_ok=%d exp=%d us=%d inj=%d area=%d dyn=%d",
                    err,res_type,(int)cnt,w,h,uuid_ok,exp,us,inj,initial_area,dyn);
    return final_res;
}
static THUMB void server_failed(void *server,int error,void *context) {
    typedef void (*Failed)(void *,int,void *);
    Failed fn=(Failed)record_get(servers,4,(uintptr_t)server,6);
    DPRef root;
    pthread_mutex_lock(&owner.mutex);root=owner.root;pthread_mutex_unlock(&owner.mutex);
    if (root && record_get(sessions,16,(uintptr_t)root,0)==(uintptr_t)context)
        dp_session_detach(&owner,root);
    if (fn) fn(server,error,context);
}
static THUMB void session_finalize(void *session,void *context) {
    typedef void (*Finalize)(void *,void *);
    Finalize fn=(Finalize)record_get(sessions,16,(uintptr_t)session,2);
    /* This callback is already at refcount zero: never retain its argument. */
    dp_session_detach(&owner,session);record_remove(sessions,16,(uintptr_t)session);
    if (fn) fn(session,context);
}
static THUMB void set_server(void *server,const uintptr_t *delegate) {
    typedef void (*Set)(void *,const uintptr_t *);
    uintptr_t copy[8];Set fn=(Set)original(DP_SERVER_DELEGATE);
    int dyn=dynamic_mode();
    int ok=(dyn && delegate && server && record_set(servers,4,(uintptr_t)server,delegate,8))?1:0;
    if (log_take(&log_srv_count,16)) dp_log_info("set_server ok=%d dyn=%d",ok,dyn);
    if (!ok) {
        fn(server,delegate);return;
    }
    memcpy(copy,delegate,sizeof(copy));copy[3]=(uintptr_t)server_copy;copy[6]=(uintptr_t)server_failed;
    fn(server,copy);
}
static THUMB void set_session(void *session,const uintptr_t *delegate) {
    typedef void (*Set)(void *,const uintptr_t *);
    uintptr_t copy[15];Set fn=(Set)original(DP_SESSION_DELEGATE);
    int dyn=dynamic_mode();
    int ok=(dyn && delegate && session && record_set(sessions,16,(uintptr_t)session,delegate,15))?1:0;
    if (!ok) {
        if (log_take(&log_srv_count,16)) dp_log_info("set_session gen=0 dyn=%d",dyn);
        fn(session,delegate);return;
    }
    memcpy(copy,delegate,sizeof(copy));copy[2]=(uintptr_t)session_finalize;
    fn(session,copy);
    uint64_t gen=dp_session_created(&owner,session);
    /* A new CarPlay session starts with fresh log budgets; the process-wide ceiling still applies. */
    log_new_session();
    if (log_take(&log_srv_count,16)) dp_log_info("set_session gen=%llu dyn=%d",(unsigned long long)gen,dyn);
}
static THUMB int setup(void *session,DPRef request,DPRef *response) {
    typedef int (*Setup)(void *,DPRef,DPRef *);
    int rc=((Setup)original(DP_SETUP_ENTRY))(session,request,response);
    const DPCF *c=&native->cf;
    int dyn=dynamic_mode();
    int resp_ok=(response && *response)?1:0;
    uint32_t ft=0,st=0;
    int fc=-1,sc=-1,views=-1;
    if (request && c->type_id(request)==c->dict_type) {
        DPRef feat=get_key(request,"features");
        if (feat) {ft=c->type_id(feat);if (ft==c->array_type) fc=(int)c->array_count(feat);}
        DPRef strm=get_key(request,"streams");
        if (strm) {st=c->type_id(strm);if (st==c->array_type) sc=(int)c->array_count(strm);}
        views=dp_cf_supports_views(c,request);
    }
    int root_match=0,has_uuid=0;uint64_t gen=0;
    pthread_mutex_lock(&owner.mutex);
    root_match=(owner.root==session)?1:0;
    has_uuid=owner.uuid?1:0;
    gen=owner.generation;
    pthread_mutex_unlock(&owner.mutex);
    int changed_ok=0,beg_ok=0;
    /* The offer is accepted whether or not the display UUID is known yet: SETUP may precede /info (the session
     * core and its test are built for that order, and 0.3.115 negotiated on the car this way). The 0.3.117
     * "&& has_uuid" gate refused every such SETUP and is the only change on this path since; 0.3.125/126 never
     * negotiated (setup lines of the later stream SETUPs show uuid=1, so the UUID arrived after the first
     * SETUP). Until /info supplies the UUID the session is suspended: frames are skipped and no command is
     * sent. dp_session_uuid resumes it; the wait ends at the transition deadline (classify_render) and the
     * managed controller drops input capture after DipoDisplayCoordinator.WAIT_LIMIT_MS. */
    if (dyn && !rc && views==0 && st==c->array_type && sc>0) {
        /* AirPlay stream SETUP precedes a recreated video stream even when DipoActivity
         * keeps its Surface alive (2026-12-14 19:18:28 / 19:49:56). */
        dp_session_stream_setup(&owner,session);
    }
    if (dyn && !rc && resp_ok && views==1) {
        DPRef changed=dp_cf_setup(c,request,*response);
        if (changed) {
            changed_ok=1;
            uint64_t now=now_ms();DPSnapshot snapshot;
            dp_session_snapshot(&owner,&snapshot);
            if (now!=UINT64_MAX && dp_session_begin(&owner,session,initial_area,now)) {
                beg_ok=1;
                DPRef old=*response;*response=changed;c->release(old);
                /* Layout may have changed while negotiating the initial advertised area. */
                dp_session_desire(&owner,snapshot.desired,now);
            } else c->release(changed);
        }
    }
    /* A SETUP that carries features (the negotiation decision) has its own budget; stream SETUPs repeat
     * with every audio prompt and must not use it up. */
    int offers=(ft!=0 || views!=0 || changed_ok || beg_ok);
    if (offers ? log_take(&log_neg_count,24) : log_take(&log_setup_count,12))
        dp_log_info("setup gen=%llu rc=%d dyn=%d root=%d uuid=%d ft=%u fc=%d views=%d st=%u sc=%d resp=%d chg=%d beg=%d",
                    (unsigned long long)gen,rc,dyn,root_match,has_uuid,ft,fc,views,st,sc,resp_ok,changed_ok,beg_ok);
    return rc;
}
/* Counters of one screen stream, on the stack of its own stock thread. */
struct ScreenStats {
    unsigned frames,gaps,worst,logged;
    uint64_t last;
    unsigned long received;
};
static int screen_teardowns;
int dp_display_screen_teardowns(void) {return __atomic_load_n(&screen_teardowns,__ATOMIC_ACQUIRE);}
/* Packets the car has received on the hotspot: tells a dead radio (none) from one starved connection. */
static unsigned long wifi_received(void) {
    char line[256];unsigned long packets=0;
    FILE *file=fopen("/proc/net/dev","r");
    if (!file) return 0;
    while (fgets(line,sizeof(line),file)) {
        char *name=strstr(line,"wlan0:");
        if (name) {sscanf(name+6,"%*u %lu",&packets);break;}
    }
    fclose(file);return packets;
}
static void screen_waiting(void *context) {((struct ScreenStats *)context)->received=wifi_received();}
static THUMB int screen_read(void *socket,size_t minimum,size_t maximum,unsigned char *buffer,
                             size_t *length,int flags,int timeout) {
    DPSocketRead stock=(DPSocketRead)(uintptr_t)native->socket_read;
    Local *l=local();
    struct ScreenStats *s=l?l->screen:0;
    if (!s || timeout!=DP_READ_SLICE) return stock(socket,minimum,maximum,buffer,length,flags,timeout);
    DPReadGap gap;uint64_t begin=now_ms();
    int rc=dp_read_patient(stock,socket,minimum,maximum,buffer,length,flags,&gap,screen_waiting,s);
    uint64_t end=now_ms();
    if (!rc) {s->frames++;s->last=end;}
    if (gap.slices) {
        s->gaps++;
        if (gap.longest>s->worst) s->worst=gap.longest;
        /* The stock 200 ms limit would have frozen the picture here. */
        if (rc || s->logged<40) {
            s->logged++;
            dp_log_info("screen.gap ms=%u longest=%u got=%u/%u wifi_rx=%lu rc=%d",(unsigned)(end-begin),
                        gap.longest*200,(unsigned)gap.length,(unsigned)minimum,wifi_received()-s->received,rc);
        }
    }
    return rc;
}
/* Runs for the life of one screen stream. The socket belongs to this thread and is deleted after it. */
static THUMB int screen_frames(void *screen,void *socket,int idle_seconds) {
    typedef int (*Frames)(void *,void *,int);
    Local *l=local();
    uintptr_t *slot=(uintptr_t *)((char *)socket+0x14);
    struct ScreenStats s;
    memset(&s,0,sizeof(s));
    int patient=l && socket && *slot==native->socket_read;
    if (patient) {l->screen=&s;*slot=(uintptr_t)screen_read;}
    uint64_t begin=now_ms();
    dp_log_info("screen.stream start patient=%d idle_s=%d",patient,idle_seconds);
    int rc=((Frames)original(DP_FRAMES_ENTRY))(screen,socket,idle_seconds);
    if (patient) {l->screen=0;*slot=native->socket_read;}
    uint64_t end=now_ms();
    dp_log_info("screen.stream end rc=%d ms=%u reads=%u gaps=%u worst=%u last_ms=%d",rc,(unsigned)(end-begin),
                s.frames,s.gaps,s.worst*200,s.last?(int)(end-s.last):-1);
    return rc;
}
static THUMB void teardown(void *session,DPRef params,int reason,unsigned char *done) {
    typedef void (*TearDown)(void *,DPRef,int,unsigned char *);
    /* Stock _ScreenTearDown joins the screen thread and clears this flag (session+0x16c0+0x18). */
    const volatile uint32_t *thread=(const volatile uint32_t *)((char *)session+0x16d8);
    int had_screen=*thread!=0;
    unsigned char observed=0;
    ((TearDown)original(DP_TEARDOWN_ENTRY))(session,params,reason,done?done:&observed);
    int finished=done?*done:observed;
    if (had_screen && (finished || !*thread)) {
        __atomic_add_fetch(&screen_teardowns,1,__ATOMIC_RELEASE);
        dp_log_info("screen.teardown session_end=%d reason=%d",finished!=0,reason);
    }
    if (finished && dynamic_mode()) dp_session_detach(&owner,session);
}
/* The original core's opcode-1 caller owns screen in r6, not an argument.
 * Preserve AAPCS 8-byte stack alignment and pass saved caller LR as argument5.
 * A compiler-generated C wrapper cannot make this r6 capture guarantee. */
__attribute__((used,visibility("hidden"),noinline))
int dp_width_height_body(void *stream,int width,int height,void *screen,uintptr_t caller) {
    typedef int (*Setter)(void *,int,int);
    int dyn=dynamic_mode();
    uintptr_t caller_off=(caller&~1u)-native->modules[1].base;
    int caller_ok=((caller&~1u)==native->modules[1].base+0x14b76);
    if (dyn && caller_ok && dp_memory_range((uintptr_t)screen+0x38,128,1)) {
        DPGeometry g;memset(&g,0,sizeof(g));
        int parsed=dp_parse_config((const unsigned char *)screen+0x38,128,&g);
        DPSnapshot before;dp_session_snapshot(&owner,&before);
        int stream_changed=before.stream && before.stream!=(uintptr_t)stream;
        int accepted=dp_session_header(&owner,(uintptr_t)stream,(const unsigned char *)screen+0x38,128,now_ms());
        int changed=0,do_log=0;
        pthread_mutex_lock(&log_mutex);
        if (!last_video_valid || parsed!=last_video_parsed || accepted!=last_video_accepted ||
            stream_changed!=last_video_stream_changed ||
            memcmp(&g,&last_video_g,sizeof(g))) {
            last_video_valid=1;last_video_parsed=parsed;last_video_accepted=accepted;last_video_g=g;
            last_video_stream_changed=stream_changed;
            changed=1;
        }
        unsigned *budget=accepted?&log_video_count:&log_video_rejected_count;
        /* Animated intermediate widths exhausted the log before the target header arrived. */
        if (changed && *budget<32 && log_total<DP_LOG_TOTAL_CAP) {(*budget)++;log_total++;do_log=1;}
        pthread_mutex_unlock(&log_mutex);
        if (do_log) {
            DPSnapshot snap;dp_session_snapshot(&owner,&snap);
            dp_log_info("video gen=%llu ser=%llu parsed=%d acc=%d neg=%d ph=%d pend=%d coded=%ux%u rect=%u,%u,%u,%u stream_changed=%d",
                        (unsigned long long)snap.generation,(unsigned long long)snap.serial,
                        parsed,accepted,snap.negotiated,snap.phase,snap.pending,
                        g.coded_w,g.coded_h,g.x,g.y,g.w,g.h,stream_changed);
        }
    } else if (dyn && !caller_ok) {
        int do_log=0;
        pthread_mutex_lock(&log_mutex);
        if (!log_mismatch_logged && log_total<DP_LOG_TOTAL_CAP) {log_mismatch_logged=1;log_total++;do_log=1;}
        pthread_mutex_unlock(&log_mutex);
        if (do_log) dp_log_info("video caller_mismatch off=0x%x",(unsigned int)caller_off);
    }
    return ((Setter)original(DP_WIDTH_HEIGHT))(stream,width,height);
}
__attribute__((naked,target("thumb"),noinline)) static int width_height(
    void *stream __attribute__((unused)),int width __attribute__((unused)),int height __attribute__((unused))) {
    __asm__ volatile("push {r4, lr}\nsub sp, sp, #8\nstr lr, [sp]\nmov r3, r6\n"
                     "bl dp_width_height_body\nadd sp, sp, #8\npop {r4, pc}\n");
}
static THUMB int process_data(void *stream,const void *data,size_t size,uint64_t ticks,
                               void *options,void *completion,void *context) {
    typedef int (*Process)(void *,const void *,size_t,uint64_t,void *,void *,void *);
    if (!dynamic_mode()) return ((Process)original(DP_PROCESS_DATA))(stream,data,size,ticks,options,completion,context);
    Local *l=local();DPFrameLabel previous;int valid=0;
    if (l) {previous=l->packet;valid=l->packet_valid;
        l->packet_valid=dp_session_label(&owner,(uintptr_t)stream,&l->packet,now_ms());}
    int rc=((Process)original(DP_PROCESS_DATA))(stream,data,size,ticks,options,completion,context);
    if (l) {l->packet=previous;l->packet_valid=valid;}return rc;
}
static THUMB void *packet_copy(void *destination,const void *source,size_t size) {
    typedef void *(*Copy)(void *,const void *,size_t);
    uintptr_t caller=(uintptr_t)__builtin_return_address(0);
    void *result=((Copy)original(DP_PACKET_COPY))(destination,source,size);
    if (dynamic_mode() && (caller&~1u)==native->modules[3].base+0x8e96) {
        Local *l=local();
        pthread_mutex_lock(&owner.mutex);
        dp_packet_put(&owner.provenance,(uintptr_t)destination,size,l && l->packet_valid?&l->packet:0);
        pthread_mutex_unlock(&owner.mutex);
    }
    return result;
}
static THUMB uintptr_t vpu_info(int op,void *control,void *record,void *metadata,
                                 int fps,int flag,void *instance) {
    typedef uintptr_t (*VPU)(int,void *,void *,void *,int,int,void *);
    if (!dynamic_mode()) return ((VPU)original(DP_VPU_INFO))(op,control,record,metadata,fps,flag,instance);
    Local *l=local();
    uintptr_t rc=((VPU)original(DP_VPU_INFO))(op,control,record,metadata,fps,flag,instance);
    pthread_mutex_lock(&owner.mutex);
    if (op==0 || op==3) dp_decoder_reset(&owner.provenance,(uintptr_t)control);
    else if (metadata && op==1)
        dp_decoder_put(&owner.provenance,(uintptr_t)control,*(int *)metadata,l && l->input_valid?&l->input:0);
    else if (metadata && op==2 && l)
        l->decoded_valid=dp_decoder_take(&owner.provenance,(uintptr_t)control,*(int *)metadata,
                                          record && *(uintptr_t *)record,&l->decoded);
    pthread_mutex_unlock(&owner.mutex);return rc;
}
static THUMB int decode(void *decoder,void *input,void *output,void *result) {
    typedef int (*Decode)(void *,void *,void *,void *);
    if (!dynamic_mode()) return ((Decode)original(DP_DECODE_ENTRY))(decoder,input,output,result);
    Local *l=local();DPFrameLabel saved;int valid=0;
    if (l) {
        saved=l->input;valid=l->input_valid;l->input_valid=0;l->decoded_valid=0;
        if (input) {
            uintptr_t data=*(uintptr_t *)input;int size=*((int *)input+1);
            pthread_mutex_lock(&owner.mutex);
            if (size>0) l->input_valid=dp_packet_get(&owner.provenance,data,(size_t)size,&l->input);
            pthread_mutex_unlock(&owner.mutex);
        }
    }
    int rc=((Decode)original(DP_DECODE_ENTRY))(decoder,input,output,result);
    if (l) {
        if (!output || *((uint32_t *)output+8)!=l->decoded.geometry.coded_w ||
            *((uint32_t *)output+9)!=l->decoded.geometry.coded_h) l->decoded_valid=0;
        l->input=saved;l->input_valid=valid;
    }
    return rc;
}
/* RendererIf::_setCrop(int,int,int,int), not SetConfig(index,rect*).
 * The fifth argument is on the ARM stack; preserve all four coordinates even
 * when dynamic rendering is inactive. Stock converts inclusive ends to +1. */
static THUMB int crop(void *renderer,int left,int top,int right,int bottom) {
    typedef int (*Crop)(void *,int,int,int,int);
    Local *l=dynamic_mode()?local():0;
    if (l && l->in_render) {
        const DPGeometry *g=&l->render.geometry;
        left=(int)g->x;top=(int)g->y;
        right=(int)(g->x+g->w-1);bottom=(int)(g->y+g->h-1);
    }
    int rc=((Crop)original(DP_CROP_ENTRY))(renderer,left,top,right,bottom);
    if (l && l->in_render && rc) l->crop_ok=0;
    return rc;
}
static THUMB int render_local(void *renderer,void *buffer,int64_t timestamp) {
    typedef int (*RenderLocal)(void *,void *,int64_t);
    Local *l=dynamic_mode()?local():0;
    if (l && l->in_render) {
        l->local_called=1;
        const DPGeometry *g=&l->render.geometry;
        /* Render may replace or reconfigure the producer. Apply the active
         * area to the live producer immediately before its queue operation. */
        if (!renderer || !*(const uintptr_t *)renderer ||
            crop(renderer,(int)g->x,(int)g->y,
                 (int)(g->x+g->w-1),(int)(g->y+g->h-1))) l->crop_ok=0;
    }
    return ((RenderLocal)original(DP_RENDER_LOCAL_ENTRY))(renderer,buffer,timestamp);
}
static THUMB int render_log(int priority,const char *tag,const char *format,...) {
    typedef int (*LogV)(int,const char *,const char *,va_list);
    uintptr_t caller=(uintptr_t)__builtin_return_address(0);Local *l=dynamic_mode()?local():0;
    if (l && l->in_render && (caller&~1u)==native->modules[3].base+0x7324) l->queue_error=1;
    va_list args;va_start(args,format);
    int rc=((LogV)(uintptr_t)native->system_exports[2])(priority,tag,format,args);
    va_end(args);return rc;
}
enum { DP_RENDER_BASELINE=0, DP_RENDER_DYNAMIC=1, DP_RENDER_SKIP=2 };
static int classify_render(const Local *l,const void *renderer,uint64_t now,
                           uint64_t *out_gen,uint64_t *out_ser,int *out_ph,int *out_neg,int *out_win,int *out_same,uintptr_t *out_jw,uintptr_t *out_rw) {
    int mode=DP_RENDER_BASELINE;
    pthread_mutex_lock(&owner.mutex);
    *out_gen=owner.generation;*out_ser=owner.state.serial;
    *out_ph=owner.state.phase;*out_neg=owner.negotiated;
    /* The renderer's first word is the ANativeWindow it draws into. The vendor
     * stack wraps the Java Surface itself, so that pointer is NOT the one
     * ANativeWindow_fromSurface returned to the Java binding: requiring equality
     * made win=0 on every car run (never one win=1 in 0.3.115 logs), skipped
     * every frame during the 5 s wait (black) and then failed the negotiation.
     * Crop is re-applied to the live renderer on every frame, so liveness is the
     * condition: Java holds a visible Surface and the renderer has a window. */
    *out_win=(owner.window && renderer && *(const uintptr_t *)renderer)?1:0;
    *out_same=(*out_win && *(const uintptr_t *)renderer==owner.window)?1:0;
    *out_jw=owner.window;*out_rw=renderer?*(const uintptr_t *)renderer:0;
    /* Once a dynamic frame has been presented, a command timeout is not
     * evidence that the phone changed back to the stock canvas. Keep the
     * queued image until a verified recovery generation; release new buffers
     * instead of drawing a different coded canvas into the retained view. */
    int retain_presented=owner.root && owner.negotiated && owner.state.committed>=0;
    if (retain_presented && owner.state.phase==DP_FAILED) mode=DP_RENDER_SKIP;
    if (owner.root && owner.negotiated &&
        (owner.state.phase==DP_WAITING || owner.state.phase==DP_COMMITTED)) {
        if (owner.suspended) {
            /* SETUP may precede /info: frames are skipped until the display UUID arrives, but that wait ends at the
             * transition deadline (stock frames, then Java drops managed control) instead of a black screen. */
            if (dp_session_uuid_wait_ok_locked(&owner,now)) mode=DP_RENDER_SKIP;
            else {*out_ph=owner.state.phase;mode=retain_presented?DP_RENDER_SKIP:DP_RENDER_BASELINE;}
        } else if (now==UINT64_MAX || !dp_tick(&owner.state,owner.generation,now)) {
            *out_ph=owner.state.phase;
            mode=retain_presented?DP_RENDER_SKIP:DP_RENDER_BASELINE;
        } else if (l && l->decoded_valid && *out_win &&
                   l->decoded.generation==owner.generation &&
                   l->decoded.serial==owner.state.serial &&
                   !memcmp(&l->decoded,&owner.header,sizeof(l->decoded))) {
            mode=DP_RENDER_DYNAMIC;
        } else {
            mode=DP_RENDER_SKIP;
        }
    }
    pthread_mutex_unlock(&owner.mutex);
    return mode;
}
static THUMB int render(void *renderer,uint32_t y,uint32_t u,uint32_t v,int flag,
                         int64_t timestamp,void *private_buffer) {
    typedef int (*Render)(void *,uint32_t,uint32_t,uint32_t,int,int64_t,void *);
    typedef int (*Skip)(void *,void *);
    uintptr_t caller=(uintptr_t)__builtin_return_address(0);Local *l=local();
    Render fn=(Render)original(DP_RENDER_ENTRY);
    if (!dynamic_mode() || (caller&~1u)!=native->modules[3].base+0x8ba6)
        return fn(renderer,y,u,v,flag,timestamp,private_buffer);
    int dec=l?l->decoded_valid:0;
    uint64_t rg=0,rser=0;int rph=0,rneg=0,rwin=0,rsame=0;uintptr_t rjw=0,rrw=0;
    int mode=classify_render(l,renderer,now_ms(),&rg,&rser,&rph,&rneg,&rwin,&rsame,&rjw,&rrw);
    int do_log=0;
    pthread_mutex_lock(&log_mutex);
    if (mode!=last_render_mode && log_render_count<32) {last_render_mode=mode;log_render_count++;do_log=1;}
    pthread_mutex_unlock(&log_mutex);
    if (do_log) dp_log_info("render mode=%d gen=%llu ser=%llu ph=%d neg=%d dec=%d win=%d same=%d jw=%p rw=%p",
                            mode,(unsigned long long)rg,(unsigned long long)rser,rph,rneg,dec,rwin,rsame,
                            (void *)rjw,(void *)rrw);
    if (mode==DP_RENDER_BASELINE) {
        if (l) l->decoded_valid=0;
        return fn(renderer,y,u,v,flag,timestamp,private_buffer);
    }
    if (mode==DP_RENDER_SKIP)
        return ((Skip)(native->modules[3].base+0x703d))(renderer,private_buffer);
    l->render=l->decoded;l->in_render=1;l->crop_ok=1;l->local_called=l->queue_error=0;
    const DPGeometry *g=&l->render.geometry;
    int rc=fn(renderer,y,u,v,flag,timestamp,private_buffer);l->in_render=0;
    if (!rc && l->crop_ok && l->local_called && !l->queue_error) {
        uint64_t now=now_ms();
        dp_session_ack(&owner,&l->render,DP_CROP,now);dp_session_ack(&owner,&l->render,DP_FRAME,now);
        int log_ack=0;
        pthread_mutex_lock(&log_mutex);
        if ((l->render.generation!=last_ack_gen || l->render.serial!=last_ack_ser) && log_render_count<32) {
            last_ack_gen=l->render.generation;last_ack_ser=l->render.serial;log_render_count++;log_ack=1;
        }
        pthread_mutex_unlock(&log_mutex);
        if (log_ack) dp_log_info("ack gen=%llu ser=%llu w=%u h=%u",
                                 (unsigned long long)l->render.generation,
                                 (unsigned long long)l->render.serial,g->w,g->h);
    } else {
        int log_skip=0;
        pthread_mutex_lock(&log_mutex);
        if ((l->render.generation!=last_ack_gen || l->render.serial!=last_ack_ser) && log_render_count<32) {
            log_render_count++;log_skip=1;
        }
        pthread_mutex_unlock(&log_mutex);
        if (log_skip) dp_log_info("ack.skip gen=%llu ser=%llu rc=%d crop=%d loc=%d qerr=%d",
                                  (unsigned long long)l->render.generation,
                                  (unsigned long long)l->render.serial,
                                  rc,l->crop_ok,l->local_called,l->queue_error);
    }
    l->decoded_valid=0;return rc;
}
int dp_display_targets(uint32_t out[DP_HOOK_COUNT]) {
    if (!out) return 0;
    uintptr_t targets[DP_HOOK_COUNT]={(uintptr_t)set_server,(uintptr_t)set_session,(uintptr_t)width_height,
        (uintptr_t)process_data,(uintptr_t)packet_copy,(uintptr_t)vpu_info,(uintptr_t)render_log,
        (uintptr_t)crop,(uintptr_t)setup,(uintptr_t)render_local,(uintptr_t)render,(uintptr_t)decode,
        (uintptr_t)teardown,(uintptr_t)screen_frames};
    for (unsigned n=0;n<DP_HOOK_COUNT;n++) {
        if (!(targets[n]&1)) return 0;out[n]=(uint32_t)targets[n];
    }
    return 1;
}
int dp_display_attach(DPNativePrepared *p,int area) {
    if (attached || !p || p->status!=1 || (area!=0 && area!=1)) return 0;
    for (unsigned n=0;n<DP_HOOK_COUNT;n++) if (!p->originals[n]) return 0;
    if (!dp_session_init(&owner,&p->cf,area) || pthread_key_create(&tls_key,free)) return 0;
    native=p;initial_area=area;attached=1;
    __atomic_store_n(&dynamic_enabled,1,__ATOMIC_RELEASE);return 1;
}
int dp_display_snapshot(DPSnapshot *out) {
    if (!attached || !out) return 0;dp_session_snapshot(&owner,out);return 1;
}
int dp_display_before_create(int area) {
    int ok=0;
    if (!attached || (area!=0 && area!=1)) return 0;
    pthread_mutex_lock(&owner.mutex);
    if (!owner.root && !owner.uuid && !owner.leases && records_empty()) {
        initial_area=area;owner.desired=area;
        __atomic_store_n(&dynamic_enabled,1,__ATOMIC_RELEASE);ok=1;
    }
    pthread_mutex_unlock(&owner.mutex);
    if (ok) {
        pthread_mutex_lock(&log_mutex);
        last_video_valid=0;last_render_mode=-1;
        pthread_mutex_unlock(&log_mutex);
    }
    return ok;
}
int dp_display_legacy(void) {
    int ok=0;
    if (!attached) return 0;
    pthread_mutex_lock(&owner.mutex);
    if (!owner.root && !owner.uuid && !owner.leases && !owner.window && records_empty()) {
        __atomic_store_n(&dynamic_enabled,0,__ATOMIC_RELEASE);ok=1;
    }
    pthread_mutex_unlock(&owner.mutex);return ok;
}
int dp_display_surface(uintptr_t window,uint64_t epoch,uintptr_t *old_window) {
    return attached?dp_session_surface(&owner,window,epoch,now_ms(),old_window):0;
}
int dp_display_desire(int area) {
    return attached?dp_session_desire(&owner,area,now_ms()):0;
}
int dp_display_layout(const DPFrameLabel *label,int width,int height) {
    if (!attached || !label || width!=(int)label->geometry.w || height!=(int)label->geometry.h) return 0;
    return dp_session_ack(&owner,label,DP_LAYOUT,now_ms());
}
int dp_display_touch(uint64_t generation,uint64_t serial,float x,float y,float *sx,float *sy) {
    uint64_t now=now_ms();
    return attached && now!=UINT64_MAX?dp_session_touch(&owner,generation,serial,now,x,y,sx,sy):0;
}
int dp_display_input(uint64_t generation,uint64_t serial,float x,float y,int press,
                        DPSendTouch send,void *context) {
    DPInputLease lease;uint64_t now=now_ms();
    if (!attached || !send || now==UINT64_MAX ||
        !dp_session_input_begin(&owner,&lease,generation,serial,now,x,y,press)) return 0;
    int status=send(context,lease.x,lease.y,press);
    dp_session_input_done(&owner,&lease,status);return status==0;
}
int dp_display_poll(void) {
    typedef int (*Send)(void *,DPRef,void *,void *);
    DPCommandLease lease;uint64_t now=now_ms();
    if (!attached || now==UINT64_MAX || !dp_session_command(&owner,&lease,now)) return 0;
    DPRef command=dp_cf_command(&native->cf,lease.uuid,lease.area);
    Send send=(Send)(uintptr_t)native->send_command;
    int status=command && send?send(lease.session,command,0,0):-1;
    if (command) native->cf.release(command);
    int do_log=0;
    pthread_mutex_lock(&log_mutex);
    if (log_cmd_count<32) {log_cmd_count++;do_log=1;}
    pthread_mutex_unlock(&log_mutex);
    if (do_log) dp_log_info("cmd gen=%llu ser=%llu area=%d status=%d",
                            (unsigned long long)lease.generation,(unsigned long long)lease.serial,lease.area,status);
    dp_session_command_done(&owner,&lease,status);return status? -1:1;
}
int dp_display_before_delete(void) {return attached?dp_session_before_delete(&owner):1;}
void dp_display_after_delete(void) {
    if (!attached) return;
    pthread_mutex_lock(&records_mutex);memset(servers,0,sizeof(servers));memset(sessions,0,sizeof(sessions));
    pthread_mutex_unlock(&records_mutex);
}
#endif
