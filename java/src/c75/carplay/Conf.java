/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Hashtable;

/**
 * Options from /mnt/app/c75cp/c75cp.conf (key=value, '#' comments). The native library
 * reads the same file. Every option has a safe default, so a missing file is fine.
 * See install/c75cp.conf for what each one does.
 */
public final class Conf {
    public static final String PATH = "/mnt/app/c75cp/c75cp.conf";

    final Hashtable values = new Hashtable();

    public static Conf load(String path) {
        Conf c = new Conf();
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(path));
            for (String line; (line = r.readLine()) != null; ) c.parseLine(line);
        } catch (Throwable t) {
            Log.w("config " + path + " not read (" + t + "), defaults used");
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) {}
        }
        return c;
    }

    void parseLine(String line) {
        String s = line;
        int hash = s.indexOf(" #");
        if (hash < 0) hash = s.indexOf("\t#");
        if (hash >= 0) s = s.substring(0, hash);     /* inline comment */
        s = s.trim();
        if (s.length() == 0 || s.charAt(0) == '#') return;
        int eq = s.indexOf('=');
        if (eq <= 0) return;
        values.put(s.substring(0, eq).trim(), s.substring(eq + 1).trim());
    }

    public String str(String key, String def) {
        Object v = values.get(key);
        return v == null ? def : (String) v;
    }

    public int num(String key, int def) {
        String v = str(key, null);
        if (v == null) return def;
        try {
            return v.startsWith("0x") ? Integer.parseInt(v.substring(2), 16) : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public boolean on(String key, boolean def) {
        String v = str(key, null);
        if (v == null) return def;
        return v.equals("1") || v.equalsIgnoreCase("yes") || v.equalsIgnoreCase("on") || v.equalsIgnoreCase("true");
    }
}
