package com.pmui.tools;

import com.pmui.util.Db;
import com.pmui.util.Log;
import com.pmui.web.AppConfig;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Command line: init | seed | reset &lt;typed phrase&gt;. Usage: java com.pmui.tools.DbTool init */
public final class DbTool {
    private DbTool() {
    }

    /** Splits a script into statements on ';' at end of line, ignoring -- comments. */
    static List<String> statements(File f) throws IOException {
        List<String> out = new ArrayList<String>();
        BufferedReader r = new BufferedReader(new FileReader(f));
        try {
            StringBuilder cur = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) {
                String t = line.trim();
                if (t.startsWith("--") || t.length() == 0) {
                    continue;
                }
                cur.append(line).append('\n');
                if (t.endsWith(";")) {
                    String s = cur.toString().trim();
                    out.add(s.substring(0, s.length() - 1));
                    cur.setLength(0);
                }
            }
        } finally {
            r.close();
        }
        return out;
    }

    public static void init(String dbDir) throws Exception {
        if (Db.count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'CUSTOMER'") > 0) {
            throw new IllegalStateException("Schema already exists; use reset (typed phrase) to rebuild");
        }
        for (String name : new String[] {"001-schema.sql", "002-reference-data.sql"}) {
            File f = new File(dbDir, name);
            int n = 0;
            for (String s : statements(f)) {
                Db.execScript(s);
                n++;
            }
            Log.info("dbtool", "Applied " + name + " (" + n + " statements)");
        }
    }

    public static void reset(String dbDir, String phrase) throws Exception {
        if (!DemoGuard.RESET_PHRASE.equals(phrase)) {
            throw new IllegalStateException("Reset refused: type the exact phrase \"" + DemoGuard.RESET_PHRASE + "\" as the second argument");
        }
        DemoGuard.checkMarker();
        Db.execScript("DROP SCHEMA PUBLIC CASCADE");
        Log.info("dbtool", "All demo objects dropped");
        init(dbDir);
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.err.println("usage: DbTool init | seed | reset \"" + DemoGuard.RESET_PHRASE + "\"");
            System.exit(2);
        }
        AppConfig cfg = AppConfig.load();
        DemoGuard.checkUrl(cfg.dbUrl());
        Log.init(new File(cfg.get("log.file", "data/logs/pmui.log")), false);
        Db.init(cfg.dbUrl(), 2);
        int code = 0;
        try {
            String dbDir = cfg.get("db.scripts", "database");
            if ("init".equals(args[0])) {
                init(dbDir);
            } else if ("seed".equals(args[0])) {
                DemoGuard.checkMarker();
                if (!DemoGuard.isEmpty()) {
                    throw new IllegalStateException("Seed refused: target already holds data (use reset first)");
                }
                Seed.run(new File(cfg.get("credentials.file", "data/demo-credentials.txt")));
            } else if ("reset".equals(args[0])) {
                reset(dbDir, args.length > 1 ? args[1] : null);
            } else {
                throw new IllegalStateException("Unknown command " + args[0]);
            }
        } catch (SQLException e) {
            System.err.println("Database error: " + e.getMessage());
            code = 1;
        } catch (IllegalStateException e) {
            System.err.println(e.getMessage());
            code = 1;
        } finally {
            Db.close();
        }
        System.exit(code);
    }
}
