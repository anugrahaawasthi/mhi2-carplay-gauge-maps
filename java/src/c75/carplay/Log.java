/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import java.io.File;
import java.io.FileWriter;

/** Line log on flash (/mnt/ota/c75cp, survives a restart; rotated once at MAX) plus capture files. */
public final class Log {
    static String path = "/mnt/ota/c75cp/java.log";
    static String persistDir = "/mnt/ota/c75cp";
    static final long MAX = 512L * 1024;
    static final long PERSIST_MAX = 2L * 1024 * 1024;
    static boolean debug;

    private Log() {}

    public static void i(String msg) { write(path, MAX, "I " + msg); }

    public static void d(String msg) { if (debug) write(path, MAX, "D " + msg); }

    public static void w(String msg) { write(path, MAX, "W " + msg); }

    public static void e(String msg, Throwable t) { write(path, MAX, "E " + msg + ": " + t); }

    /** Survives a restart: /mnt/ota is the writable flash partition the HMI uses for its own logs. */
    public static void persist(String file, String msg) {
        new File(persistDir).mkdirs();
        write(persistDir + "/" + file, PERSIST_MAX, msg);
    }

    private static synchronized void write(String p, long max, String msg) {
        FileWriter w = null;
        try {
            File f = new File(p);
            if (f.length() > max) {
                if (p != path) return;                 /* capture files just stop */
                File old = new File(p + ".1");
                old.delete();
                f.renameTo(old);
            }
            if (f.getParentFile() != null) f.getParentFile().mkdirs();
            w = new FileWriter(p, true);
            w.write(System.currentTimeMillis() + " " + msg + "\n");
        } catch (Throwable ignored) {
            /* logging must never break the HMI */
        } finally {
            if (w != null) try { w.close(); } catch (Throwable ignored) {}
        }
    }
}
