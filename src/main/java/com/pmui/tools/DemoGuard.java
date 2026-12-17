package com.pmui.tools;

import com.pmui.util.Db;
import java.sql.SQLException;

/** Safety checks shared by init, seed and reset: only the labeled, local demo datastore may be touched. */
public final class DemoGuard {
    public static final String MARKER = "PMUI-M041-DEMO";
    public static final String RESET_PHRASE = "DELETE DEMO DATA";

    private DemoGuard() {
    }

    /** URL must be an embedded local file database whose path contains the folder name pmui-demo. */
    public static void checkUrl(String url) {
        if (url == null || !url.startsWith("jdbc:hsqldb:file:")) {
            throw new IllegalStateException("Refusing: only embedded local file databases (jdbc:hsqldb:file:) are allowed, got " + url);
        }
        String path = url.substring("jdbc:hsqldb:file:".length()).toLowerCase().replace('\\', '/');
        if (path.indexOf("pmui-demo") < 0 || path.indexOf("..") >= 0) {
            throw new IllegalStateException("Refusing: database path must contain 'pmui-demo' and no '..': " + url);
        }
    }

    /** The open database must carry the demo marker row. */
    public static void checkMarker() throws SQLException {
        Object v;
        try {
            v = Db.scalar("SELECT cfg_value FROM config_setting WHERE cfg_key = 'demo.marker'");
        } catch (SQLException e) {
            throw new IllegalStateException("Refusing: database has no demo marker (not initialised by this tool)");
        }
        if (!MARKER.equals(v)) {
            throw new IllegalStateException("Refusing: demo marker missing or wrong");
        }
    }

    public static boolean isEmpty() throws SQLException {
        return Db.count("SELECT COUNT(*) FROM customer") == 0 && Db.count("SELECT COUNT(*) FROM policy") == 0;
    }
}
