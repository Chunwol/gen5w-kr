package kr.gen5w.dipo;

import java.util.Arrays;

/**
 * Bounded, streaming extractor for iAP2 Control Session LaneGuidanceInformation (0x5204)
 * messages from raw iAP2 Link Layer packets observed on the wireless CarPlay channel.
 *
 * Pure Java with zero Android dependencies so host and device code share the exact parser.
 */
public final class Iap2LaneTap {
    public interface Sink {
        void onLaneMessage(byte[] rawControlMessage);
        /** The phone asked for the car's position, or no longer wants it (diagnostics only). */
        void onLocationRequest(boolean start);
    }

    public static final int MSG_LANE_GUIDANCE_INFO = 0x5204;
    public static final int MSG_LOCATION_START = 0xFFFA, MSG_LOCATION_STOP = 0xFFFC;
    private static final int MAX_BUF = 8192;
    private static final int MAX_PKT = 4096;
    private static final int HEADER_LEN = 9;

    private final Sink sink;
    private final byte[] buf = new byte[MAX_BUF];
    private int len;
    private int lastSessionId = -1;
    private int lastSeq = -1;

    public Iap2LaneTap(Sink sink) {
        if (sink == null) throw new NullPointerException("sink");
        this.sink = sink;
    }

    public synchronized void reset() {
        len = 0;
        lastSessionId = -1;
        lastSeq = -1;
    }

    public synchronized void feed(byte[] data, int length) {
        if (data == null || length <= 0 || length > data.length) return;
        if (length > MAX_BUF) {
            // Unframed oversized burst: drop buffer to prevent memory stall and resync next call.
            len = 0;
            return;
        }
        if (len + length > MAX_BUF) {
            int keep = Math.min(len, MAX_BUF - length);
            if (keep > 0) {
                System.arraycopy(buf, len - keep, buf, 0, keep);
                len = keep;
            } else {
                len = 0;
            }
        }
        System.arraycopy(data, 0, buf, len, length);
        len += length;
        drain();
    }

    private void drain() {
        int off = 0;
        while (off + 2 <= len) {
            if ((buf[off] & 0xff) != 0xff || (buf[off + 1] & 0xff) != 0x5a) {
                off++;
                continue;
            }
            if (off + HEADER_LEN > len) break;
            int pktLen = u16(buf, off + 2);
            if (pktLen < HEADER_LEN || pktLen > MAX_PKT) {
                off++;
                continue;
            }
            if (!checksumZero(buf, off, HEADER_LEN)) {
                off++;
                continue;
            }
            if (off + pktLen > len) break;

            int ctrl = buf[off + 4] & 0xff;
            if ((ctrl & 0x80) != 0) {
                // SYN resets sequence/session deduplication state.
                lastSessionId = -1;
                lastSeq = -1;
            } else if (pktLen > HEADER_LEN + 1 && (ctrl & 0xB8) == 0) {
                int payloadStart = off + HEADER_LEN;
                int payloadAndCsumLen = pktLen - HEADER_LEN;
                if (checksumZero(buf, payloadStart, payloadAndCsumLen)) {
                    int seq = buf[off + 5] & 0xff;
                    int sid = buf[off + 7] & 0xff;
                    if (sid != lastSessionId || seq != lastSeq) {
                        lastSessionId = sid;
                        lastSeq = seq;
                        extractControlMessages(buf, payloadStart, off + pktLen - 1);
                    }
                }
            }
            off += pktLen;
        }
        if (off > 0) {
            int remain = len - off;
            if (remain > 0) System.arraycopy(buf, off, buf, 0, remain);
            len = remain;
        }
    }

    private void extractControlMessages(byte[] data, int start, int end) {
        int pos = start;
        while (pos + 6 <= end) {
            if ((data[pos] & 0xff) != 0x40 || (data[pos + 1] & 0xff) != 0x40) break;
            int msgLen = u16(data, pos + 2);
            if (msgLen < 6 || pos + msgLen > end) break;
            int msgId = u16(data, pos + 4);
            if (msgId == MSG_LANE_GUIDANCE_INFO) {
                sink.onLaneMessage(Arrays.copyOfRange(data, pos, pos + msgLen));
            } else if (msgId == MSG_LOCATION_START || msgId == MSG_LOCATION_STOP) {
                sink.onLocationRequest(msgId == MSG_LOCATION_START);
            }
            pos += msgLen;
        }
    }

    private static boolean checksumZero(byte[] data, int off, int count) {
        int sum = 0;
        for (int i = 0; i < count; i++) sum += data[off + i] & 0xff;
        return (sum & 0xff) == 0;
    }

    private static int u16(byte[] data, int off) {
        return ((data[off] & 0xff) << 8) | (data[off + 1] & 0xff);
    }
}
