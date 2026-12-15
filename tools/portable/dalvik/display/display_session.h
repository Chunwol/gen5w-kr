#ifndef GEN5W_DISPLAY_SESSION_H
#define GEN5W_DISPLAY_SESSION_H
#include "display_protocol.h"
#include "display_provenance.h"
#include <pthread.h>

typedef struct DPSession {
    pthread_mutex_t mutex;
    const DPCF *cf;
    DPRef root,uuid;
    uint64_t generation;
    unsigned leases;
    int initialized,negotiated,desired,suspended;
    int feature_offered,offer_area,header_armed,command_failed;
    uintptr_t stream,retired_stream;
    int stream_rebind;
    uintptr_t window;
    uint64_t surface_epoch,surface_rebind_serial;
    DPFrameLabel header;
    int input_down;
    uint64_t input_generation,input_serial;
    float input_x,input_y;
    DPState state;
    DPProvenance provenance;
} DPSession;
typedef struct {
    DPSession *owner;
    DPRef session,uuid;
    uint64_t generation,serial;
    int area;
} DPCommandLease;
typedef struct {
    DPSession *owner;
    DPRef session;
    uint64_t generation,serial;
    float x,y;
    int press;
} DPInputLease;
typedef struct {
    uint64_t generation,serial;
    int phase,desired,pending,negotiated,frame_ready;
    uintptr_t stream;
    DPFrameLabel header;
} DPSnapshot;

/* Zero-init process-lifetime owner. Caller gives a stable CF API table.
 * Only root/UUID retain primitives run while holding mutex; release NEVER
 * does, since a synchronous CF finalizer may re-enter us. */
int dp_session_init(DPSession *,const DPCF *,int initial_area);
uint64_t dp_session_created(DPSession *,DPRef valid_callback_session);
/* SETUP may precede the display /info query. Accept the feature first, but
 * keep presentation suspended until the verified UUID is advertised. */
int dp_session_uuid(DPSession *,DPRef uuid,uint64_t now);
/* Caller holds the session mutex. A negotiated session that is suspended only for want of the display UUID
 * (its Surface is bound) is waiting for /info, and that wait is bounded by the transition deadline: returns 0
 * once it ran out (the state is then FAILED and frames must be rendered stock), 1 while frames are still
 * skipped for it, and 1 for every other suspension (no Surface is a lifecycle pause, never a failure). */
int dp_session_uuid_wait_ok_locked(DPSession *,uint64_t now);
int dp_session_begin(DPSession *,DPRef session,int initial_area,uint64_t now);
/* Partial native teardown does not call detach. Full teardown may detach while
 * SendCommand owns a lease: it must NOT wait on the sender/Java coordinator. */
int dp_session_detach(DPSession *,DPRef matching_session);
/* Managed Delete must be serialized with command+command_done. If that
 * contract is violated this refuses deletion, not a vendor-context UAF. */
int dp_session_before_delete(DPSession *);
int dp_session_desire(DPSession *,int area,uint64_t now);
/* Caller transfers one ANativeWindow reference only on success and releases
 * returned old_window OUTSIDE this mutex. A fresh Surface event invalidates
 * presentation observations, even when its pointer happens to be reused. */
int dp_session_surface(DPSession *,uintptr_t window,uint64_t epoch,uint64_t now,uintptr_t *old_window);
void dp_session_stream_setup(DPSession *,DPRef session);
int dp_session_header(DPSession *,uintptr_t stream,const unsigned char *,size_t,uint64_t now);
int dp_session_label(DPSession *,uintptr_t stream,DPFrameLabel *,uint64_t now);
int dp_session_ack(DPSession *,const DPFrameLabel *,unsigned boundary,uint64_t now);
int dp_session_touch(DPSession *,uint64_t generation,uint64_t serial,uint64_t now,
                       float x,float y,float *source_x,float *source_y);
int dp_session_command(DPSession *,DPCommandLease *,uint64_t now);
void dp_session_command_done(DPSession *,DPCommandLease *,int native_status);
/* Short strong reference spans synchronous HID delivery. Release is allowed
 * during a pending/failed transition ONLY for a previously accepted down,
 * using its last accepted coordinates. No new press bypasses geometry gate.
 * View-area command is prohibited while a HID press remains down. */
int dp_session_input_begin(DPSession *,DPInputLease *,uint64_t generation,uint64_t serial,
                             uint64_t now,float x,float y,int press);
void dp_session_input_done(DPSession *,DPInputLease *,int native_status);
void dp_session_snapshot(DPSession *,DPSnapshot *);
#endif
