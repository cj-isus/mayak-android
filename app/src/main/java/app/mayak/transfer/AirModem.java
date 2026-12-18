package app.mayak.transfer;

import java.util.Arrays;

/** The Mayak 2 wire format. A decoded candidate still needs authentication. */
final class AirModem implements AutoCloseable {
    static { System.loadLibrary("mayak_audio"); }
    static final int RATE = 48000, MAX_BLOCK = 4096;
    static final int QUIET = 15, ALL = 31, AUDIBLE = 4;
    private long handle;

    static final class Frame {
        final byte[] wire;
        final int mode, quality;
        final boolean combined;
        final double offset;

        Frame(byte[] data) {
            wire = Arrays.copyOf(data, 48);
            mode = data[48];
            quality = data[49];
            combined = data[50] != 0;
            offset = ((data[51] << 8) | (data[52] & 255)) / 10.0;
        }
    }

    AirModem(int mask) { handle = openNative(mask); }

    synchronized int feed(short[] samples, int length) {
        if (length < 0 || length > MAX_BLOCK || samples.length < length)
            throw new IllegalArgumentException("Invalid audio block");
        return consume(handle, samples, length);
    }

    synchronized Frame poll() {
        byte[] raw = next(handle);
        return raw == null ? null : new Frame(raw);
    }

    synchronized void reset(int mask) { resetNative(handle, mask); }

    @Override public synchronized void close() {
        closeNative(handle);
        handle = 0;
    }

    static native short[] encode(byte[] wire, int mode);
    private static native long openNative(int mask);
    private static native void closeNative(long address);
    private static native void resetNative(long address, int mask);
    private static native int consume(long address, short[] samples, int count);
    private static native byte[] next(long address);
}
