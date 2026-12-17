package com.pmui;

import com.pmui.sec.AuthSvc;
import com.pmui.sec.Ctx;
import com.pmui.tools.DbTool;
import com.pmui.tools.Seed;
import com.pmui.util.Cfg;
import com.pmui.util.Db;
import com.pmui.util.Params;
import java.io.File;
import java.util.Map;

/** Builds a throwaway database under build/test-db/pmui-demo-test (marker-safe path) once per JVM. */
public abstract class TestBase {
    private static boolean ready;

    protected static synchronized void boot() throws Exception {
        if (ready) {
            return;
        }
        deleteTree(new File("build/test-db"));
        System.setProperty("PMUI_TEST", "1");
        Db.init("jdbc:hsqldb:file:build/test-db/pmui-demo-test/pmui;shutdown=true", 4);
        DbTool.init("database");
        System.setProperty("pmui.testpw", "TestPass123");
        Seed.run(new File("build/test-db/creds.txt"));
        ready = true;
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) {
                deleteTree(k);
            }
        }
        f.delete();
    }

    protected static Ctx login(String user) throws Exception {
        String pw = System.getenv("PMUI_DEMO_PASSWORD");
        if (pw == null) {
            pw = readPassword();
        }
        Map<String, Object> r = AuthSvc.login(user, pw);
        return AuthSvc.resolve((String) r.get("token"));
    }

    static String readPassword() throws Exception {
        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader("build/test-db/creds.txt"));
        try {
            String l;
            while ((l = br.readLine()) != null) {
                if (l.startsWith("password=")) {
                    return l.substring(9);
                }
            }
        } finally {
            br.close();
        }
        throw new IllegalStateException("no password in creds");
    }

    protected static Params p(String... kv) {
        return Params.of(kv);
    }

    protected static void resetCfg() {
        Cfg.clear();
    }

    /** First active policy id with the given status, or -1. */
    protected static long anyPolicy(String status) throws Exception {
        Object o = Db.scalar("SELECT MIN(policy_id) FROM policy WHERE status = ?", status);
        return o == null ? -1 : ((Number) o).longValue();
    }
}
