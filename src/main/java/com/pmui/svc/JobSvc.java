package com.pmui.svc;

import com.pmui.sec.Ctx;
import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Cfg;
import com.pmui.util.Dates;
import com.pmui.util.Db;
import com.pmui.util.Log;
import com.pmui.util.Money;
import com.pmui.util.Params;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Repeatable batch jobs. Each run is recorded in job_run; each item is processed in its own transaction. */
public final class JobSvc {
    public static final String[] JOBS = {"RENEWAL", "EXPIRATION", "FRAUD", "PAYMENT", "RESERVE", "REINSURANCE"};
    private static final Map<String, Boolean> RUNNING = new ConcurrentHashMap<String, Boolean>();

    private JobSvc() {
    }

    public static String describe(String code) {
        if ("RENEWAL".equals(code)) {
            return "Creates renewal quotes for active policies expiring within the lead window";
        }
        if ("EXPIRATION".equals(code)) {
            return "Expires active policies past their expiry date; voids unpaid invoices";
        }
        if ("FRAUD".equals(code)) {
            return "Re-scores open claims and flags high scores for SIU";
        }
        if ("PAYMENT".equals(code)) {
            return "Marks overdue invoices and applies late fees after the grace period";
        }
        if ("RESERVE".equals(code)) {
            return "Creates review tasks for open claims with stale or inadequate reserves";
        }
        if ("REINSURANCE".equals(code)) {
            return "Allocates ceded premium and losses to active treaties for the period";
        }
        return code;
    }

    public static Map<String, Object> list(Ctx c) throws Exception {
        c.require("JOB_READ");
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        java.util.ArrayList<Map<String, Object>> defs = new java.util.ArrayList<Map<String, Object>>();
        for (String j : JOBS) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("code", j);
            m.put("description", describe(j));
            m.put("schedule", Cfg.get("job." + j.toLowerCase() + ".schedule", "daily 02:00"));
            Map<String, Object> last = Db.queryOne("SELECT status, started, processed, message FROM job_run WHERE job_code = ? ORDER BY run_id DESC LIMIT 1", j);
            m.put("last", last);
            defs.add(m);
        }
        out.put("jobs", defs);
        out.put("runs", Db.query("SELECT run_id, job_code, started, finished, status, processed, message, run_by FROM job_run ORDER BY run_id DESC LIMIT 50"));
        return out;
    }

    public static Map<String, Object> run(Ctx c, Params p) throws Exception {
        return run(c, p.req("job", "Job", 20));
    }

    /** Runs a job once; a second concurrent run of the same job is refused. */
    public static Map<String, Object> run(Ctx c, String job) throws Exception {
        c.require("JOB_RUN");
        boolean known = false;
        for (String j : JOBS) {
            known |= j.equals(job);
        }
        if (!known) {
            throw BizException.invalid("Unknown job " + job);
        }
        if (RUNNING.put(job, Boolean.TRUE) != null) {
            throw BizException.conflict("Job " + job + " is already running");
        }
        long runId = Db.insert("INSERT INTO job_run(job_code, started, status, run_by) VALUES (?, CURRENT_TIMESTAMP, 'RUNNING', ?)", job, c.user);
        int processed = 0;
        int failed = 0;
        String msg;
        try {
            int[] r = dispatch(c, job);
            processed = r[0];
            failed = r[1];
            msg = processed + " processed, " + failed + " failed";
            Db.update("UPDATE job_run SET finished = CURRENT_TIMESTAMP, status = ?, processed = ?, message = ? WHERE run_id = ?", failed == 0 ? "SUCCESS" : "FAILED", processed, msg, runId);
        } catch (Exception e) {
            msg = "Job aborted: " + e.getMessage();
            Db.update("UPDATE job_run SET finished = CURRENT_TIMESTAMP, status = 'FAILED', processed = ?, message = ? WHERE run_id = ?", processed, PolicySvc.cut(msg, 400), runId);
            AdminSvc.logError(c.user, "job." + job, msg);
            Log.error("job." + job, msg);
        } finally {
            RUNNING.remove(job);
        }
        Audit.log(c.user, "JOB_RUN", "JOB", job, failed == 0 ? "OK" : "FAIL", msg);
        Log.info("job." + job, msg);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("run_id", runId);
        out.put("job", job);
        out.put("processed", processed);
        out.put("failed", failed);
        out.put("message", msg);
        return out;
    }

    private static int[] dispatch(Ctx c, String job) throws Exception {
        if ("RENEWAL".equals(job)) {
            return renewals(c);
        }
        if ("EXPIRATION".equals(job)) {
            return expirations(c);
        }
        if ("FRAUD".equals(job)) {
            return fraud(c);
        }
        if ("PAYMENT".equals(job)) {
            return payments(c);
        }
        if ("RESERVE".equals(job)) {
            return reserves(c);
        }
        return reinsurance(c);
    }

    private static int[] renewals(Ctx c) throws Exception {
        int lead = Cfg.getInt("job.renewal.lead_days", 60);
        List<Map<String, Object>> due = Db.query("SELECT policy_id, policy_no FROM policy p WHERE status = 'ACTIVE' AND exp_date BETWEEN CURRENT_DATE AND ? AND NOT EXISTS (SELECT 1 FROM policy r WHERE r.renewal_of = p.policy_id) ORDER BY exp_date",
                Dates.addDays(Dates.today(), lead));
        int ok = 0;
        int bad = 0;
        for (Map<String, Object> pol : due) {
            try {
                PolicySvc.renew(Ctx.system(c.user, java.util.Collections.singleton("POL_RENEW")), ((Number) pol.get("policy_id")).longValue(), false);
                ok++;
            } catch (Exception e) {
                bad++;
                AdminSvc.logError(c.user, "job.RENEWAL", pol.get("policy_no") + ": " + e.getMessage());
            }
        }
        return new int[] {ok, bad};
    }

    private static int[] expirations(final Ctx c) throws Exception {
        List<Map<String, Object>> due = Db.query("SELECT policy_id, policy_no FROM policy WHERE status = 'ACTIVE' AND exp_date < CURRENT_DATE");
        int ok = 0;
        int bad = 0;
        for (final Map<String, Object> pol : due) {
            try {
                Db.tx(new Db.Unit<Object>() {
                    public Object run() throws Exception {
                        long id = ((Number) pol.get("policy_id")).longValue();
                        boolean renewed = Db.count("SELECT COUNT(*) FROM policy WHERE renewal_of = ? AND status = 'ACTIVE'", id) > 0;
                        PolicySvc.transition(id, "ACTIVE", renewed ? "RENEWED" : "EXPIRED");
                        Db.update("UPDATE invoice SET status = 'VOID' WHERE policy_id = ? AND status = 'OPEN' AND paid_amount = 0 AND due_date > ?", id, Dates.addDays(Dates.today(), -1));
                        Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                                id, "EXPIRE", Dates.today(), Money.ZERO, renewed ? "Replaced by renewal" : "Expired", "job");
                        return null;
                    }
                });
                ok++;
            } catch (Exception e) {
                bad++;
                AdminSvc.logError(c.user, "job.EXPIRATION", pol.get("policy_no") + ": " + e.getMessage());
            }
        }
        return new int[] {ok, bad};
    }

    private static int[] fraud(Ctx c) throws Exception {
        int ok = 0;
        int bad = 0;
        for (final Map<String, Object> cl : Db.query("SELECT claim_id, claim_no FROM claim WHERE status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED')")) {
            try {
                Db.tx(new Db.Unit<Object>() {
                    public Object run() throws Exception {
                        return FraudSvc.score(((Number) cl.get("claim_id")).longValue());
                    }
                });
                ok++;
            } catch (Exception e) {
                bad++;
                AdminSvc.logError(c.user, "job.FRAUD", cl.get("claim_no") + ": " + e.getMessage());
            }
        }
        return new int[] {ok, bad};
    }

    /** Overdue marking is idempotent: the late fee is only applied once per invoice (late_fee = 0). */
    private static int[] payments(Ctx c) throws Exception {
        int grace = Cfg.getInt("billing.grace_days", 10);
        BigDecimal fee = Cfg.getMoney("billing.late_fee", "15.00");
        int n = 0;
        for (Map<String, Object> inv : Db.query("SELECT inv_id, inv_no, status, late_fee FROM invoice WHERE status IN ('OPEN','PARTIAL','OVERDUE') AND due_date < ?", Dates.addDays(Dates.today(), -grace))) {
            Db.update("UPDATE invoice SET status = 'OVERDUE', late_fee = CASE WHEN late_fee = 0 THEN ? ELSE late_fee END WHERE inv_id = ?", fee, inv.get("inv_id"));
            if (Money.nz(inv.get("late_fee")).signum() == 0) {
                n++;
            }
        }
        return new int[] {n, 0};
    }

    private static int[] reserves(Ctx c) throws Exception {
        int stale = Cfg.getInt("job.reserve.stale_days", 60);
        int n = 0;
        for (Map<String, Object> cl : Db.query("SELECT cl.claim_id, cl.claim_no, cl.adjuster, cl.total_reserve, cl.total_paid FROM claim cl WHERE cl.status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED') AND cl.adjuster IS NOT NULL")) {
            long id = ((Number) cl.get("claim_id")).longValue();
            Object last = Db.scalar("SELECT MAX(ts) FROM claim_reserve WHERE claim_id = ?", id);
            boolean staleRes = last == null || ((java.util.Date) last).before(Dates.addDays(Dates.today(), -stale));
            boolean tight = Money.nz(cl.get("total_reserve")).signum() > 0 && Money.nz(cl.get("total_paid")).compareTo(Money.nz(cl.get("total_reserve")).multiply(new BigDecimal("0.90"))) >= 0;
            if ((staleRes || tight) && Db.count("SELECT COUNT(*) FROM task WHERE entity_type = 'CLAIM' AND entity_id = ? AND status = 'OPEN' AND title LIKE 'Review reserve%'", id) == 0) {
                WorkflowSvc.createTaskInternal("Review reserve on " + cl.get("claim_no"), tight ? "Paid is 90%+ of reserve" : "Reserve not reviewed in " + stale + " days",
                        (String) cl.get("adjuster"), Dates.addDays(Dates.today(), 7), "MEDIUM", "CLAIM", id, "job");
                n++;
            }
        }
        return new int[] {n, 0};
    }

    /** Quota share cedes a percentage of written premium on bound policies and of paid losses; XOL cedes loss above retention. */
    private static int[] reinsurance(Ctx c) throws Exception {
        String period = Dates.period(new java.util.Date());
        int n = 0;
        for (Map<String, Object> t : Db.query("SELECT * FROM treaty WHERE status = 'ACTIVE' AND eff_date <= CURRENT_DATE AND exp_date >= CURRENT_DATE")) {
            long tid = ((Number) t.get("treaty_id")).longValue();
            if ("QUOTA_SHARE".equals(t.get("treaty_type"))) {
                BigDecimal pct = (BigDecimal) t.get("cession_pct");
                for (Map<String, Object> pol : Db.query("SELECT policy_id, premium FROM policy WHERE status = 'ACTIVE' AND eff_date BETWEEN ? AND ? AND NOT EXISTS (SELECT 1 FROM cession s WHERE s.treaty_id = ? AND s.policy_id = policy.policy_id AND s.claim_id IS NULL)",
                        t.get("eff_date"), t.get("exp_date"), tid)) {
                    Db.update("INSERT INTO cession(treaty_id, policy_id, claim_id, ceded_premium, ceded_loss, period) VALUES (?,?,NULL,?,0,?)",
                            tid, pol.get("policy_id"), Money.round(Money.nz(pol.get("premium")).multiply(pct)), period);
                    n++;
                }
                for (Map<String, Object> cl : Db.query("SELECT claim_id, policy_id, total_paid FROM claim WHERE total_paid > 0 AND NOT EXISTS (SELECT 1 FROM cession s WHERE s.treaty_id = ? AND s.claim_id = claim.claim_id)", tid)) {
                    Db.update("INSERT INTO cession(treaty_id, policy_id, claim_id, ceded_premium, ceded_loss, period) VALUES (?,?,?,0,?,?)",
                            tid, cl.get("policy_id"), cl.get("claim_id"), Money.round(Money.nz(cl.get("total_paid")).multiply(pct)), period);
                    n++;
                }
            } else {
                BigDecimal ret = Money.nz(t.get("retention"));
                BigDecimal lim = Money.nz(t.get("limit_amt"));
                for (Map<String, Object> cl : Db.query("SELECT claim_id, policy_id, total_paid FROM claim WHERE total_paid > ? AND NOT EXISTS (SELECT 1 FROM cession s WHERE s.treaty_id = ? AND s.claim_id = claim.claim_id)", ret, tid)) {
                    BigDecimal ceded = Money.nz(cl.get("total_paid")).subtract(ret).min(lim);
                    Db.update("INSERT INTO cession(treaty_id, policy_id, claim_id, ceded_premium, ceded_loss, period) VALUES (?,?,?,0,?,?)", tid, cl.get("policy_id"), cl.get("claim_id"), ceded, period);
                    n++;
                }
            }
        }
        return new int[] {n, 0};
    }
}
