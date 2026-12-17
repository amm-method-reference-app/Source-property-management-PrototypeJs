package com.pmui.util;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Runtime settings stored in config_setting (editable by admins). Cached for a few seconds. */
public final class Cfg {
    private static final Map<String, String> CACHE = new ConcurrentHashMap<String, String>();
    private static volatile long loadedAt;

    private Cfg() {
    }

    public static void clear() {
        CACHE.clear();
        loadedAt = 0;
    }

    private static void ensure() throws SQLException {
        if (System.currentTimeMillis() - loadedAt < 3000 && !CACHE.isEmpty()) {
            return;
        }
        CACHE.clear();
        for (Map<String, Object> r : Db.query("SELECT cfg_key, cfg_value FROM config_setting")) {
            CACHE.put((String) r.get("cfg_key"), (String) r.get("cfg_value"));
        }
        loadedAt = System.currentTimeMillis();
    }

    public static String get(String key, String dflt) {
        try {
            ensure();
        } catch (SQLException e) {
            return dflt;
        }
        String v = CACHE.get(key);
        return v == null ? dflt : v;
    }

    public static int getInt(String key, int dflt) {
        try {
            return Integer.parseInt(get(key, String.valueOf(dflt)).trim());
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    public static BigDecimal getMoney(String key, String dflt) {
        try {
            return new BigDecimal(get(key, dflt).trim());
        } catch (NumberFormatException e) {
            return new BigDecimal(dflt);
        }
    }
}
