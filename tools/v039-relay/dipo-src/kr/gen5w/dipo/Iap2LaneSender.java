package kr.gen5w.dipo;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;

/**
 * Isolated non-blocking forwarder that relays extracted 0x5204 control frames
 * to CoreService's LocalServerSocket("gen5wkr.aa.tbt") using the "CPL1" wire tag.
 *
 * Kept separate from RelayBridge so host unit tests without LocalSocket stubs
 * can run RelayBridge and Iap2LaneTap directly.
 */
public final class Iap2LaneSender {
    private static final String SOCKET_NAME = "gen5wkr.aa.tbt";
    private static final int MAX_QUEUE = 16;
    private static final int SO_TIMEOUT_MS = 500;
    private static final Object LOCK = new Object();
    private static final ArrayDeque<byte[]> QUEUE = new ArrayDeque<byte[]>();
    private static boolean started;

    private Iap2LaneSender() {}

    public static void enqueue(byte[] rawControlMessage) {
        if (rawControlMessage == null || rawControlMessage.length < 6 || rawControlMessage.length > 4096) return;
        byte[] copy = rawControlMessage.clone();
        synchronized (LOCK) {
            if (QUEUE.size() >= MAX_QUEUE) QUEUE.removeFirst();
            QUEUE.addLast(copy);
            if (!started) {
                started = true;
                Thread worker = new Thread(new Worker(), "gen5w-cp-lane");
                worker.setDaemon(true);
                worker.start();
            }
            LOCK.notifyAll();
        }
    }

    private static final class Worker implements Runnable {
        public void run() {
            while (true) {
                byte[] msg;
                synchronized (LOCK) {
                    while (QUEUE.isEmpty()) {
                        try { LOCK.wait(); }
                        catch (InterruptedException ignored) { return; }
                    }
                    msg = QUEUE.removeFirst();
                }
                sendOne(msg);
            }
        }
    }

    private static void sendOne(byte[] msg) {
        LocalSocket socket = new LocalSocket();
        try {
            socket.setSoTimeout(SO_TIMEOUT_MS);
            socket.connect(new LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT));
            OutputStream out = socket.getOutputStream();
            int len = msg.length;
            byte[] header = new byte[]{
                'C', 'P', 'L', '1',
                (byte) ((len >>> 24) & 0xff),
                (byte) ((len >>> 16) & 0xff),
                (byte) ((len >>> 8) & 0xff),
                (byte) (len & 0xff)
            };
            out.write(header);
            out.write(msg);
            out.flush();
        } catch (IOException ignored) {
        } catch (RuntimeException ignored) {
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
}
