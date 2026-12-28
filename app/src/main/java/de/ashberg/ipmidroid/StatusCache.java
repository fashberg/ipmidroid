package de.ashberg.ipmidroid;

import java.util.HashMap;
import java.util.Map;

// zuletzt bekannter Power-Status je Host (nur im Speicher)
public final class StatusCache {
    private StatusCache() { }

    public static final class Entry {
        public final Bmc.Power power;   // null = Fehler
        public final String error;
        public final long time = System.currentTimeMillis();

        Entry(Bmc.Power p, String e) { power = p; error = e; }
    }

    private static final Map<String, Entry> MAP = new HashMap<>();

    public static synchronized void put(String id, Bmc.Power p, String err) { MAP.put(id, new Entry(p, err)); }

    public static synchronized Entry get(String id) { return MAP.get(id); }

    // Status holen (Hintergrund-Thread): anmelden, abfragen, abmelden
    public static Bmc.Power fetch(Host h) throws Exception {
        Bmc b = Bmc.open(h);
        try {
            Bmc.Power p = b.status();
            put(h.id, p, null);
            return p;
        } finally {
            b.logout();
        }
    }
}
