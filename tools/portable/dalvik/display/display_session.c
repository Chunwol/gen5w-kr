#include "display_session.h"
#include <string.h>

int dp_session_init(DPSession *s,const DPCF *cf,int area) {
    if (!s || !cf || !cf->retain || !cf->release || (area!=0 && area!=1)) return 0;
    memset(s,0,sizeof(*s));
    if (pthread_mutex_init(&s->mutex,0)) return 0;
    s->cf=cf;s->desired=area;s->initialized=1;s->suspended=1;return 1;
}
static int live_locked(DPSession *s,uint64_t now) {
    if (!s->suspended) return dp_tick(&s->state,s->generation,now);
    if (s->state.phase!=DP_WAITING && s->state.phase!=DP_COMMITTED) return 0;
    if (now==UINT64_MAX) {s->state.phase=DP_FAILED;s->state.ready=0;return 0;}
    if (now>s->state.last_now) s->state.last_now=now;
    return 1;
}
static void clear_locked(DPSession *s) {
    if (s->state.generation) dp_stop(&s->state,s->state.generation);
    s->negotiated=0;s->feature_offered=0;s->offer_area=0;s->header_armed=0;
    s->command_failed=0;
    s->stream=0;s->surface_rebind_serial=0;s->retired_stream=0;s->stream_rebind=0;memset(&s->header,0,sizeof(s->header));
    s->input_down=0;s->input_generation=s->input_serial=0;
    dp_provenance_reset(&s->provenance);
}
uint64_t dp_session_created(DPSession *s,DPRef session) {
    DPRef old=0,owned;uint64_t generation=0;
    if (!s || !s->initialized || !session) return 0;
    /* Callback guarantees liveness before retaining, unlike a weak global. */
    owned=s->cf->retain(session);if (!owned) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->root==session) generation=s->generation;
    else if (s->generation<UINT64_MAX) {
        old=s->root;s->root=owned;owned=0;clear_locked(s);
        generation=++s->generation;
    }
    pthread_mutex_unlock(&s->mutex);
    if (old) s->cf->release(old);
    if (owned) s->cf->release(owned);
    return generation;
}
int dp_session_uuid(DPSession *s,DPRef uuid,uint64_t now) {
    DPRef old,owned;
    if (!s || !s->initialized || !uuid || now==UINT64_MAX) return 0;
    owned=s->cf->retain(uuid);if (!owned) return 0;
    pthread_mutex_lock(&s->mutex);
    int resume=s->negotiated && s->suspended && s->window &&
        (s->state.phase==DP_WAITING || s->state.phase==DP_COMMITTED);
    /* A first /info UUID can arrive after the bounded UUID wait failed. This
     * is fresh session evidence, unlike repeatedly retrying a rejected area
     * command. Restart once in a new generation and re-observe presentation. */
    int late_uuid=s->root && s->negotiated && s->suspended && s->window && !s->uuid &&
        s->state.phase==DP_FAILED && !s->command_failed && !s->leases && !s->input_down &&
        s->generation<UINT64_MAX && (s->state.pending==0 || s->state.pending==1);
    if (s->negotiated && (now<s->state.last_now ||
            ((resume || late_uuid) && now>UINT64_MAX-DP_TIMEOUT_MS))) {
        pthread_mutex_unlock(&s->mutex);s->cf->release(owned);return 0;
    }
    old=s->uuid;s->uuid=owned;
    if (late_uuid) {
        DPFrameLabel cached=s->header;
        int valid=cached.generation==s->generation && cached.serial==s->state.serial &&
            cached.geometry.w==(s->state.pending?1280u:1920u);
        int area=s->state.pending;
        if (dp_begin(&s->state,s->generation+1,area,now)) {
            s->generation++;s->state.desired=s->desired;s->suspended=0;
            s->surface_rebind_serial=0;s->header_armed=valid;
            dp_provenance_reset(&s->provenance);
            memset(&s->header,0,sizeof(s->header));
            if (valid) {
                s->header=cached;s->header.generation=s->generation;s->header.serial=s->state.serial;
            }
        }
    } else if (resume) {
        /* Time awaiting /info is not a failed video transition. Only the first
         * usable presentation starts its deadline; repeated queries do not. */
        s->state.last_now=now;s->state.deadline=now+DP_TIMEOUT_MS;
        s->suspended=0;
    }
    pthread_mutex_unlock(&s->mutex);
    if (old) s->cf->release(old);
    return 1;
}

int dp_session_uuid_wait_ok_locked(DPSession *s,uint64_t now) {
    /* A hidden Activity (no bound Surface) is a lifecycle pause, not a failed phone: it never times out here. */
    if (!s->negotiated || !s->suspended || !s->window || s->uuid) return 1;
    if (s->state.phase!=DP_WAITING && s->state.phase!=DP_COMMITTED) return 0;
    return now!=UINT64_MAX && dp_tick(&s->state,s->generation,now);
}

int dp_session_begin(DPSession *s,DPRef session,int area,uint64_t now) {
    int ok=0;
    if (!s || !s->initialized || !session || (area!=0 && area!=1)) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->root==session && s->generation) {
        s->feature_offered=1;s->offer_area=area;
        if (s->negotiated) ok=live_locked(s,now);
        else if (dp_begin(&s->state,s->generation,area,now)) {
            s->desired=area;s->negotiated=1;
            s->suspended=!s->window || !s->uuid;ok=1;
        }
    }
    pthread_mutex_unlock(&s->mutex);return ok;
}
int dp_session_detach(DPSession *s,DPRef matching) {
    DPRef root=0;
    if (!s || !s->initialized || !matching) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->root==matching) {root=s->root;s->root=0;clear_locked(s);}
    pthread_mutex_unlock(&s->mutex);
    if (root) s->cf->release(root);
    return root!=0;
}
int dp_session_before_delete(DPSession *s) {
    DPRef root,uuid;
    if (!s || !s->initialized) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->leases) {pthread_mutex_unlock(&s->mutex);return 0;}
    root=s->root;uuid=s->uuid;s->root=s->uuid=0;clear_locked(s);
    pthread_mutex_unlock(&s->mutex);
    if (root) s->cf->release(root);
    if (uuid) s->cf->release(uuid);
    return 1;
}
int dp_session_desire(DPSession *s,int area,uint64_t now) {
    int ok=0;
    if (!s || !s->initialized || (area!=0 && area!=1)) return 0;
    pthread_mutex_lock(&s->mutex);
    s->desired=area;
    if (s->negotiated && s->root) {
        if (s->suspended && live_locked(s,now)) {s->state.desired=area;ok=1;}
        else if (!s->suspended) ok=dp_desire(&s->state,s->generation,area,now);
    }
    pthread_mutex_unlock(&s->mutex);return ok;
}
int dp_session_surface(DPSession *s,uintptr_t window,uint64_t epoch,uint64_t now,uintptr_t *old_window) {
    if (!s || !s->initialized || !epoch || !old_window) return 0;
    pthread_mutex_lock(&s->mutex);
    if (epoch<=s->surface_epoch) {pthread_mutex_unlock(&s->mutex);return 0;}
    int suspended=s->suspended;
    if (!window && s->window && s->stream) s->stream_rebind=1;
    *old_window=s->window;s->window=window;s->surface_epoch=epoch;s->suspended=!window || !s->uuid;
    if (s->negotiated && s->root) {
        uint64_t previous=s->state.serial;
        if (now<s->state.last_now) now=s->state.last_now;
        /* Hidden/removed Surface is an explicit lifecycle suspension, not a
         * five-second phone failure. Resume a fresh presentation epoch, but
         * never resurrect an already failed transition or regress the clock. */
        if (suspended && (s->state.phase==DP_WAITING || s->state.phase==DP_COMMITTED) &&
            now<=UINT64_MAX-DP_TIMEOUT_MS)
            s->state.deadline=now+DP_TIMEOUT_MS;
        if (dp_rebind(&s->state,s->generation,now) && s->header.generation==s->generation &&
            s->header.serial==previous && s->header.geometry.w==(s->state.pending?1280u:1920u))
        {
            s->header.serial=s->state.serial;
            s->surface_rebind_serial=s->state.serial;
        } else {
            s->surface_rebind_serial=0;
            memset(&s->header,0,sizeof(s->header));
        }
    }
    pthread_mutex_unlock(&s->mutex);return 1;
}
void dp_session_stream_setup(DPSession *s,DPRef session) {
    if (!s || !s->initialized || !session) return;
    pthread_mutex_lock(&s->mutex);
    if (s->root==session && s->negotiated && s->stream) s->stream_rebind=1;
    pthread_mutex_unlock(&s->mutex);
}
/* A recovery generation always starts without a committed frame. Repeated
 * packets cannot re-arm it until frame, crop and layout have all committed. */
static int recover_stream_locked(DPSession *s,uintptr_t stream,DPGeometry geometry,uint64_t now) {
    if (s->state.phase!=DP_FAILED || !s->root || !s->uuid || !s->negotiated ||
        s->command_failed || s->leases || s->input_down || s->generation==UINT64_MAX) return 0;
    if (now<s->state.last_now) now=s->state.last_now;
    if (!dp_begin(&s->state,s->generation+1,geometry.w==1280u,now)) return 0;
    s->generation++;
    s->state.desired=s->desired;
    s->suspended=!s->window;
    if (stream!=s->stream) s->retired_stream=s->stream;
    s->stream_rebind=0;
    dp_provenance_reset(&s->provenance);
    s->stream=stream;
    s->header.generation=s->generation;s->header.serial=s->state.serial;
    s->header.geometry=geometry;s->header_armed=1;
    return 1;
}
static int pending_area_header_locked(const DPSession *s,uintptr_t stream) {
    return !s->suspended && s->stream==stream && s->state.committed>=0 &&
        (s->state.committed!=s->state.pending || s->stream_rebind) &&
        s->header.generation==s->generation &&
        s->header.serial==s->state.serial;
}
int dp_session_header(DPSession *s,uintptr_t stream,const unsigned char *raw,size_t size,uint64_t now) {
    DPGeometry g;int parsed=dp_parse_config(raw,size,&g),ok=0;
    if (!s || !s->initialized || !stream) return 0;
    pthread_mutex_lock(&s->mutex);
    /* Invalidate first: an old/malformed config must not keep labeling new
     * packets using the previous header. Unknown never means latest serial. */
    int replacement=s->stream && s->stream!=stream;
    int valid_rect=parsed==1 && (g.coded_w==1280 || g.coded_w==1920) && g.coded_h==720 &&
        !g.x && !g.y && g.h==720 && (g.w==1280u || g.w==1920u) && g.w<=g.coded_w;
    int geometry_ok=valid_rect && g.w==(s->state.pending?1280u:1920u);
    /* A new exact header is evidence in its own right, even if intermediate
     * animation headers invalidated the previous label. Packets without a
     * header still need the stricter generation/serial checks below. */
    int late_area=geometry_ok && !s->suspended && stream==s->stream &&
        s->state.committed>=0 && (s->state.committed!=s->state.pending || s->stream_rebind);
    if (!replacement) memset(&s->header,0,sizeof(s->header));
    /* OEM can replace the video stream without replacing its control session,
     * either after a Surface removal or after an AirPlay stream SETUP.
     * Its serial must differ from callbacks that are already in flight, and
     * a retired stream must never bounce back. */
    int rebind_ok=s->stream_rebind && stream!=s->retired_stream;
    if ((!replacement || rebind_ok) && s->root && s->negotiated && live_locked(s,now)) {
        /* live_locked never times out a hidden screen, but dp_rebind checks the
         * deadline of the transition that was pending when it was hidden. A stream
         * restarted before the Surface returns would fail there. */
        if (replacement && s->suspended && s->state.last_now<=UINT64_MAX-DP_TIMEOUT_MS)
            s->state.deadline=s->state.last_now+DP_TIMEOUT_MS;
        if (geometry_ok && (!replacement || dp_rebind(&s->state,s->generation,now))) {
            if (replacement) {
                s->retired_stream=s->stream;
                s->stream_rebind=0;
                dp_provenance_reset(&s->provenance);
            }
            s->stream=stream;s->header.generation=s->generation;s->header.serial=s->state.serial;
            s->header.geometry=g;ok=1;
            /* The initial area is offered, not commanded: time spent waiting for
             * the phone's first video config is not a failed transition. Give the
             * first usable header one full window (never shorten a later one). */
            if (!s->header_armed && !s->suspended && s->state.phase==DP_WAITING) {
                s->header_armed=1;
                now=s->state.last_now;
                if (now<=UINT64_MAX-DP_TIMEOUT_MS && now+DP_TIMEOUT_MS>s->state.deadline)
                    s->state.deadline=now+DP_TIMEOUT_MS;
            }
        }
    } else if ((replacement && rebind_ok && valid_rect) || late_area) {
        ok=recover_stream_locked(s,stream,g,now);
    }
    pthread_mutex_unlock(&s->mutex);return ok;
}
int dp_session_label(DPSession *s,uintptr_t stream,DPFrameLabel *out,uint64_t now) {
    int ok=0;
    if (!s || !s->initialized || !out || !stream) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->root && s->negotiated && !s->suspended) {
        int live=dp_tick(&s->state,s->generation,now);
        if (!live && pending_area_header_locked(s,stream))
            live=recover_stream_locked(s,stream,s->header.geometry,now);
        if (live && s->stream==stream && s->header.generation==s->generation &&
            s->header.serial==s->state.serial) { *out=s->header;ok=1; }
    }
    pthread_mutex_unlock(&s->mutex);return ok;
}
int dp_session_ack(DPSession *s,const DPFrameLabel *label,unsigned boundary,uint64_t now) {
    int ok=0;
    if (!s || !s->initialized || !label) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->root && s->negotiated && !s->suspended) {
        /* Resume can have a static image. Reuse the committed crop only for the
         * same stream and geometry, once the new Surface layout is measured. */
        if (boundary==DP_LAYOUT && label->generation==s->generation &&
            label->serial==s->surface_rebind_serial && label->serial==s->state.serial &&
            label->generation==s->header.generation && label->serial==s->header.serial &&
            s->state.committed==s->state.pending &&
            !memcmp(&label->geometry,&s->header.geometry,sizeof(label->geometry)) &&
            !memcmp(&label->geometry,&s->state.geometry,sizeof(label->geometry))) {
            dp_ack(&s->state,label->generation,label->serial,DP_FRAME,&label->geometry,now);
            dp_ack(&s->state,label->generation,label->serial,DP_CROP,&label->geometry,now);
        }
        ok=dp_ack(&s->state,label->generation,label->serial,boundary,&label->geometry,now);
    }
    pthread_mutex_unlock(&s->mutex);return ok;
}
int dp_session_touch(DPSession *s,uint64_t generation,uint64_t serial,uint64_t now,
                       float x,float y,float *sx,float *sy) {
    int ok=0;
    if (!s || !s->initialized) return 0;
    pthread_mutex_lock(&s->mutex);
    if (s->root && s->negotiated && !s->suspended) ok=dp_touch(&s->state,generation,serial,now,x,y,sx,sy);
    pthread_mutex_unlock(&s->mutex);return ok;
}
int dp_session_command(DPSession *s,DPCommandLease *out,uint64_t now) {
    DPCommandLease lease;int ok=0;
    if (!s || !s->initialized || !out) return 0;
    memset(&lease,0,sizeof(lease));
    pthread_mutex_lock(&s->mutex);
    if (s->root && s->uuid && s->negotiated && !s->suspended && !s->leases && !s->input_down) {
        lease.session=s->cf->retain(s->root);lease.uuid=s->cf->retain(s->uuid);
        if (lease.session && lease.uuid &&
            dp_next_command(&s->state,s->generation,now,&lease.area,&lease.serial)) {
            lease.owner=s;lease.generation=s->generation;s->leases++;*out=lease;ok=1;
        }
    }
    pthread_mutex_unlock(&s->mutex);
    if (!ok) {
        if (lease.session) s->cf->release(lease.session);
        if (lease.uuid) s->cf->release(lease.uuid);
    }
    return ok;
}
void dp_session_command_done(DPSession *s,DPCommandLease *lease,int status) {
    DPRef session,uuid;
    if (!s || !s->initialized || !lease || lease->owner!=s || !lease->session) return;
    session=lease->session;uuid=lease->uuid;
    pthread_mutex_lock(&s->mutex);
    if (s->leases) s->leases--;
    if (status && s->root==session && s->generation==lease->generation &&
        s->state.serial==lease->serial) {s->state.phase=DP_FAILED;s->state.ready=0;s->command_failed=1;}
    memset(lease,0,sizeof(*lease));
    pthread_mutex_unlock(&s->mutex);
    s->cf->release(session);if (uuid) s->cf->release(uuid);
}
void dp_session_snapshot(DPSession *s,DPSnapshot *out) {
    if (!s || !s->initialized || !out) return;
    pthread_mutex_lock(&s->mutex);
    out->generation=s->generation;out->serial=s->state.serial;out->phase=s->state.phase;
    out->desired=s->desired;out->pending=s->state.pending;out->negotiated=s->negotiated;
    int header_matches=s->header.generation==s->generation && s->header.serial==s->state.serial;
    int same_area_rebind=s->state.committed>=0 && s->state.committed==s->state.pending;
    out->frame_ready=header_matches && (same_area_rebind ||
        ((s->state.ready & (DP_FRAME | DP_CROP))==(DP_FRAME | DP_CROP) &&
         !memcmp(&s->state.candidate,&s->header.geometry,sizeof(s->header.geometry))));
    out->stream=s->stream;
    out->header=s->header;
    pthread_mutex_unlock(&s->mutex);
}

int dp_session_input_begin(DPSession *s,DPInputLease *out,uint64_t generation,uint64_t serial,
                             uint64_t now,float x,float y,int press) {
    DPInputLease lease;int ok=0;
    if (!s || !s->initialized || !out || (press!=0 && press!=1)) return 0;
    memset(&lease,0,sizeof(lease));
    pthread_mutex_lock(&s->mutex);
    if (s->root && s->negotiated && !s->leases && generation==s->generation) {
        if (press && !s->suspended) ok=dp_touch(&s->state,generation,serial,now,x,y,&lease.x,&lease.y);
        else if (!press && s->input_down && generation==s->input_generation && serial==s->input_serial) {
            lease.x=s->input_x;lease.y=s->input_y;ok=1;
        }
        if (ok) {
            lease.session=s->cf->retain(s->root);
            if (lease.session) {
                lease.owner=s;lease.generation=generation;lease.serial=serial;lease.press=press;
                s->leases++;*out=lease;
            } else ok=0;
        }
    }
    pthread_mutex_unlock(&s->mutex);return ok;
}
void dp_session_input_done(DPSession *s,DPInputLease *lease,int status) {
    DPRef session;
    if (!s || !s->initialized || !lease || lease->owner!=s || !lease->session) return;
    session=lease->session;
    pthread_mutex_lock(&s->mutex);
    if (s->leases) s->leases--;
    if (!status && s->root==session && s->generation==lease->generation) {
        s->input_down=lease->press;s->input_generation=lease->generation;s->input_serial=lease->serial;
        s->input_x=lease->x;s->input_y=lease->y;
    }
    memset(lease,0,sizeof(*lease));pthread_mutex_unlock(&s->mutex);
    s->cf->release(session);
}
