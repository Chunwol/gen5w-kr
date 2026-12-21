.syntax unified
.thumb
.section .entry,"ax",%progbits
.global lane_entry
.thumb_func
lane_entry:
    /* At iAP2ControlLaneGuidanceInformation(0x23638) entry:
     * r2 = TLV payload pointer (after 6-byte control header), r3 = payload length.
     * Emit CPL1 frame to CoreService, then return 0 cleanly WITHOUT jumping into
     * stock 0x2363d (which calls unimplemented 4-byte stub iAP2ControlLaneInformationGroup
     * at 0x22cd0 and crashes Iap2Service on real V039 hardware). */
    push.w {r4,r5,r6,r7,r8,r9,r10,r11,lr}
    mov r0,r2
    mov r1,r3
    bl iap2_lane_emit
    movs r0,#0
    pop.w {r4,r5,r6,r7,r8,r9,r10,r11,pc}
