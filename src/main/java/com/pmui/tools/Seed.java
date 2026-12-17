package com.pmui.tools;

import com.pmui.sec.Ctx;
import com.pmui.sec.PasswordHasher;
import com.pmui.svc.BillingSvc;
import com.pmui.svc.ClaimSvc;
import com.pmui.svc.CustomerSvc;
import com.pmui.svc.JobSvc;
import com.pmui.svc.PolicySvc;
import com.pmui.util.BizException;
import com.pmui.util.Dates;
import com.pmui.util.Db;
import com.pmui.util.Log;
import com.pmui.util.Params;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Synthetic demo data. Everything goes through the real services, so business rules apply to seed data too.
 * Passwords: PMUI_DEMO_PASSWORD env var, or a random one written to the (git-ignored) credentials file.
 */
public final class Seed {
    private static final String[] FIRST = {"Alex", "Blair", "Casey", "Dana", "Eli", "Fran", "Gale", "Harper", "Indy", "Jules", "Kai", "Lane", "Morgan", "Nico", "Oak", "Parker", "Quinn", "Rory", "Sage", "Tate"};
    private static final String[] LAST = {"Applegate", "Birchwood", "Cobblestone", "Dunmore", "Eastwick", "Fairbanks", "Greystone", "Hartwell", "Ironside", "Juniper", "Kingsley", "Lockridge", "Marlowe", "Northcott", "Oakhurst", "Pennywhistle", "Quarrel", "Ravenscroft", "Stonebridge", "Thornbury", "Underhill", "Vanterpool", "Wexford", "Yarrow"};
    private static final String[] STREET = {"Maple", "Cedar", "Willow", "Lakeview", "Sunset", "Ridge", "Prairie", "Harbor", "Orchard", "Meadow"};
    private static final String[][] CITY = {{"Austin", "TX", "787"}, {"Dallas", "TX", "752"}, {"Tampa", "FL", "336"}, {"Orlando", "FL", "328"}, {"Columbus", "OH", "432"}, {"Raleigh", "NC", "276"}, {"Atlanta", "GA", "303"}, {"Phoenix", "AZ", "850"}, {"Denver", "CO", "802"}};
    private static final String[] LOSS = {"FIRE", "WIND", "WATER", "THEFT", "LIABILITY", "OTHER"};

    private Seed() {
    }

    static Ctx ctx(String name) throws SQLException {
        Set<String> all = new HashSet<String>();
        for (Map<String, Object> r : Db.query("SELECT perm_code FROM perm")) {
            all.add((String) r.get("perm_code"));
        }
        all.remove("ADMIN");
        return Ctx.system(name, all);
    }

    static void user(String name, String full, String role, String pw) throws SQLException {
        String salt = PasswordHasher.newSalt();
        Db.update("INSERT INTO app_user(username, full_name, email, role_code, pass_salt, pass_hash) VALUES (?,?,?,?,?,?)",
                name, full, name + "@demo.invalid", role, salt, PasswordHasher.hash(pw, salt));
    }

    public static void run(File credFile) throws Exception {
        String pw = System.getenv("PMUI_DEMO_PASSWORD");
        boolean generated = pw == null || pw.length() == 0;
        if (generated) {
            pw = "Demo" + PasswordHasher.newToken().substring(0, 10) + "9";
        }
        if (PasswordHasher.policyViolation(pw) != null) {
            throw new IllegalStateException("PMUI_DEMO_PASSWORD violates the password policy: " + PasswordHasher.policyViolation(pw));
        }
        Object[][] users = {{"admin", "Avery Admin", "ADMIN"}, {"csr1", "Casey Service", "CSR"}, {"csr2", "Cameron Service", "CSR"},
            {"uw1", "Uma Underwriter", "UNDERWRITER"}, {"uw2", "Uri Underwriter", "UNDERWRITER"}, {"adj1", "Adam Adjuster", "ADJUSTER"},
            {"adj2", "Ada Adjuster", "ADJUSTER"}, {"adj3", "Abe Adjuster", "ADJUSTER"}, {"cmgr", "Cleo ClaimsMgr", "CLAIMS_MGR"},
            {"bill1", "Bo Billing", "BILLING"}, {"fin1", "Finn Finance", "FIN_MANAGER"}, {"audit1", "Audrey Auditor", "AUDITOR"}};
        for (Object[] u : users) {
            user((String) u[0], (String) u[1], (String) u[2], pw);
        }
        if (generated) {
            credFile.getParentFile().mkdirs();
            PrintWriter w = new PrintWriter(new FileWriter(credFile));
            try {
                w.println("# Synthetic demo accounts. Same password for all. Generated " + Dates.fmtTs(new java.util.Date()));
                w.println("password=" + pw);
                for (Object[] u : users) {
                    w.println(u[0] + " (" + u[2] + ")");
                }
            } finally {
                w.close();
            }
        }
        for (String[] a : new String[][] {{"AG001", "Redwood Agency", "0.1200"}, {"AG002", "Bluebird Insurance Group", "0.1000"}, {"AG003", "Summit Brokers", "0.1100"}, {"AG004", "Harbor Mutual Agents", "0.0900"}}) {
            Db.update("INSERT INTO agent(agent_code, name, commission_rate) VALUES (?,?,?)", a[0], a[1], new java.math.BigDecimal(a[2]));
        }
        Db.update("INSERT INTO treaty(name, treaty_type, cession_pct, retention, limit_amt, eff_date, exp_date) VALUES ('Property Quota Share 30%','QUOTA_SHARE',0.30,0,0,?,?)", Dates.addDays(Dates.today(), -400), Dates.addDays(Dates.today(), 330));
        Db.update("INSERT INTO treaty(name, treaty_type, cession_pct, retention, limit_amt, eff_date, exp_date) VALUES ('Property Cat XOL 250k xs 100k','XOL',0,100000,250000,?,?)", Dates.addDays(Dates.today(), -400), Dates.addDays(Dates.today(), 330));
        Db.update("INSERT INTO moratorium(name, state, zip_prefix, start_date, end_date) VALUES ('Hurricane season Gulf zone (expired demo)','FL','336',?,?)", Dates.addDays(Dates.today(), -200), Dates.addDays(Dates.today(), -120));

        Db.update("UPDATE config_setting SET cfg_value = '500' WHERE cfg_key = 'policy.max_backdate_days'");
        com.pmui.util.Cfg.clear();
        Ctx csr = ctx("csr1");
        Ctx boss = ctx("cmgr");
        Ctx fin = ctx("fin1");
        Random rnd = new Random(41);
        int fails = 0;
        List<Map<String, Object>> agents = Db.query("SELECT agent_id FROM agent ORDER BY agent_id");
        String[] cons = {"FRAME", "MASONRY", "STEEL"};
        String[] roofs = {"ASPHALT", "TILE", "METAL", "ASPHALT", "ASPHALT"};
        String[] types = {"HO3", "HO3", "HO3", "HO5", "HO6", "DP3"};
        String[] plans = {"ANNUAL", "SEMI", "QUARTERLY", "MONTHLY"};
        long[] custIds = new long[120];
        long[] propIds = new long[120];
        for (int i = 0; i < 120; i++) {
            String[] city = CITY[rnd.nextInt(CITY.length)];
            String last = LAST[rnd.nextInt(LAST.length)];
            Params cp = Params.of("firstName", FIRST[i % FIRST.length], "lastName", last + (i >= LAST.length ? String.valueOf(i / LAST.length) : ""),
                    "email", "cust" + i + "@demo.invalid", "phone", "555-01" + String.format("%02d", i % 100), "dob", (1950 + rnd.nextInt(45)) + "-0" + (1 + rnd.nextInt(9)) + "-1" + rnd.nextInt(9),
                    "addr1", (100 + rnd.nextInt(8900)) + " " + STREET[rnd.nextInt(STREET.length)] + " St", "city", city[0], "state", city[1], "zip", city[2] + String.format("%02d", rnd.nextInt(100)));
            Map<String, Object> cr = CustomerSvc.create(csr, cp.with("force", "true"));
            custIds[i] = ((Number) cr.get("customer_id")).longValue();
            Params pp = Params.of("customerId", String.valueOf(custIds[i]), "addr1", cp.str("addr1"), "city", city[0], "state", city[1], "zip", cp.str("zip"),
                    "yearBuilt", String.valueOf(1940 + rnd.nextInt(80)), "sqFt", String.valueOf(900 + rnd.nextInt(3200)), "construction", cons[rnd.nextInt(3)],
                    "roofType", roofs[rnd.nextInt(roofs.length)], "protectionClass", String.valueOf(2 + rnd.nextInt(7)), "stories", String.valueOf(1 + rnd.nextInt(2)),
                    "dwellingValue", String.valueOf(150000 + rnd.nextInt(45) * 10000) + ".00", "alarm", rnd.nextInt(3) == 0 ? "true" : "false");
            propIds[i] = ((Number) CustomerSvc.addProperty(csr, pp).get("property_id")).longValue();
        }
        int bound = 0;
        int referred = 0;
        long[] policyIds = new long[170];
        int np = 0;
        for (int i = 0; i < 165; i++) {
            int ci = i < 120 ? i : rnd.nextInt(120);
            int daysAgo = 1 + rnd.nextInt(350);
            java.sql.Date eff = Dates.addDays(Dates.today(), -daysAgo);
            try {
                Map<String, Object> prop = Db.queryOne("SELECT dwelling_value FROM property WHERE property_id = ?", propIds[ci]);
                Params q = Params.of("customerId", String.valueOf(custIds[ci]), "propertyId", String.valueOf(propIds[ci]), "type", types[rnd.nextInt(types.length)],
                        "effDate", Dates.fmt(eff), "term", "12", "payPlan", plans[rnd.nextInt(plans.length)], "claimFreeYears", String.valueOf(rnd.nextInt(6)),
                        "agentId", String.valueOf(((Number) agents.get(rnd.nextInt(agents.size())).get("agent_id")).longValue()),
                        "cov_DWELLING_limit", prop.get("dwelling_value").toString(), "cov_DWELLING_ded", rnd.nextBoolean() ? "1000" : "2500");
                if (rnd.nextInt(4) == 0) {
                    q.with("cov_FLOOD_sel", "true");
                }
                if (rnd.nextInt(5) == 0) {
                    q.with("cov_WATER_BACKUP_sel", "true");
                }
                Map<String, Object> saved = PolicySvc.saveQuote(csr, q);
                long pid = ((Number) saved.get("policy_id")).longValue();
                if ("REFERRED".equals(saved.get("status"))) {
                    referred++;
                    continue;
                }
                PolicySvc.bind(csr, Params.of("id", String.valueOf(pid)));
                bound++;
                policyIds[np++] = pid;
            } catch (BizException e) {
                fails++;
                Log.info("seed", "policy " + i + " skipped: " + e.getMessage());
            }
        }
        int payments = 0;
        for (int i = 0; i < np; i++) {
            if (rnd.nextInt(10) < 8) {
                try {
                    Map<String, Object> inv = Db.queryOne("SELECT amount FROM invoice WHERE policy_id = ? ORDER BY due_date LIMIT 1", policyIds[i]);
                    BillingSvc.recordPayment(csr, Params.of("policyId", String.valueOf(policyIds[i]), "amount", inv.get("amount").toString(), "method", "EFT", "reference", "SEED-" + i));
                    payments++;
                } catch (BizException e) {
                    fails++;
                }
            }
        }
        int claims = 0;
        for (int i = 0; i < 70 && np > 0; i++) {
            long pid = policyIds[rnd.nextInt(np)];
            try {
                Map<String, Object> pol = Db.queryOne("SELECT eff_date FROM policy WHERE policy_id = ?", pid);
                long span = (Dates.today().getTime() - ((java.sql.Date) pol.get("eff_date")).getTime()) / 86400000L;
                if (span < 2) {
                    continue;
                }
                java.sql.Date loss = Dates.addDays((java.sql.Date) pol.get("eff_date"), 1 + rnd.nextInt((int) span - 1));
                Map<String, Object> f = ClaimSvc.fnol(csr, Params.of("policyId", String.valueOf(pid), "lossDate", Dates.fmt(loss),
                        "lossType", LOSS[rnd.nextInt(LOSS.length)], "description", "Synthetic loss " + i + ": damage reported by insured"));
                long cid = ((Number) f.get("claim_id")).longValue();
                claims++;
                int path = rnd.nextInt(10);
                if (path < 2) {
                    continue;
                }
                int reserve = 2000 + rnd.nextInt(40) * 1000;
                ClaimSvc.setReserve(boss, Params.of("id", String.valueOf(cid), "amount", reserve + ".00", "reason", "Initial reserve"));
                if (path < 4) {
                    continue;
                }
                ClaimSvc.changeStatus(boss, Params.of("id", String.valueOf(cid), "status", "APPROVED", "reason", "Coverage confirmed"));
                if (path < 6) {
                    continue;
                }
                int amt = reserve / 2;
                Map<String, Object> pay = ClaimSvc.requestPayment(boss, Params.of("id", String.valueOf(cid), "amount", amt + ".00", "payee", "Insured", "payType", "INDEMNITY"));
                long payId = ((Number) pay.get("pay_id")).longValue();
                if ("PENDING".equals(pay.get("status"))) {
                    ClaimSvc.approvePayment(fin, Params.of("payId", String.valueOf(payId)));
                }
                ClaimSvc.issuePayment(boss, Params.of("payId", String.valueOf(payId)));
                if (path == 9) {
                    ClaimSvc.changeStatus(boss, Params.of("id", String.valueOf(cid), "status", "SETTLED", "reason", "Settled with insured"));
                }
            } catch (BizException e) {
                fails++;
                Log.info("seed", "claim " + i + " step skipped: " + e.getMessage());
            }
        }
        Db.update("INSERT INTO task(title, description, assigned_to, due_date, priority, created_by) VALUES ('Weekly SIU case review','Review flagged claims','cmgr',?, 'MEDIUM','seed')", Dates.addDays(Dates.today(), 5));
        Db.update("INSERT INTO task(title, description, assigned_to, due_date, priority, created_by) VALUES ('Reconcile payment batch','Match EFT file to ledger','bill1',?, 'HIGH','seed')", Dates.addDays(Dates.today(), -2));
        Db.update("INSERT INTO task(title, description, assigned_to, due_date, priority, created_by) VALUES ('Quarterly rate review','Check factor table drift','uw1',?, 'LOW','seed')", Dates.addDays(Dates.today(), 20));
        Db.update("UPDATE config_setting SET cfg_value = '30' WHERE cfg_key = 'policy.max_backdate_days'");
        com.pmui.util.Cfg.clear();
        JobSvc.run(fin, "PAYMENT");
        JobSvc.run(fin, "REINSURANCE");
        JobSvc.run(fin, "FRAUD");
        Log.info("seed", "customers=120 bound=" + bound + " referred=" + referred + " payments=" + payments + " claims=" + claims + " skipped=" + fails);
        System.out.println("Seed complete: bound=" + bound + " referred=" + referred + " payments=" + payments + " claims=" + claims + " skipped=" + fails);
        if (generated) {
            System.out.println("Demo credentials written to " + credFile.getPath());
        }
    }
}
