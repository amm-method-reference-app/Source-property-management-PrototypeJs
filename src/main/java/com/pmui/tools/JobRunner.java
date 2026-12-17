package com.pmui.tools;

import com.pmui.sec.Ctx;
import com.pmui.svc.JobSvc;
import com.pmui.util.Db;
import com.pmui.util.Log;
import com.pmui.web.AppConfig;
import java.io.File;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Headless batch entry point for schedulers (Windows Task Scheduler / cron). Runs as the pseudo-user "scheduler". */
public final class JobRunner {
    private JobRunner() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.err.println("usage: JobRunner RENEWAL|EXPIRATION|FRAUD|PAYMENT|RESERVE|REINSURANCE");
            System.exit(2);
        }
        AppConfig cfg = AppConfig.load();
        DemoGuard.checkUrl(cfg.dbUrl());
        Log.init(new File(cfg.get("log.file", "data/logs/pmui.log")), false);
        Db.init(cfg.dbUrl(), 2);
        int code = 0;
        try {
            Set<String> perms = new HashSet<String>();
            for (Map<String, Object> r : Db.query("SELECT perm_code FROM perm")) {
                perms.add((String) r.get("perm_code"));
            }
            perms.remove("ADMIN");
            Map<String, Object> res = JobSvc.run(Ctx.system("scheduler", perms), args[0].toUpperCase());
            System.out.println(res.get("job") + ": " + res.get("message"));
            code = ((Number) res.get("failed")).intValue() == 0 ? 0 : 1;
        } catch (Exception e) {
            System.err.println("Job failed: " + e.getMessage());
            code = 1;
        } finally {
            Db.close();
        }
        System.exit(code);
    }
}
