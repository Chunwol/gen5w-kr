#ifndef GEN5W_DISPLAY_READ_H
#define GEN5W_DISPLAY_READ_H
#include <stddef.h>
#include <stdint.h>

/* Stock libCarPlayCoreUtils NetSocket_ReadInternal(sock,min,max,buffer,outLen,flags,timeout). */
typedef int (*DPSocketRead)(void *socket,size_t minimum,size_t maximum,unsigned char *buffer,
                            size_t *length,int flags,int timeout);
#define DP_READ_SLICE (-65536)   /* stock NetSocket_Wait turns this into select() with 200000 us */
#define DP_READ_TIMEOUT (-6722)  /* kTimeoutErr */
#define DP_READ_SLICES 50u       /* 50 x 200 ms without one byte */

typedef struct {
    unsigned slices;   /* expired 200 ms waits; stock ends the stream at the first one */
    unsigned longest;  /* longest run of them without data */
    size_t length;     /* bytes received */
} DPReadGap;

/* Stock gives up a screen frame when its rest is 200 ms late: the picture freezes, and the iPhone opens no
 * new stream until the screen changes hands. TCP delivers the rest after a retransmission, so continue the
 * same read where it stopped. Cancel, close and errors return at once, as in stock. waiting (optional) is
 * called once, at the first expired wait. */
int dp_read_patient(DPSocketRead read,void *socket,size_t minimum,size_t maximum,unsigned char *buffer,
                    size_t *length,int flags,DPReadGap *gap,void (*waiting)(void *),void *context);
#endif
