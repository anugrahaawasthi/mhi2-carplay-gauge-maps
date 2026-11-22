/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import java.util.Vector;

/** iAP2 message parameters (len16 id16 data, big-endian), decoded from one stream line. */
public final class Params {
    final Vector ids = new Vector();     /* Integer */
    final Vector data = new Vector();    /* byte[] */

    public static Params parse(byte[] b, int off, int len) {
        Params p = new Params();
        int i = off, end = off + len;
        while (i + 4 <= end) {
            int plen = ((b[i] & 0xff) << 8) | (b[i + 1] & 0xff);
            int id = ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
            if (plen < 4 || i + plen > end) break;
            byte[] d = new byte[plen - 4];
            System.arraycopy(b, i + 4, d, 0, d.length);
            p.ids.addElement(new Integer(id));
            p.data.addElement(d);
            i += plen;
        }
        return p;
    }

    public static byte[] unhex(String s, int from) {
        int n = (s.length() - from) / 2;
        byte[] b = new byte[n];
        for (int i = 0; i < n; i++) {
            int hi = Character.digit(s.charAt(from + 2 * i), 16);
            int lo = Character.digit(s.charAt(from + 2 * i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("bad hex");
            b[i] = (byte) ((hi << 4) | lo);
        }
        return b;
    }

    public boolean has(int id) { return find(id) >= 0; }

    int find(int id) {
        for (int i = 0; i < ids.size(); i++) if (((Integer) ids.elementAt(i)).intValue() == id) return i;
        return -1;
    }

    public byte[] raw(int id) {
        int i = find(id);
        return i < 0 ? null : (byte[]) data.elementAt(i);
    }

    /** Unsigned big-endian integer of any width up to 8 bytes; def if absent. */
    public long num(int id, long def) {
        byte[] d = raw(id);
        if (d == null || d.length == 0 || d.length > 8) return def;
        long v = 0;
        for (int i = 0; i < d.length; i++) v = (v << 8) | (d[i] & 0xff);
        return v;
    }

    /** Signed 16-bit value; def if absent. */
    public int s16(int id, int def) {
        byte[] d = raw(id);
        if (d == null || d.length != 2) return def;
        return (short) (((d[0] & 0xff) << 8) | (d[1] & 0xff));
    }

    /** Every occurrence of a repeated signed 16-bit parameter (e.g. junction angles). */
    public int[] s16All(int id) {
        int n = 0;
        for (int i = 0; i < ids.size(); i++) if (((Integer) ids.elementAt(i)).intValue() == id) n++;
        int[] r = new int[n];
        int k = 0;
        for (int i = 0; i < ids.size(); i++) {
            if (((Integer) ids.elementAt(i)).intValue() != id) continue;
            byte[] d = (byte[]) data.elementAt(i);
            r[k++] = d.length == 2 ? (short) (((d[0] & 0xff) << 8) | (d[1] & 0xff)) : 0;
        }
        return r;
    }

    /** uint16 array packed in one parameter. */
    public int[] u16Array(int id) {
        byte[] d = raw(id);
        if (d == null) return null;
        int[] r = new int[d.length / 2];
        for (int i = 0; i < r.length; i++) r[i] = ((d[2 * i] & 0xff) << 8) | (d[2 * i + 1] & 0xff);
        return r;
    }

    /** NUL-terminated UTF-8; null if absent. */
    public String str(int id) {
        byte[] d = raw(id);
        if (d == null) return null;
        int n = d.length;
        while (n > 0 && d[n - 1] == 0) n--;
        try {
            return new String(d, 0, n, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            return new String(d, 0, n);
        }
    }

    public int size() { return ids.size(); }
}
