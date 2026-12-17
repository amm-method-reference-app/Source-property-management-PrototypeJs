package com.pmui.svc;

import com.pmui.sec.Ctx;
import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Cfg;
import com.pmui.util.Dates;
import com.pmui.util.Db;
import com.pmui.util.Money;
import com.pmui.util.Params;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Policy lifecycle: quote -> (referral) -> bind -> endorse / renew / cancel / reinstate. */
public final class PolicySvc {
    private PolicySvc() {
    }

    /** Allowed status transitions, enforced here and nowhere else. */
    public static boolean canTransition(String from, String to) {
        if ("QUOTE".equals(from)) {
            return "REFERRED".equals(to) || "ACTIVE".equals(to) || "DECLINED".equals(to);
        }
        if ("REFERRED".equals(from)) {
            return "QUOTE".equals(to) || "DECLINED".equals(to);
        }
        if ("ACTIVE".equals(from)) {
            return "CANCELLED".equals(to) || "EXPIRED".equals(to) || "RENEWED".equals(to);
        }
        if ("CANCELLED".equals(from)) {
            return "ACTIVE".equals(to);
        }
        return false;
    }

    static void transition(long policyId, String from, String to) throws SQLException {
        if (!canTransition(from, to)) {
            throw BizException.conflict("Policy cannot move from " + from + " to " + to);
        }
        int n = Db.update("UPDATE policy SET status = ? WHERE policy_id = ? AND status = ?", to, policyId, from);
        if (n != 1) {
            throw BizException.conflict("Policy status changed by another user; reload and retry");
        }
    }

    public static Map<String, Object> load(long id) throws SQLException {
        Map<String, Object> p = Db.queryOne("SELECT * FROM policy WHERE policy_id = ?", id);
        if (p == null) {
            throw BizException.notFound("Policy");
        }
        return p;
    }

    public static List<Map<String, Object>> search(Ctx c, Params p) throws Exception {
        c.require("POL_READ");
        StringBuilder sql = new StringBuilder("SELECT p.policy_id, p.policy_no, p.policy_type, p.status, p.eff_date, p.exp_date, p.total_premium,"
                + " c.cust_no, c.first_name || ' ' || c.last_name AS insured, pr.addr1 || ', ' || pr.city AS location"
                + " FROM policy p JOIN customer c ON c.customer_id = p.customer_id JOIN property pr ON pr.property_id = p.property_id WHERE 1=1");
        List<Object> a = new ArrayList<Object>();
        if (p.str("policyNo") != null) {
            sql.append(" AND p.policy_no LIKE ?");
            a.add(p.str("policyNo").toUpperCase() + "%");
        }
        if (p.str("status") != null) {
            sql.append(" AND p.status = ?");
            a.add(p.str("status"));
        }
        if (p.str("type") != null) {
            sql.append(" AND p.policy_type = ?");
            a.add(p.str("type"));
        }
        if (p.str("lastName") != null) {
            sql.append(" AND UPPER(c.last_name) LIKE ?");
            a.add(CustomerSvc.like(p.str("lastName")));
        }
        if (p.str("customerId") != null) {
            sql.append(" AND p.customer_id = ?");
            a.add(p.lng("customerId", "Customer"));
        }
        if (p.str("expFrom") != null) {
            sql.append(" AND p.exp_date >= ?");
            a.add(p.date("expFrom", "Expiry from"));
        }
        if (p.str("expTo") != null) {
            sql.append(" AND p.exp_date <= ?");
            a.add(p.date("expTo", "Expiry to"));
        }
        sql.append(" ORDER BY p.policy_id DESC LIMIT ").append(p.limit(Cfg.getInt("search.max_rows", 200)));
        return Db.query(sql.toString(), a.toArray());
    }

    public static Map<String, Object> get(Ctx c, Params p) throws Exception {
        c.require("POL_READ");
        long id = p.lng("id", "Policy id");
        Map<String, Object> out = new LinkedHashMap<String, Object>(load(id));
        out.put("customer", Db.queryOne("SELECT customer_id, cust_no, first_name, last_name, email, phone FROM customer WHERE customer_id = ?", out.get("customer_id")));
        out.put("property", Db.queryOne("SELECT * FROM property WHERE property_id = ?", out.get("property_id")));
        out.put("agent", out.get("agent_id") == null ? null : Db.queryOne("SELECT agent_code, name FROM agent WHERE agent_id = ?", out.get("agent_id")));
        out.put("coverages", Db.query("SELECT pc.cov_code, d.description, pc.limit_amt, pc.deductible, pc.premium FROM policy_coverage pc JOIN coverage_def d ON d.cov_code = pc.cov_code WHERE pc.policy_id = ? ORDER BY pc.pc_id", id));
        out.put("transactions", Db.query("SELECT txn_type, eff_date, premium_change, description, created_by, ts FROM policy_txn WHERE policy_id = ? ORDER BY txn_id", id));
        out.put("invoices", Db.query("SELECT inv_id, inv_no, due_date, amount, paid_amount, late_fee, status FROM invoice WHERE policy_id = ? ORDER BY due_date", id));
        out.put("claims", Db.query("SELECT claim_id, claim_no, loss_date, loss_type, status, total_paid FROM claim WHERE policy_id = ? ORDER BY claim_id DESC", id));
        out.put("referrals", Db.query("SELECT referral_id, reason, status, requested_by, decided_by, decision_note, requested_at FROM uw_referral WHERE policy_id = ? ORDER BY referral_id DESC", id));
        out.put("balance", BillingSvc.balance(id));
        return out;
    }

    public static List<Map<String, Object>> coverageDefs(Ctx c) throws Exception {
        c.require("POL_READ");
        return Db.query("SELECT * FROM coverage_def ORDER BY required DESC, cov_code");
    }

    public static List<Map<String, Object>> agents(Ctx c) throws Exception {
        c.require("POL_READ");
        return Db.query("SELECT agent_id, agent_code, name, commission_rate FROM agent WHERE status = 'ACTIVE' ORDER BY name");
    }

    // ---------------------------------------------------------------- rating

    static final RatingEngine.FactorTable DB_FACTORS = new RatingEngine.FactorTable() {
        public BigDecimal factor(String type, String key) {
            try {
                Object o = Db.scalar("SELECT factor FROM rate_factor WHERE factor_type = ? AND factor_key = ?", type, key);
                return o == null ? BigDecimal.ONE : (BigDecimal) o;
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    };

    /** Parses cov_CODE_limit / cov_CODE_ded / cov_CODE_sel parameters into worksheet lines. */
    static List<RatingEngine.Line> linesFrom(Params p, BigDecimal dwellingValue) throws SQLException {
        List<RatingEngine.Line> lines = new ArrayList<RatingEngine.Line>();
        for (Map<String, Object> d : Db.query("SELECT * FROM coverage_def ORDER BY required DESC, cov_code")) {
            String code = (String) d.get("cov_code");
            boolean req = Boolean.TRUE.equals(d.get("required"));
            if (!req && !p.bool("cov_" + code + "_sel")) {
                continue;
            }
            BigDecimal lim = p.str("cov_" + code + "_limit") == null ? Money.nz(d.get("default_limit")) : p.nonNegMoney("cov_" + code + "_limit", code + " limit");
            BigDecimal ded = p.str("cov_" + code + "_ded") == null ? Money.nz(d.get("default_ded")) : p.nonNegMoney("cov_" + code + "_ded", code + " deductible");
            if ("DWELLING".equals(code)) {
                if (lim.compareTo(dwellingValue.multiply(new BigDecimal("1.25"))) > 0) {
                    throw BizException.invalid("Dwelling limit exceeds 125% of the property's dwelling value");
                }
                if (lim.compareTo(dwellingValue.multiply(new BigDecimal("0.80"))) < 0) {
                    throw BizException.invalid("Dwelling limit must be at least 80% of the dwelling value (insurance-to-value)");
                }
            }
            lines.add(new RatingEngine.Line(code, lim, ded, (BigDecimal) d.get("rate_per_1000")));
        }
        if (lines.isEmpty()) {
            throw BizException.invalid("Select at least one coverage");
        }
        return lines;
    }

    static RatingEngine.Risk riskFrom(Map<String, Object> prop, String type, int cfy, int term) {
        RatingEngine.Risk r = new RatingEngine.Risk();
        r.policyType = type;
        r.construction = (String) prop.get("construction");
        r.roofType = (String) prop.get("roof_type");
        r.state = (String) prop.get("state");
        r.protectionClass = ((Number) prop.get("protection_class")).intValue();
        r.yearBuilt = ((Number) prop.get("year_built")).intValue();
        r.currentYear = Calendar.getInstance().get(Calendar.YEAR);
        r.claimFreeYears = cfy;
        r.alarm = Boolean.TRUE.equals(prop.get("alarm"));
        r.termMonths = term;
        return r;
    }

    static RatingEngine.Result rateWith(Map<String, Object> prop, String type, int cfy, int term, List<RatingEngine.Line> lines) {
        return RatingEngine.rate(riskFrom(prop, type, cfy, term), lines, DB_FACTORS,
                Cfg.getMoney("rating.policy_fee", "25.00"), Cfg.getMoney("rating.tax_rate", "0.0300"),
                Cfg.getMoney("rating.min_premium", "300.00"));
    }

    /** Underwriting rules; returns referral reasons (empty = auto-acceptable). */
    static List<String> uwReasons(Map<String, Object> prop, List<RatingEngine.Line> lines, java.sql.Date eff) throws SQLException {
        List<String> reasons = new ArrayList<String>();
        int age = Calendar.getInstance().get(Calendar.YEAR) - ((Number) prop.get("year_built")).intValue();
        if (age > Cfg.getInt("uw.max_home_age", 60)) {
            reasons.add("Home age " + age + " exceeds " + Cfg.getInt("uw.max_home_age", 60) + " years");
        }
        if (((Number) prop.get("protection_class")).intValue() >= 9) {
            reasons.add("Protection class " + prop.get("protection_class") + " (poor fire protection)");
        }
        if ("WOOD_SHAKE".equals(prop.get("roof_type"))) {
            reasons.add("Wood shake roof");
        }
        BigDecimal referAbove = Cfg.getMoney("uw.refer_dwelling_above", "750000");
        for (RatingEngine.Line l : lines) {
            if ("DWELLING".equals(l.code) && l.limit.compareTo(referAbove) > 0) {
                reasons.add("Dwelling limit above " + referAbove.toPlainString());
            }
        }
        if (Db.count("SELECT COUNT(*) FROM claim cl JOIN policy p ON p.policy_id = cl.policy_id WHERE p.property_id = ? AND cl.loss_date > ?",
                prop.get("property_id"), Dates.addMonths(Dates.today(), -36)) >= 2) {
            reasons.add("Two or more losses at this location in 3 years");
        }
        return reasons;
    }

    static Map<String, Object> activeMoratorium(Map<String, Object> prop, java.sql.Date eff) throws SQLException {
        return Db.queryOne("SELECT name, end_date FROM moratorium WHERE status = 'ACTIVE' AND state = ? AND (zip_prefix IS NULL OR ? LIKE zip_prefix || '%') AND ? BETWEEN start_date AND end_date",
                prop.get("state"), prop.get("zip"), eff);
    }

    static Map<String, Object> resultMap(RatingEngine.Result r) {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        List<Map<String, Object>> ls = new ArrayList<Map<String, Object>>();
        for (RatingEngine.Line l : r.lines) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("cov_code", l.code);
            m.put("limit_amt", l.limit);
            m.put("deductible", l.deductible);
            m.put("premium", l.premium);
            ls.add(m);
        }
        out.put("lines", ls);
        List<Map<String, Object>> fs = new ArrayList<Map<String, Object>>();
        for (Map.Entry<String, BigDecimal> e : r.factors.entrySet()) {
            Map<String, Object> m = new HashMap<String, Object>();
            m.put("name", e.getKey());
            m.put("factor", e.getValue());
            fs.add(m);
        }
        out.put("factors", fs);
        out.put("premium", r.premium);
        out.put("fees", r.fees);
        out.put("taxes", r.taxes);
        out.put("total", r.total);
        return out;
    }

    /** Calculate without saving (Calculate button on the quote screen). */
    public static Map<String, Object> rateQuote(Ctx c, Params p) throws Exception {
        c.require("POL_QUOTE");
        Map<String, Object> prop = Db.queryOne("SELECT * FROM property WHERE property_id = ?", p.lng("propertyId", "Property"));
        if (prop == null) {
            throw BizException.notFound("Property");
        }
        String type = policyType(p);
        int term = term(p);
        List<RatingEngine.Line> lines = linesFrom(p, Money.nz(prop.get("dwelling_value")));
        Map<String, Object> out = resultMap(rateWith(prop, type, p.intOpt("claimFreeYears", 0), term, lines));
        java.sql.Date eff = p.dateOpt("effDate") == null ? Dates.today() : p.dateOpt("effDate");
        out.put("referralReasons", uwReasons(prop, lines, eff));
        Map<String, Object> mor = activeMoratorium(prop, eff);
        out.put("moratorium", mor == null ? null : mor.get("name"));
        return out;
    }

    static String policyType(Params p) {
        String t = p.req("type", "Policy type", 6);
        if (!t.matches("HO3|HO5|HO6|DP3")) {
            throw BizException.invalid("Policy type must be HO3, HO5, HO6 or DP3");
        }
        return t;
    }

    static int term(Params p) {
        int t = p.intOpt("term", 12);
        if (t != 6 && t != 12) {
            throw BizException.invalid("Term must be 6 or 12 months");
        }
        return t;
    }

    /** Save quote; referral created automatically when underwriting rules trip. */
    public static Map<String, Object> saveQuote(final Ctx c, final Params p) throws Exception {
        c.require("POL_QUOTE");
        final long custId = p.lng("customerId", "Customer");
        final long propId = p.lng("propertyId", "Property");
        final String type = policyType(p);
        final int term = term(p);
        final java.sql.Date eff = p.date("effDate", "Effective date");
        if (eff.before(Dates.addDays(Dates.today(), -Cfg.getInt("policy.max_backdate_days", 30)))) {
            throw BizException.invalid("Effective date cannot be more than " + Cfg.getInt("policy.max_backdate_days", 30) + " days in the past");
        }
        if (eff.after(Dates.addDays(Dates.today(), 120))) {
            throw BizException.invalid("Effective date cannot be more than 120 days in the future");
        }
        final String plan = p.str("payPlan", "ANNUAL");
        if (!plan.matches("ANNUAL|SEMI|QUARTERLY|MONTHLY")) {
            throw BizException.invalid("Unknown payment plan");
        }
        final int cfy = p.intg("claimFreeYears", "Claim-free years", 0, 50);
        final Long agentId = p.lngOpt("agentId", "Agent");
        final String prior = p.opt("priorCarrier", "Prior carrier", 60);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> prop = Db.queryOne("SELECT * FROM property WHERE property_id = ? AND customer_id = ?", propId, custId);
                if (prop == null) {
                    throw BizException.invalid("Property does not belong to the selected customer");
                }
                if (!"ACTIVE".equals(Db.scalar("SELECT status FROM customer WHERE customer_id = ?", custId))) {
                    throw BizException.conflict("Customer is inactive");
                }
                Map<String, Object> mor = activeMoratorium(prop, eff);
                if (mor != null) {
                    throw BizException.conflict("Binding moratorium in effect: " + mor.get("name") + " until " + mor.get("end_date"));
                }
                if (agentId != null && Db.count("SELECT COUNT(*) FROM agent WHERE agent_id = ? AND status = 'ACTIVE'", agentId) == 0) {
                    throw BizException.invalid("Agent is not active");
                }
                List<RatingEngine.Line> lines = linesFrom(p, Money.nz(prop.get("dwelling_value")));
                RatingEngine.Result r = rateWith(prop, type, cfy, term, lines);
                List<String> reasons = uwReasons(prop, lines, eff);
                String no = "P" + Db.nextVal("seq_policy_no");
                String status = reasons.isEmpty() ? "QUOTE" : "REFERRED";
                long id = Db.insert("INSERT INTO policy(policy_no, customer_id, property_id, agent_id, policy_type, status, eff_date, exp_date, term_months, pay_plan, premium, fees, taxes, total_premium, prior_carrier, claim_free_years, created_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        no, custId, propId, agentId, type, status, eff, Dates.addMonths(eff, term), term, plan, r.premium, r.fees, r.taxes, r.total, prior, cfy, c.user);
                for (RatingEngine.Line l : r.lines) {
                    Db.update("INSERT INTO policy_coverage(policy_id, cov_code, limit_amt, deductible, premium) VALUES (?,?,?,?,?)", id, l.code, l.limit, l.deductible, l.premium);
                }
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        id, "QUOTE", eff, r.total, "Quote created", c.user);
                if (!reasons.isEmpty()) {
                    String why = join(reasons);
                    Db.update("INSERT INTO uw_referral(policy_id, reason, requested_by) VALUES (?,?,?)", id, cut(why, 200), c.user);
                    WorkflowSvc.notifyRole("UNDERWRITER", "Referral for quote " + no + ": " + cut(why, 200));
                }
                Audit.log(c.user, "POL_QUOTE", "POLICY", id, "OK", no + " " + status + " total=" + r.total);
                Map<String, Object> out = resultMap(r);
                out.put("policy_id", id);
                out.put("policy_no", no);
                out.put("status", status);
                out.put("referralReasons", reasons);
                return out;
            }
        });
    }

    static String join(List<String> xs) {
        StringBuilder sb = new StringBuilder();
        for (String x : xs) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(x);
        }
        return sb.toString();
    }

    static String cut(String s, int n) {
        return s.length() > n ? s.substring(0, n) : s;
    }

    /** Bind: QUOTE -> ACTIVE, generate invoices per pay plan, accrue commission. */
    public static Map<String, Object> bind(final Ctx c, final Params p) throws Exception {
        c.require("POL_BIND");
        final long id = p.lng("id", "Policy id");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = load(id);
                if ("REFERRED".equals(pol.get("status"))) {
                    throw BizException.conflict("Quote is referred to underwriting and cannot be bound until approved");
                }
                Map<String, Object> prop = Db.queryOne("SELECT * FROM property WHERE property_id = ?", pol.get("property_id"));
                Map<String, Object> mor = activeMoratorium(prop, (java.sql.Date) pol.get("eff_date"));
                if (mor != null) {
                    throw BizException.conflict("Binding moratorium in effect: " + mor.get("name"));
                }
                transition(id, (String) pol.get("status"), "ACTIVE");
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        id, "BIND", pol.get("eff_date"), pol.get("total_premium"), "Policy bound", c.user);
                int n = BillingSvc.generateInvoices(id, (String) pol.get("pay_plan"), Money.nz(pol.get("total_premium")), (java.sql.Date) pol.get("eff_date"));
                BillingSvc.accrueCommission(id, pol.get("agent_id"), Money.nz(pol.get("premium")), (java.sql.Date) pol.get("eff_date"));
                if (p.str("simulateFailure") != null && "after_invoices".equals(p.str("simulateFailure")) && c.has("ADMIN")) {
                    throw new IllegalStateException("Simulated failure after invoices (rollback test)");
                }
                Audit.log(c.user, "POL_BIND", "POLICY", id, "OK", pol.get("policy_no") + " invoices=" + n);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("policy_id", id);
                out.put("policy_no", pol.get("policy_no"));
                out.put("status", "ACTIVE");
                out.put("invoices", n);
                return out;
            }
        });
    }

    /** Mid-term endorsement: change a coverage limit; pro-rata premium difference billed or refunded. */
    public static Map<String, Object> endorse(final Ctx c, final Params p) throws Exception {
        c.require("POL_ENDORSE");
        final long id = p.lng("id", "Policy id");
        final String code = p.req("covCode", "Coverage", 20);
        final BigDecimal newLimit = p.nonNegMoney("newLimit", "New limit");
        final java.sql.Date eff = p.date("effDate", "Endorsement date");
        final String reason = p.req("reason", "Reason", 200);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = load(id);
                if (!"ACTIVE".equals(pol.get("status"))) {
                    throw BizException.conflict("Only ACTIVE policies can be endorsed");
                }
                java.sql.Date pe = (java.sql.Date) pol.get("eff_date");
                java.sql.Date px = (java.sql.Date) pol.get("exp_date");
                if (eff.before(pe) || !eff.before(px)) {
                    throw BizException.invalid("Endorsement date must fall within the policy term");
                }
                Map<String, Object> cov = Db.queryOne("SELECT * FROM policy_coverage WHERE policy_id = ? AND cov_code = ?", id, code);
                Map<String, Object> def = Db.queryOne("SELECT * FROM coverage_def WHERE cov_code = ?", code);
                if (def == null) {
                    throw BizException.notFound("Coverage " + code);
                }
                Map<String, Object> prop = Db.queryOne("SELECT * FROM property WHERE property_id = ?", pol.get("property_id"));
                BigDecimal ded = cov == null ? Money.nz(def.get("default_ded")) : Money.nz(cov.get("deductible"));
                List<RatingEngine.Line> one = new ArrayList<RatingEngine.Line>();
                one.add(new RatingEngine.Line(code, newLimit, ded, (BigDecimal) def.get("rate_per_1000")));
                RatingEngine.Result r = RatingEngine.rate(riskFrom(prop, (String) pol.get("policy_type"), ((Number) pol.get("claim_free_years")).intValue(),
                        ((Number) pol.get("term_months")).intValue()), one, DB_FACTORS, Money.ZERO, BigDecimal.ZERO, Money.ZERO);
                BigDecimal oldPrem = cov == null ? Money.ZERO : Money.nz(cov.get("premium"));
                BigDecimal newPrem = r.lines.get(0).premium;
                long termDays = (px.getTime() - pe.getTime()) / 86400000L;
                long elapsed = (eff.getTime() - pe.getTime()) / 86400000L;
                BigDecimal delta = RatingEngine.unearned(newPrem.subtract(oldPrem), elapsed, termDays);
                if (cov == null) {
                    Db.update("INSERT INTO policy_coverage(policy_id, cov_code, limit_amt, deductible, premium) VALUES (?,?,?,?,?)", id, code, newLimit, ded, newPrem);
                } else if (newLimit.signum() == 0) {
                    if (Boolean.TRUE.equals(def.get("required"))) {
                        throw BizException.invalid(code + " is a required coverage and cannot be removed");
                    }
                    Db.update("DELETE FROM policy_coverage WHERE pc_id = ?", cov.get("pc_id"));
                } else {
                    Db.update("UPDATE policy_coverage SET limit_amt = ?, premium = ? WHERE pc_id = ?", newLimit, newPrem, cov.get("pc_id"));
                }
                Db.update("UPDATE policy SET premium = premium + ?, total_premium = total_premium + ? WHERE policy_id = ?", delta, delta, id);
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        id, "ENDORSE", eff, delta, cut(code + " limit -> " + newLimit.toPlainString() + ": " + reason, 200), c.user);
                if (delta.signum() > 0) {
                    BillingSvc.createInvoice(id, delta, Dates.addDays(Dates.today(), 30));
                } else if (delta.signum() < 0) {
                    BillingSvc.requestRefundInternal(c, id, delta.negate(), "Endorsement return premium");
                }
                Audit.log(c.user, "POL_ENDORSE", "POLICY", id, "OK", code + " delta=" + delta);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("premiumChange", delta);
                out.put("newCoveragePremium", newPrem);
                return out;
            }
        });
    }

    /** Cancellation: pro-rata unearned premium refunded only on money actually received. */
    public static Map<String, Object> cancel(final Ctx c, final Params p) throws Exception {
        c.require("POL_CANCEL");
        final long id = p.lng("id", "Policy id");
        final java.sql.Date cd = p.date("cancelDate", "Cancellation date");
        final String reason = p.req("reason", "Reason", 80);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = load(id);
                java.sql.Date pe = (java.sql.Date) pol.get("eff_date");
                java.sql.Date px = (java.sql.Date) pol.get("exp_date");
                if (cd.before(pe) || cd.after(px)) {
                    throw BizException.invalid("Cancellation date must be within the policy term");
                }
                if (Db.count("SELECT COUNT(*) FROM claim WHERE policy_id = ? AND status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED')", id) > 0
                        && !c.has("POL_CANCEL_OVERRIDE")) {
                    throw BizException.conflict("Policy has open claims; supervisor override required");
                }
                transition(id, (String) pol.get("status"), "CANCELLED");
                long termDays = (px.getTime() - pe.getTime()) / 86400000L;
                long elapsed = (cd.getTime() - pe.getTime()) / 86400000L;
                BigDecimal unearned = RatingEngine.unearned(Money.nz(pol.get("premium")), elapsed, termDays);
                BigDecimal paid = Db.money("SELECT COALESCE(SUM(amount),0) FROM payment WHERE policy_id = ? AND status = 'POSTED'", id);
                BigDecimal earned = Money.nz(pol.get("total_premium")).subtract(unearned);
                BigDecimal refund = paid.subtract(earned);
                Db.update("UPDATE policy SET cancel_date = ?, cancel_reason = ? WHERE policy_id = ?", cd, reason, id);
                Db.update("UPDATE invoice SET status = 'VOID' WHERE policy_id = ? AND status IN ('OPEN','OVERDUE') AND due_date > ?", id, cd);
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        id, "CANCEL", cd, unearned.negate(), cut("Cancelled: " + reason, 200), c.user);
                Long refundId = null;
                if (refund.signum() > 0) {
                    refundId = BillingSvc.requestRefundInternal(c, id, refund, "Cancellation return premium");
                }
                Audit.log(c.user, "POL_CANCEL", "POLICY", id, "OK", reason + " unearned=" + unearned + " refund=" + refund.max(Money.ZERO));
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("unearned", unearned);
                out.put("refund", refund.max(Money.ZERO));
                out.put("refund_id", refundId);
                return out;
            }
        });
    }

    public static Map<String, Object> reinstate(final Ctx c, final Params p) throws Exception {
        c.require("POL_CANCEL");
        final long id = p.lng("id", "Policy id");
        final String reason = p.req("reason", "Reason", 80);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = load(id);
                if (!"CANCELLED".equals(pol.get("status"))) {
                    throw BizException.conflict("Only cancelled policies can be reinstated");
                }
                java.sql.Date cd = (java.sql.Date) pol.get("cancel_date");
                int window = Cfg.getInt("policy.reinstate_days", 30);
                if (cd != null && Dates.today().after(Dates.addDays(cd, window))) {
                    throw BizException.conflict("Reinstatement window of " + window + " days has passed");
                }
                if (!((java.sql.Date) pol.get("exp_date")).after(Dates.today())) {
                    throw BizException.conflict("Policy term has ended; issue a new quote");
                }
                if (Db.count("SELECT COUNT(*) FROM refund WHERE policy_id = ? AND status = 'ISSUED' AND reason LIKE 'Cancellation%'", id) > 0) {
                    throw BizException.conflict("Cancellation refund already issued; reinstatement requires new business");
                }
                Db.update("UPDATE refund SET status = 'REJECTED' WHERE policy_id = ? AND status IN ('REQUESTED','APPROVED') AND reason LIKE 'Cancellation%'", id);
                Db.update("UPDATE invoice SET status = 'OPEN' WHERE policy_id = ? AND status = 'VOID' AND paid_amount = 0", id);
                transition(id, "CANCELLED", "ACTIVE");
                Db.update("UPDATE policy SET cancel_date = NULL, cancel_reason = NULL WHERE policy_id = ?", id);
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        id, "REINSTATE", Dates.today(), Money.ZERO, cut("Reinstated: " + reason, 200), c.user);
                Audit.log(c.user, "POL_REINSTATE", "POLICY", id, "OK", reason);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", "ACTIVE");
                return out;
            }
        });
    }

    /** Renewal: re-rate at current factors, create a new QUOTE (or bind directly when autoBind). */
    public static Map<String, Object> renew(final Ctx c, final long id, final boolean autoBind) throws Exception {
        c.require("POL_RENEW");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = load(id);
                if (!"ACTIVE".equals(pol.get("status"))) {
                    throw BizException.conflict("Only ACTIVE policies can be renewed");
                }
                if (Db.count("SELECT COUNT(*) FROM policy WHERE renewal_of = ? AND status NOT IN ('DECLINED')", id) > 0) {
                    throw BizException.conflict("A renewal already exists for this policy");
                }
                Map<String, Object> prop = Db.queryOne("SELECT * FROM property WHERE property_id = ?", pol.get("property_id"));
                List<RatingEngine.Line> lines = new ArrayList<RatingEngine.Line>();
                for (Map<String, Object> cv : Db.query("SELECT pc.*, d.rate_per_1000 FROM policy_coverage pc JOIN coverage_def d ON d.cov_code = pc.cov_code WHERE pc.policy_id = ? ORDER BY pc.pc_id", id)) {
                    lines.add(new RatingEngine.Line((String) cv.get("cov_code"), Money.nz(cv.get("limit_amt")), Money.nz(cv.get("deductible")), (BigDecimal) cv.get("rate_per_1000")));
                }
                int term = ((Number) pol.get("term_months")).intValue();
                long claims = Db.count("SELECT COUNT(*) FROM claim WHERE policy_id = ? AND total_paid > 0", id);
                int cfy = claims > 0 ? 0 : ((Number) pol.get("claim_free_years")).intValue() + 1;
                RatingEngine.Result r = rateWith(prop, (String) pol.get("policy_type"), cfy, term, lines);
                java.sql.Date eff = (java.sql.Date) pol.get("exp_date");
                String no = "P" + Db.nextVal("seq_policy_no");
                long nid = Db.insert("INSERT INTO policy(policy_no, customer_id, property_id, agent_id, policy_type, status, eff_date, exp_date, term_months, pay_plan, premium, fees, taxes, total_premium, prior_carrier, claim_free_years, renewal_of, created_by) VALUES (?,?,?,?,?,'QUOTE',?,?,?,?,?,?,?,?,?,?,?,?)",
                        no, pol.get("customer_id"), pol.get("property_id"), pol.get("agent_id"), pol.get("policy_type"), eff, Dates.addMonths(eff, term), term,
                        pol.get("pay_plan"), r.premium, r.fees, r.taxes, r.total, pol.get("prior_carrier"), cfy, id, c.user);
                for (RatingEngine.Line l : r.lines) {
                    Db.update("INSERT INTO policy_coverage(policy_id, cov_code, limit_amt, deductible, premium) VALUES (?,?,?,?,?)", nid, l.code, l.limit, l.deductible, l.premium);
                }
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        nid, "RENEWAL", eff, r.total, "Renewal of " + pol.get("policy_no"), c.user);
                Db.update("INSERT INTO policy_txn(policy_id, txn_type, eff_date, premium_change, description, created_by) VALUES (?,?,?,?,?,?)",
                        id, "RENEW_OFFER", eff, Money.ZERO, "Renewal offered as " + no, c.user);
                Audit.log(c.user, "POL_RENEW", "POLICY", nid, "OK", "renewal of " + pol.get("policy_no") + " total=" + r.total);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("policy_id", nid);
                out.put("policy_no", no);
                out.put("total", r.total);
                if (autoBind) {
                    transition(id, "ACTIVE", "RENEWED");
                    out.putAll(bind(c, Params.of("id", String.valueOf(nid))));
                }
                return out;
            }
        });
    }

    public static Map<String, Object> renewManual(Ctx c, Params p) throws Exception {
        return renew(c, p.lng("id", "Policy id"), p.bool("bind"));
    }

    /** Monetary utility used by reports: premium per 1000 of dwelling. */
    public static BigDecimal ratePer1000(BigDecimal premium, BigDecimal dwelling) {
        if (dwelling.signum() == 0) {
            return Money.ZERO;
        }
        return premium.multiply(new BigDecimal("1000")).divide(dwelling, 2, RoundingMode.HALF_UP);
    }
}
