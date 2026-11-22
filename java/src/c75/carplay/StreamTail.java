/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import java.io.RandomAccessFile;

/**
 * Follows /dev/shmem/c75cp-rg.stream, written by libc75cp.so in mm-ipod:
 *   "<seq> <msgid hex> <params hex>\n"
 * msgid 1d02 with no params marks a new iPhone session. On start the reader replays from
 * the last session marker, so an HMI restart mid-route still knows the maneuvers.
 */
public final class StreamTail {
    public interface Sink { void message(int msgid, byte[] params); }

    private final String path;
    private long pos = -1;
    private final StringBuffer partial = new StringBuffer();

    public StreamTail(String path) { this.path = path; }

    /** Reads what is new; returns the number of messages delivered. */
    public int poll(Sink sink) {
        RandomAccessFile f = null;
        int n = 0;
        try {
            f = new RandomAccessFile(path, "r");
            long len = f.length();
            if (pos < 0) pos = lastSessionStart(f, len);
            if (len < pos) { pos = 0; partial.setLength(0); }   /* rotated */
            if (len == pos) return 0;
            f.seek(pos);
            byte[] buf = new byte[(int) Math.min(len - pos, 256 * 1024)];
            f.readFully(buf);
            pos += buf.length;
            for (int i = 0; i < buf.length; i++) {
                char c = (char) (buf[i] & 0xff);
                if (c != '\n') { partial.append(c); continue; }
                if (deliver(partial.toString(), sink)) n++;
                partial.setLength(0);
            }
        } catch (java.io.FileNotFoundException e) {
            /* no iPhone yet */
        } catch (Throwable t) {
            Log.e("stream", t);
        } finally {
            if (f != null) try { f.close(); } catch (Throwable ignored) {}
        }
        return n;
    }

    static boolean deliver(String line, Sink sink) {
        int a = line.indexOf(' ');
        int b = a < 0 ? -1 : line.indexOf(' ', a + 1);
        if (a < 0 || b < 0) return false;
        try {
            int msgid = Integer.parseInt(line.substring(a + 1, b), 16);
            sink.message(msgid, Params.unhex(line, b + 1));
            return true;
        } catch (Throwable t) {
            Log.w("bad stream line: " + t);
            return false;
        }
    }

    /** Offset of the last session marker line, or 0. */
    static long lastSessionStart(RandomAccessFile f, long len) throws java.io.IOException {
        int window = (int) Math.min(len, 256 * 1024);
        byte[] buf = new byte[window];
        f.seek(len - window);
        f.readFully(buf);
        String s = new String(buf, "ISO-8859-1");
        int at = s.lastIndexOf(" 1d02 ");
        if (at < 0) return len - window;
        int lineStart = s.lastIndexOf('\n', at) + 1;
        return len - window + lineStart;
    }
}
