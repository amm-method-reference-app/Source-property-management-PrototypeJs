package com.pmui.svc;

import com.pmui.sec.Ctx;
import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Dates;
import com.pmui.util.Db;
import com.pmui.util.Money;
import com.pmui.util.Params;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Referral queue, rate tables, moratoria and reinsurance (treaties / cessions). */
public final class UnderwritingSvc {
    private UnderwritingSvc() {
    }

    public static List<Map<String, Object>> referrals(Ctx c, Params p) throws Exception {
        c.require("UW_READ");
        String st = p.str("status", "PENDING");
        return Db.query("SELECT r.referral_id, r.status, r.reason, r.requested_by, r.requested_at, r.decided_by, r.decision_note, p.policy_id, p.policy_no, p.policy_type, p.total_premium, cu.first_name || ' ' || cu.last_name AS insured FROM uw_referral r JOIN policy p ON p.policy_id = r.policy_id JOIN customer cu ON cu.customer_id = p.customer_id WHERE r.status = ? ORDER BY r.referral_id LIMIT 200", st);
    }

    public static Map<String, Object> decide(final Ctx c, final Params p) throws Exception {
        c.require("UW_DECIDE");
        final long id = p.lng("id", "Referral id");
        final String d = p.req("decision", "Decision", 10);
        if (!d.equals("APPROVED") && !d.equals("DECLINED")) {
            throw BizException.invalid("Decision must be APPROVED or DECLINED");
        }
        final String note = p.req("note", "Note", 200);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> r = Db.queryOne("SELECT * FROM uw_referral WHERE referral_id = ?", id);
                if (r == null) {
                    throw BizException.notFound("Referral");
                }
                if (!"PENDING".equals(r.get("status"))) {
                    throw BizException.conflict("Referral already " + r.get("status"));
                }
                if (c.user.equals(r.get("requested_by")) && !c.has("ADMIN")) {
                    throw BizException.forbidden("You cannot decide a referral you raised");
                }
                long pid = ((Number) r.get("policy_id")).longValue();
                Db.update("UPDATE uw_referral SET status = ?, decided_by = ?, decided_at = CURRENT_TIMESTAMP, decision_note = ? WHERE referral_id = ? AND status = 'PENDING'", d, c.user, note, id);
                PolicySvc.transition(pid, "REFERRED", "APPROVED".equals(d) ? "QUOTE" : "DECLINED");
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        pid, "UW_" + d, Dates.today(), Money.ZERO, PolicySvc.cut(note, 200), c.user);
                WorkflowSvc.notifyUser((String) r.get("requested_by"), "Referral on policy " + Db.scalar("SELECT policy_no FROM policy WHERE policy_id = ?", pid) + " " + d);
                Audit.log(c.user, "UW_DECIDE", "POLICY", pid, "OK", d);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("decision", d);
                return out;
            }
        });
    }

    public static List<Map<String, Object>> rateFactors(Ctx c) throws Exception {
        c.require("UW_READ");
        return Db.query("SELECT factor_type, factor_key, factor, updated_by FROM rate_factor ORDER BY factor_type, factor_key");
    }

    public static Map<String, Object> saveFactor(final Ctx c, final Params p) throws Exception {
        c.require("UW_RATES");
        final String type = p.req("type", "Factor type", 20).toUpperCase();
        final String key = p.req("key", "Factor key", 20).toUpperCase();
        final BigDecimal f = p.money("factor", "Factor");
        if (f.compareTo(new BigDecimal("0.10")) < 0 || f.compareTo(new BigDecimal("5.00")) > 0) {
            throw BizException.invalid("Factor must be between 0.10 and 5.00");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                BigDecimal old = (BigDecimal) Db.scalar("SELECT factor FROM rate_factor WHERE factor_type = ? AND factor_key = ?", type, key);
                if (old == null) {
                    Db.update("INSERT INTO rate_factor(factor_type, factor_key, factor, updated_by) VALUES (?,?,?,?)", type, key, f, c.user);
                } else {
                    Db.update("UPDATE rate_factor SET factor = ?, updated_by = ? WHERE factor_type = ? AND factor_key = ?", f, c.user, type, key);
                }
                Audit.log(c.user, "RATE_FACTOR", "RATE", type + "." + key, "OK", old + "->" + f);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("previous", old);
                return out;
            }
        });
    }

    public static List<Map<String, Object>> moratoria(Ctx c) throws Exception {
        c.require("UW_READ");
        return Db.query("SELECT * FROM moratorium ORDER BY mor_id DESC");
    }

    public static Map<String, Object> saveMoratorium(final Ctx c, final Params p) throws Exception {
        c.require("UW_RATES");
        final String name = p.req("name", "Name", 80);
        final String state = p.req("state", "State", 2).toUpperCase();
        final String zip = p.opt("zipPrefix", "ZIP prefix", 5);
        final java.sql.Date s = p.date("startDate", "Start date");
        final java.sql.Date e = p.date("endDate", "End date");
        if (e.before(s)) {
            throw BizException.invalid("End date cannot be before start date");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                long id = Db.insert("INSERT INTO moratorium(name, state, zip_prefix, start_date, end_date) VALUES (?,?,?,?,?)", name, state, zip, s, e);
                Audit.log(c.user, "MORATORIUM_ADD", "MORATORIUM", id, "OK", name);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("mor_id", id);
                return out;
            }
        });
    }

    public static Map<String, Object> liftMoratorium(final Ctx c, final Params p) throws Exception {
        c.require("UW_RATES");
        final long id = p.lng("id", "Moratorium id");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.update("UPDATE moratorium SET status = 'LIFTED' WHERE mor_id = ? AND status = 'ACTIVE'", id) == 0) {
                    throw BizException.conflict("Moratorium not found or already lifted");
                }
                Audit.log(c.user, "MORATORIUM_LIFT", "MORATORIUM", id, "OK", null);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    // ---- reinsurance ----

    public static Map<String, Object> reinsurance(Ctx c, Params p) throws Exception {
        c.require("UW_READ");
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("treaties", Db.query("SELECT t.*, COALESCE((SELECT SUM(ceded_premium) FROM cession s WHERE s.treaty_id = t.treaty_id),0) AS ceded_premium, COALESCE((SELECT SUM(ceded_loss) FROM cession s WHERE s.treaty_id = t.treaty_id),0) AS ceded_loss FROM treaty t ORDER BY treaty_id"));
        out.put("cessions", Db.query("SELECT s.period, t.name AS treaty, p.policy_no, cl.claim_no, s.ceded_premium, s.ceded_loss FROM cession s JOIN treaty t ON t.treaty_id = s.treaty_id LEFT JOIN policy p ON p.policy_id = s.policy_id LEFT JOIN claim cl ON cl.claim_id = s.claim_id ORDER BY s.cession_id DESC LIMIT 100"));
        return out;
    }

    public static Map<String, Object> saveTreaty(final Ctx c, final Params p) throws Exception {
        c.require("REINS_ADMIN");
        final String name = p.req("name", "Treaty name", 60);
        final String type = p.req("type", "Treaty type", 12);
        if (!type.equals("QUOTA_SHARE") && !type.equals("XOL")) {
            throw BizException.invalid("Type must be QUOTA_SHARE or XOL");
        }
        final BigDecimal pct = type.equals("QUOTA_SHARE") ? p.money("cessionPct", "Cession %") : Money.ZERO;
        if (pct.signum() < 0 || pct.compareTo(BigDecimal.ONE) > 0) {
            throw BizException.invalid("Cession percentage must be between 0 and 1 (e.g. 0.30)");
        }
        final BigDecimal ret = type.equals("XOL") ? p.positiveMoney("retention", "Retention") : Money.ZERO;
        final BigDecimal lim = type.equals("XOL") ? p.positiveMoney("limit", "Limit") : Money.ZERO;
        final java.sql.Date s = p.date("effDate", "Effective date");
        final java.sql.Date e = p.date("expDate", "Expiry date");
        if (!e.after(s)) {
            throw BizException.invalid("Expiry must be after effective date");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                long id = Db.insert("INSERT INTO treaty(name, treaty_type, cession_pct, retention, limit_amt, eff_date, exp_date) VALUES (?,?,?,?,?,?,?)", name, type, pct, ret, lim, s, e);
                Audit.log(c.user, "TREATY_ADD", "TREATY", id, "OK", name);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("treaty_id", id);
                return out;
            }
        });
    }
}
