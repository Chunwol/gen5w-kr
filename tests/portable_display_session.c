#include "../tools/portable/dalvik/display/display_session.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

typedef struct {int references;} Ref;
static DPSession owner;
static unsigned releases;
static DPRef retain(DPRef v) {Ref *r=v;assert(r && r->references>0);r->references++;return v;}
static void release(DPRef v) {
    Ref *r=v;DPSnapshot snapshot;
    assert(r && r->references>0);r->references--;releases++;
    /* A CF finalizer can synchronously re-enter the owner. Never release under
     * its mutex, and publish the detached/new root before the finalizer. */
    dp_session_snapshot(&owner,&snapshot);
}
static void header(unsigned char *raw,int coded,int active) {
    float values[6]={(float)coded,720,0,0,(float)active,720};
    memset(raw,0,128);memcpy(raw+0x10,values,8);memcpy(raw+0x20,values+2,16);
}
int main(void) {
    DPCF cf;Ref a={1},b={1},uuid={1};DPSnapshot snap;
    unsigned char raw[128];DPFrameLabel first,newer;DPCommandLease lease;
    DPInputLease input;
    uintptr_t old_window=0;
    float x=-1,y=-1;
    memset(&cf,0,sizeof(cf));cf.retain=retain;cf.release=release;
    assert(dp_session_init(&owner,&cf,1));
    assert(dp_session_surface(&owner,0x9000,1,90,&old_window) && !old_window);
    assert(!dp_session_init(0,&cf,1));
    assert(!dp_session_begin(&owner,&a,1,100));
    assert(dp_session_created(&owner,&a)==1 && a.references==2);
    assert(dp_session_created(&owner,&a)==1 && a.references==2);  /* duplicate callback */
    assert(dp_session_begin(&owner,&a,1,100));  /* SETUP acceptance must survive a later /info display UUID */
    assert(owner.feature_offered==1 && owner.offer_area==1);
    assert(dp_session_uuid(&owner,&uuid,100) && uuid.references==2);
    assert(dp_session_begin(&owner,&a,1,100));
    assert(dp_session_begin(&owner,&a,1,101));  /* repeated audio SETUP must not reset */
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x1234,raw,128,102));
    assert(dp_session_label(&owner,0x1234,&first,103));
    assert(first.generation==1 && first.serial==1 && first.geometry.w==1280);
    assert(!dp_session_label(&owner,0x9876,&newer,103));
    assert(!dp_session_touch(&owner,1,1,104,10,20,&x,&y));
    assert(!dp_session_ack(&owner,&first,DP_FRAME,104));
    assert(!dp_session_ack(&owner,&first,DP_CROP,104));
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,104));
    assert(dp_session_touch(&owner,1,1,104,1279,719,&x,&y) && x==1279 && y==719);
    assert(dp_session_input_begin(&owner,&input,1,1,104,1279,719,1));
    assert(input.x==1279 && input.y==719 && a.references==3);
    assert(!dp_session_before_delete(&owner));
    dp_session_input_done(&owner,&input,0);
    assert(dp_session_desire(&owner,0,105));
    assert(!dp_session_touch(&owner,1,1,105,10,20,&x,&y));
    assert(!dp_session_command(&owner,&lease,105)); /* must lift before changing area */
    assert(dp_session_input_begin(&owner,&input,1,1,105,-999,-999,0));
    assert(input.x==1279 && input.y==719); /* lift uses last accepted source point */
    dp_session_input_done(&owner,&input,-1); /* failed HID lift may not unlock command */
    assert(!dp_session_command(&owner,&lease,105));
    assert(dp_session_input_begin(&owner,&input,1,1,105,0,0,0));
    dp_session_input_done(&owner,&input,0);
    assert(dp_session_command(&owner,&lease,106));
    assert(lease.session==&a && lease.uuid==&uuid && lease.generation==1 &&
            lease.serial==2 && lease.area==0 && a.references==3 && uuid.references==3);
    assert(!dp_session_before_delete(&owner));  /* managed caller MUST serialize */
    assert(!dp_session_command(&owner,&(DPCommandLease){0},107));
    assert(!dp_session_header(&owner,0x1234,raw,128,108));  /* old split config */
    assert(!dp_session_label(&owner,0x1234,&newer,108));
    header(raw,1920,1920);
    assert(dp_session_header(&owner,0x1234,raw,128,109));
    assert(dp_session_label(&owner,0x1234,&newer,109) && newer.serial==2);
    dp_session_snapshot(&owner,&snap);assert(!snap.frame_ready);
    assert(!dp_session_ack(&owner,&first,DP_FRAME,110));
    assert(!dp_session_ack(&owner,&newer,DP_CROP,110));
    dp_session_snapshot(&owner,&snap);assert(!snap.frame_ready);
    assert(!dp_session_ack(&owner,&newer,DP_FRAME,109)); /* renderer sample captured before the crop observer */
    dp_session_snapshot(&owner,&snap);assert(snap.frame_ready && snap.phase==DP_WAITING);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,111));
    assert(dp_session_label(&owner,0x1234,&newer,110)); /* stale sample after the full view was committed */
    dp_session_snapshot(&owner,&snap);assert(snap.frame_ready && snap.phase==DP_COMMITTED);
    assert(dp_session_touch(&owner,1,2,111,1919,719,&x,&y) && x==1919 && y==719);
    assert(!dp_session_touch(&owner,1,2,111,1920,719,&x,&y));
    /* Owner-queue full teardown during SendCommand must not wait on sender. */
    assert(dp_session_detach(&owner,&a));
    assert(owner.feature_offered==0);
    assert(a.references==2);
    assert(!dp_session_touch(&owner,1,2,111,1919,719,&x,&y));
    dp_session_command_done(&owner,&lease,0);  /* no call while mutex held */
    assert(!lease.session && a.references==1 && uuid.references==2);
    assert(dp_session_created(&owner,&b)==2 && b.references==2);
    assert(dp_session_begin(&owner,&b,1,120));
    assert(!dp_session_ack(&owner,&newer,DP_FRAME,121));
    assert(!dp_session_detach(&owner,&a));  /* old finalizer must not detach B */
    assert(b.references==2);
    header(raw,1280,1280);
    assert(dp_session_header(&owner,0x5678,raw,128,122));
    assert(dp_session_label(&owner,0x5678,&newer,122) && newer.generation==2);
    assert(!dp_session_ack(&owner,&newer,DP_LAYOUT,123));
    assert(!dp_session_ack(&owner,&newer,DP_FRAME,123));
    assert(dp_session_ack(&owner,&newer,DP_CROP,123));
    assert(dp_session_desire(&owner,0,124));
    assert(dp_session_command(&owner,&lease,125));
    dp_session_command_done(&owner,&lease,-1);
    dp_session_snapshot(&owner,&snap);
    assert(snap.phase==DP_FAILED);
    assert(!dp_session_label(&owner,0x5678,&first,126));
    assert(dp_session_before_delete(&owner));
    assert(owner.feature_offered==0);
    assert(b.references==1 && uuid.references==1);
    assert(dp_session_created(&owner,&a)==3);
    assert(dp_session_uuid(&owner,&uuid,200));
    assert(dp_session_begin(&owner,&a,0,200));
    assert(!dp_session_label(&owner,0x1234,&first,5200));  /* timeout without header */
    dp_session_snapshot(&owner,&snap);assert(snap.phase==DP_FAILED);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    assert(dp_session_created(&owner,&b)==4);
    assert(dp_session_uuid(&owner,&uuid,6000) && dp_session_begin(&owner,&b,1,6000));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x5678,raw,128,6001));
    assert(dp_session_label(&owner,0x5678,&first,6001));
    dp_session_ack(&owner,&first,DP_FRAME,6002);
    dp_session_ack(&owner,&first,DP_CROP,6002);
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,6002));
    assert(dp_session_surface(&owner,0,2,6003,&old_window) && old_window==0x9000);
    assert(!dp_session_touch(&owner,4,1,6003,10,10,&x,&y));
    assert(!dp_session_label(&owner,0x5678,&newer,6003)); /* no bound native window */
    assert(!dp_session_command(&owner,&lease,90000)); /* hidden Activity isn't a failed phone */
    assert(dp_session_header(&owner,0x5678,raw,128,90001));
    dp_session_snapshot(&owner,&snap);assert(snap.phase==DP_WAITING);
    old_window=0xeeee;
    assert(!dp_session_surface(&owner,0x9001,2,90002,&old_window) && old_window==0xeeee);
    assert(dp_session_surface(&owner,0x9001,3,90002,&old_window) && !old_window);
    assert(!dp_session_ack(&owner,&first,DP_FRAME,90002));
    assert(dp_session_label(&owner,0x5678,&newer,90002) && newer.serial==3);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,90002));
    assert(!dp_session_ack(&owner,&newer,DP_FRAME,90002));
    assert(dp_session_input_begin(&owner,&input,4,3,90002,10,10,1));
    dp_session_input_done(&owner,&input,0);
    assert(dp_session_surface(&owner,0,4,90003,&old_window) && old_window==0x9001);
    assert(!dp_session_input_begin(&owner,&input,4,3,90003,10,10,1));
    assert(dp_session_input_begin(&owner,&input,4,3,90003,0,0,0));
    dp_session_input_done(&owner,&input,0);
    assert(dp_session_before_delete(&owner) && b.references==1 && uuid.references==1);
    /* Control SETUP may precede /info. Keep its feature acknowledgement,
     * suspend frame/input and timeout until a real display UUID is available. */
    assert(dp_session_created(&owner,&a)==5);
    assert(dp_session_surface(&owner,0x9002,5,90004,&old_window) && !old_window);
    assert(dp_session_begin(&owner,&a,1,90005));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x8888,raw,128,90006)); /* cache config, not presentation */
    first=owner.header;
    assert(!dp_session_ack(&owner,&first,DP_FRAME,90006));
    assert(!dp_session_ack(&owner,&first,DP_CROP,90006));
    assert(!dp_session_ack(&owner,&first,DP_LAYOUT,90006));
    assert(!dp_session_command(&owner,&lease,180000));
    assert(!dp_session_label(&owner,0x8888,&first,180000));
    assert(!dp_session_touch(&owner,5,1,180000,10,10,&x,&y));
    assert(dp_session_desire(&owner,0,180000));
    assert(dp_session_uuid(&owner,&uuid,180000));
    assert(!dp_session_uuid(&owner,&uuid,179999)); /* clock rollback */
    /* The phone need not repeat the one configuration header after /info. */
    assert(dp_session_label(&owner,0x8888,&first,180001));
    dp_session_ack(&owner,&first,DP_FRAME,180002);
    dp_session_ack(&owner,&first,DP_CROP,180002);
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,180002));
    assert(dp_session_command(&owner,&lease,180003) && lease.area==0);
    dp_session_command_done(&owner,&lease,0);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* The initial area is offered, not commanded: the deadline restarts once at
     * the phone's first usable config (SETUP and first frame can be seconds
     * apart) and a repeated config never extends it again. */
    assert(dp_session_created(&owner,&a)==6);
    assert(dp_session_surface(&owner,0x9003,6,199000,&old_window) && old_window==0x9002);
    assert(dp_session_uuid(&owner,&uuid,199500));
    assert(dp_session_begin(&owner,&a,1,200000));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x7777,raw,128,203000)); /* 3 s after SETUP */
    assert(dp_session_header(&owner,0x7777,raw,128,207000)); /* must not re-arm */
    assert(dp_session_label(&owner,0x7777,&first,207999));
    assert(!dp_session_label(&owner,0x7777,&first,208000));  /* 203000 + 5000 */
    assert(owner.state.phase==DP_FAILED);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* Without any config the original SETUP deadline still applies. */
    assert(dp_session_created(&owner,&a)==7);
    assert(dp_session_surface(&owner,0x9004,7,209000,&old_window) && old_window==0x9003);
    assert(dp_session_uuid(&owner,&uuid,209500));
    assert(dp_session_begin(&owner,&a,1,210000));
    assert(!dp_session_label(&owner,0x7777,&first,215000));
    assert(owner.state.phase==DP_FAILED);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* SETUP before /info with a bound Surface: frames are skipped only until the transition deadline, so a
     * display UUID that never arrives ends in stock frames, not in a black screen for ever. */
    assert(dp_session_created(&owner,&a)==8);
    assert(dp_session_surface(&owner,0x9005,8,300000,&old_window) && old_window==0x9004);
    assert(dp_session_begin(&owner,&a,1,300100));
    assert(owner.suspended && !owner.uuid && owner.window==0x9005);
    pthread_mutex_lock(&owner.mutex);
    assert(dp_session_uuid_wait_ok_locked(&owner,304999));     /* inside 300100 + 5000 */
    assert(owner.state.phase==DP_WAITING);
    assert(!dp_session_uuid_wait_ok_locked(&owner,305100));    /* deadline reached: render stock frames */
    assert(owner.state.phase==DP_FAILED);
    assert(!dp_session_uuid_wait_ok_locked(&owner,305200));    /* and it stays given up */
    pthread_mutex_unlock(&owner.mutex);
    assert(dp_session_before_delete(&owner) && a.references==1);
    /* The UUID arrives in time: the session resumes with a fresh deadline and nothing times out meanwhile. */
    assert(dp_session_created(&owner,&b)==9);
    assert(dp_session_surface(&owner,0x9006,9,310000,&old_window) && old_window==0x9005);
    assert(dp_session_begin(&owner,&b,1,310100) && owner.suspended);
    assert(dp_session_uuid(&owner,&uuid,313000) && !owner.suspended && uuid.references==2);
    pthread_mutex_lock(&owner.mutex);
    assert(dp_session_uuid_wait_ok_locked(&owner,317999));     /* no longer suspended: not this gate's business */
    assert(owner.state.deadline==318000 && owner.state.phase==DP_WAITING);
    pthread_mutex_unlock(&owner.mutex);
    assert(dp_session_before_delete(&owner) && b.references==1 && uuid.references==1);
    /* A hidden Activity (no Surface) is a lifecycle pause: it never times out, however long it lasts. */
    assert(dp_session_created(&owner,&a)==10);
    assert(dp_session_surface(&owner,0,10,320000,&old_window) && old_window==0x9006);
    assert(dp_session_begin(&owner,&a,1,320100) && owner.suspended && !owner.window);
    pthread_mutex_lock(&owner.mutex);
    assert(dp_session_uuid_wait_ok_locked(&owner,900000));
    assert(owner.state.phase==DP_WAITING);
    pthread_mutex_unlock(&owner.mutex);
    assert(dp_session_before_delete(&owner) && a.references==1);
    /* Same control session, but the video stream is recreated when the UI returns. */
    assert(dp_session_created(&owner,&a)==11);
    assert(dp_session_surface(&owner,0x9010,11,910000,&old_window));
    assert(dp_session_uuid(&owner,&uuid,910000));
    assert(dp_session_begin(&owner,&a,1,910000));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x1001,raw,128,910001));
    assert(dp_session_label(&owner,0x1001,&first,910002));
    dp_session_ack(&owner,&first,DP_FRAME,910003);
    dp_session_ack(&owner,&first,DP_CROP,910003);
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,910003));
    assert(dp_session_desire(&owner,0,910004));
    assert(dp_session_command(&owner,&lease,910005) && lease.area==0);
    dp_session_command_done(&owner,&lease,0);
    header(raw,1920,1920);
    assert(!dp_session_header(&owner,0x1002,raw,128,910006));
    assert(dp_session_surface(&owner,0,12,910007,&old_window));
    assert(dp_session_surface(&owner,0x9011,13,1100000,&old_window));
    assert(!dp_session_header(&owner,0x1002,raw,127,1100001));
    assert(dp_session_header(&owner,0x1002,raw,128,1100240));
    assert(!dp_session_label(&owner,0x1001,&first,1100241));
    assert(!dp_session_header(&owner,0x1001,raw,128,1100241));
    assert(dp_session_label(&owner,0x1002,&newer,1100242) && newer.geometry.w==1920);
    assert(!dp_session_ack(&owner,&first,DP_LAYOUT,1100243));
    dp_session_ack(&owner,&newer,DP_FRAME,1100243);
    dp_session_ack(&owner,&newer,DP_CROP,1100243);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1100243));
    assert(dp_session_touch(&owner,11,newer.serial,1100244,1919,719,&x,&y));
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* Timeout-induced DP_FAILED (e.g. resume while screen stream is stopped) recovers
     * on a clean replacement stream after Surface rebind by advancing generation. */
    assert(dp_session_created(&owner,&a)==12);
    assert(dp_session_surface(&owner,0x9020,14,1200000,&old_window));
    assert(dp_session_uuid(&owner,&uuid,1200000));
    assert(dp_session_begin(&owner,&a,0,1200000));
    header(raw,1920,1920);
    assert(dp_session_header(&owner,0x2001,raw,128,1200001));
    assert(dp_session_label(&owner,0x2001,&first,1200002));
    dp_session_ack(&owner,&first,DP_FRAME,1200003);
    dp_session_ack(&owner,&first,DP_CROP,1200003);
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,1200003));
    assert(dp_session_surface(&owner,0,15,1201000,&old_window));
    assert(dp_session_surface(&owner,0x9021,16,1202000,&old_window));
    assert(!dp_session_desire(&owner,1,1207100)); /* 5s elapsed without frames -> DP_FAILED */
    dp_session_snapshot(&owner,&snap);assert(snap.phase==DP_FAILED && snap.generation==12);
    /* The same stream cannot use an intermediate animation width to recover. */
    header(raw,1920,1670);
    assert(!dp_session_header(&owner,0x2001,raw,128,1207200));
    header(raw,1920,1920);
    /* Pause/resume followed by a fresh replacement stream recovers into gen 13. */
    assert(dp_session_surface(&owner,0,17,1208000,&old_window));
    assert(dp_session_surface(&owner,0x9022,18,1209000,&old_window));
    assert(dp_session_header(&owner,0x2002,raw,128,1209100));
    dp_session_snapshot(&owner,&snap);
    assert(snap.generation==13 && snap.phase==DP_WAITING && snap.pending==0 && snap.header.geometry.w==1920);
    assert(dp_session_label(&owner,0x2002,&newer,1209101) && newer.generation==13);
    dp_session_ack(&owner,&newer,DP_FRAME,1209102);
    dp_session_ack(&owner,&newer,DP_CROP,1209102);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1209102));
    assert(dp_session_desire(&owner,0,1209103));
    assert(dp_session_touch(&owner,13,newer.serial,1209104,1919,719,&x,&y));
    /* A native command failure must NOT recover on a replacement stream. */
    assert(dp_session_desire(&owner,1,1209105));
    assert(dp_session_command(&owner,&lease,1209106) && lease.area==1);
    dp_session_command_done(&owner,&lease,-1);
    dp_session_snapshot(&owner,&snap);assert(snap.phase==DP_FAILED);
    assert(dp_session_surface(&owner,0,19,1209200,&old_window));
    assert(dp_session_surface(&owner,0x9023,20,1209300,&old_window));
    assert(!dp_session_header(&owner,0x2003,raw,128,1209400));
    dp_session_snapshot(&owner,&snap);assert(snap.phase==DP_FAILED && snap.generation==13);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* Same-surface stream restart after AirPlay stream SETUP (19:18:28 black screen):
     * OEM can recreate the video stream without destroying DipoActivity's Surface. */
    assert(dp_session_created(&owner,&a)==14);
    assert(dp_session_surface(&owner,0x9030,21,1300000,&old_window));
    assert(dp_session_uuid(&owner,&uuid,1300000));
    assert(dp_session_begin(&owner,&a,0,1300000));
    header(raw,1920,1920);
    assert(dp_session_header(&owner,0x3001,raw,128,1300001));
    assert(dp_session_label(&owner,0x3001,&first,1300002));
    dp_session_ack(&owner,&first,DP_FRAME,1300003);
    dp_session_ack(&owner,&first,DP_CROP,1300003);
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,1300003));
    /* Without stream_setup or surface(0), a stray replacement is still rejected. */
    assert(!dp_session_header(&owner,0x3002,raw,128,1300004));
    /* Stream SETUP arms rebind without destroying Surface; new stream is accepted, old stream rejected. */
    dp_session_stream_setup(&owner,&a);
    assert(dp_session_header(&owner,0x3002,raw,128,1300005));
    assert(!dp_session_label(&owner,0x3001,&first,1300006));
    assert(!dp_session_header(&owner,0x3001,raw,128,1300006));
    assert(dp_session_label(&owner,0x3002,&newer,1300007) && newer.geometry.w==1920);
    dp_session_ack(&owner,&newer,DP_FRAME,1300008);
    dp_session_ack(&owner,&newer,DP_CROP,1300008);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1300008));
    /* Same-area pause/resume preserves frame_ready=1 so static 1920 screen resizes immediately (18:51:27). */
    assert(dp_session_surface(&owner,0,22,1300010,&old_window));
    assert(dp_session_surface(&owner,0x9031,23,1300020,&old_window));
    dp_session_snapshot(&owner,&snap);
    assert(snap.phase==DP_WAITING && snap.pending==0 && snap.frame_ready==1);
    /* Timeout into DP_FAILED recovers on stream SETUP + fresh replacement stream without surface(0) (19:49:56). */
    assert(!dp_session_desire(&owner,1,1305100));
    dp_session_snapshot(&owner,&snap);assert(snap.phase==DP_FAILED && snap.generation==14);
    dp_session_stream_setup(&owner,&a);
    assert(dp_session_header(&owner,0x3003,raw,128,1305200));
    dp_session_snapshot(&owner,&snap);
    assert(snap.generation==15 && snap.phase==DP_WAITING && snap.pending==0 && snap.header.geometry.w==1920);
    /* New area command (1920->1280, committed != pending) must NOT report frame_ready=1 before frame+crop ack. */
    assert(dp_session_label(&owner,0x3003,&newer,1305201));
    dp_session_ack(&owner,&newer,DP_FRAME,1305202);
    dp_session_ack(&owner,&newer,DP_CROP,1305202);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1305202));
    assert(dp_session_desire(&owner,1,1305203));
    assert(dp_session_command(&owner,&lease,1305204) && lease.area==1);
    dp_session_command_done(&owner,&lease,0);
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x3003,raw,128,1305205));
    dp_session_snapshot(&owner,&snap);
    assert(snap.phase==DP_WAITING && snap.pending==1 && snap.frame_ready==0);
    assert(!dp_session_desire(&owner,1,1311000));
    assert(!dp_session_label(&owner,0x3002,&newer,1311001));
    assert(dp_session_label(&owner,0x3003,&newer,1311001));
    dp_session_snapshot(&owner,&snap);
    assert(snap.generation==16 && snap.pending==1 && snap.frame_ready==0);
    assert(!dp_session_desire(&owner,1,1317000));
    assert(!dp_session_header(&owner,0x3003,raw,128,1317001));
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    assert(dp_session_created(&owner,&a)==17);
    assert(dp_session_surface(&owner,0x9050,24,1320000,&old_window));
    assert(dp_session_uuid(&owner,&uuid,1320000));
    assert(dp_session_begin(&owner,&a,0,1320000));
    header(raw,1920,1920);
    assert(dp_session_header(&owner,0x4001,raw,128,1320001));
    assert(dp_session_label(&owner,0x4001,&first,1320002));
    dp_session_ack(&owner,&first,DP_FRAME,1320003);
    dp_session_ack(&owner,&first,DP_CROP,1320003);
    assert(dp_session_ack(&owner,&first,DP_LAYOUT,1320003));
    assert(dp_session_surface(&owner,0,25,1320010,&old_window));
    assert(dp_session_surface(&owner,0x9051,26,1320020,&old_window));
    assert(dp_session_label(&owner,0x4001,&newer,1326000) && newer.generation==18);
    assert(!dp_session_touch(&owner,18,newer.serial,1326001,100,100,&x,&y));
    dp_session_ack(&owner,&newer,DP_FRAME,1326002);
    dp_session_ack(&owner,&newer,DP_CROP,1326002);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1326002));
    assert(dp_session_touch(&owner,18,newer.serial,1326003,100,100,&x,&y));
    /* An unchanged, previously presented image can be static after resume. */
    assert(dp_session_surface(&owner,0,27,1326010,&old_window));
    assert(dp_session_surface(&owner,0x9052,28,1326020,&old_window));
    dp_session_snapshot(&owner,&snap);
    assert(snap.phase==DP_WAITING && snap.frame_ready && snap.serial!=newer.serial);
    assert(!dp_session_touch(&owner,18,snap.serial,1326021,100,100,&x,&y));
    assert(!dp_session_ack(&owner,&newer,DP_LAYOUT,1326022));
    assert(dp_session_ack(&owner,&snap.header,DP_LAYOUT,1326023));
    assert(dp_session_touch(&owner,18,snap.serial,1326024,100,100,&x,&y));
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    assert(releases>=8);
    /* The first real UUID after a native UUID-wait failure starts one fresh
     * generation without reconnecting the control session or reusing input. */
    assert(dp_session_created(&owner,&a)==19);
    assert(dp_session_surface(&owner,0x9060,29,1400000,&old_window));
    assert(dp_session_begin(&owner,&a,1,1400001));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x5001,raw,128,1400002));
    first=owner.header;
    pthread_mutex_lock(&owner.mutex);
    assert(!dp_session_uuid_wait_ok_locked(&owner,1405001));
    pthread_mutex_unlock(&owner.mutex);
    assert(owner.state.phase==DP_FAILED && owner.suspended && !owner.uuid);
    assert(dp_session_uuid(&owner,&uuid,1408000));
    assert(owner.generation==20 && !owner.suspended && owner.state.phase==DP_WAITING);
    assert(!dp_session_ack(&owner,&first,DP_FRAME,1408001));
    assert(!dp_session_touch(&owner,20,1,1408001,10,10,&x,&y));
    assert(dp_session_label(&owner,0x5001,&newer,1408001) && newer.generation==20);
    dp_session_ack(&owner,&newer,DP_FRAME,1408002);
    dp_session_ack(&owner,&newer,DP_CROP,1408002);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1408002));
    assert(dp_session_touch(&owner,20,1,1408003,10,10,&x,&y));
    assert(dp_session_uuid(&owner,&uuid,1408004));
    assert(owner.generation==20 && owner.state.phase==DP_COMMITTED);
    /* A later failed area command is not a first UUID event and is never
     * rearmed by repeated /info queries. */
    assert(dp_session_desire(&owner,0,1408005));
    assert(dp_session_command(&owner,&lease,1408006));
    dp_session_command_done(&owner,&lease,-1);
    assert(dp_session_uuid(&owner,&uuid,1408007));
    assert(owner.generation==20 && owner.state.phase==DP_FAILED && owner.command_failed);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* With no accepted config, first UUID recovery cannot create a frame
     * label or acknowledge geometry that was never received. */
    assert(dp_session_created(&owner,&a)==21);
    assert(dp_session_begin(&owner,&a,1,1500000));
    pthread_mutex_lock(&owner.mutex);
    assert(!dp_session_uuid_wait_ok_locked(&owner,1505000));
    pthread_mutex_unlock(&owner.mutex);
    assert(dp_session_uuid(&owner,&uuid,1508000) && owner.generation==22);
    assert(!dp_session_label(&owner,0x5002,&newer,1508001));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x5002,raw,128,1508002));
    assert(dp_session_label(&owner,0x5002,&newer,1508002) && newer.generation==22);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* A cache whose label no longer belongs to the active epoch is not
     * restamped as a current frame by the first UUID event. */
    assert(dp_session_created(&owner,&a)==23);
    assert(dp_session_begin(&owner,&a,1,1600000));
    assert(dp_session_header(&owner,0x5003,raw,128,1600001));
    owner.header.serial=0;
    pthread_mutex_lock(&owner.mutex);
    assert(!dp_session_uuid_wait_ok_locked(&owner,1605000));
    pthread_mutex_unlock(&owner.mutex);
    assert(dp_session_uuid(&owner,&uuid,1608000) && owner.generation==24);
    assert(!dp_session_label(&owner,0x5003,&newer,1608001));
    assert(!owner.header.generation && !owner.header.serial);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    /* 2026-12-23 07:55:48-07:57:48: paused with a 1920 command pending, and the phone
     * restarted the stream two minutes later, 0.4 s before the screen came back. The
     * wait for a hidden screen has no deadline, so that stream must be accepted. */
    assert(dp_session_created(&owner,&a)==25);
    assert(dp_session_uuid(&owner,&uuid,1700000));
    assert(dp_session_begin(&owner,&a,1,1700001));
    header(raw,1920,1280);
    assert(dp_session_header(&owner,0x6001,raw,128,1700002));
    assert(dp_session_label(&owner,0x6001,&newer,1700003));
    dp_session_ack(&owner,&newer,DP_FRAME,1700004);
    dp_session_ack(&owner,&newer,DP_CROP,1700004);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1700004));
    assert(dp_session_desire(&owner,0,1700005));
    assert(dp_session_command(&owner,&lease,1700006));
    dp_session_command_done(&owner,&lease,0);
    assert(dp_session_surface(&owner,0,30,1701000,&old_window));
    dp_session_stream_setup(&owner,&a);
    header(raw,1920,1920);
    assert(dp_session_header(&owner,0x6002,raw,128,1820000));
    assert(owner.state.phase==DP_WAITING && owner.suspended);
    assert(dp_session_surface(&owner,0x9070,31,1820400,&old_window));
    assert(owner.state.phase==DP_WAITING && !owner.suspended);
    assert(dp_session_label(&owner,0x6002,&newer,1820401) && newer.geometry.w==1920);
    dp_session_ack(&owner,&newer,DP_FRAME,1820402);
    dp_session_ack(&owner,&newer,DP_CROP,1820402);
    assert(dp_session_ack(&owner,&newer,DP_LAYOUT,1820402));
    assert(owner.state.phase==DP_COMMITTED && owner.state.committed==0);
    assert(dp_session_before_delete(&owner) && a.references==1 && uuid.references==1);
    puts("session ownership, synchronous reentry, send/teardown/recreate, geometry/frame/input gating PASS");
    return 0;
}
