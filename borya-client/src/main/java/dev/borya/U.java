package dev.borya;

import java.util.HashMap;
import java.util.Map;

/** Мелкие помощники. */
final class U {
    private U() {}

    static Map<String, String> m(String... kv) {
        Map<String, String> r = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null && !kv[i + 1].isEmpty()) r.put(kv[i], kv[i + 1]);
        }
        return r;
    }

    static String n(double d) {
        return String.valueOf(Math.round(d));
    }
}
