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
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Claims: FNOL, assignment, reserves, payments, status flow, fraud review and subrogation. */
public final class ClaimSvc {
    private ClaimSvc() {
    }

    public static boolean canTransition(String from, String to) {
        if ("OPEN".equals(from)) {
            return "INVESTIGATING".equals(to) || "DENIED".equals(to) || "APPROVED".equals(to);
        }
        if ("INVESTIGATING".equals(from)) {
            return "APPROVED".equals(to) || "DENIED".equals(to);
        }
        if ("APPROVED".equals(from)) {
            return "SETTLED".equals(to) || "INVESTIGATING".equals(to);
        }
        if ("SETTLED".equals(from) || "DENIED".equals(from)) {
            return "CLOSED".equals(to) || "REOPENED".equals(to);
        }
        if ("CLOSED".equals(from)) {
            return "REOPENED".equals(to);
        }
        if ("REOPENED".equals(from)) {
            return "INVESTIGATING".equals(to) || "APPROVED".equals(to) || "DENIED".equals(to);
        }
        return false;
    }

    static Map<String, Object> load(long id) throws SQLException {
        Map<String, Object> cl = Db.queryOne("SELECT * FROM claim WHERE claim_id = ?", id);
        if (cl == null) {
            throw BizException.notFound("Claim");
        }
        return cl;
    }

    static void activity(String user, long claimId, String type, String note) throws SQLException {
        Db.update("INSERT INTO claim_activity(claim_id, act_type, note, username) VALUES (?,?,?,?)", claimId, type, PolicySvc.cut(note, 400), user);
    }

    public static List<Map<String, Object>> search(Ctx c, Params p) throws Exception {
        c.require("CLAIM_READ");
        StringBuilder sql = new StringBuilder("SELECT cl.claim_id, cl.claim_no, cl.loss_date, cl.loss_type, cl.status, cl.adjuster, cl.total_reserve, cl.total_paid, cl.fraud_score, cl.siu_status, p.policy_no, cu.last_name || ', ' || cu.first_name AS insured FROM claim cl JOIN policy p ON p.policy_id = cl.policy_id JOIN customer cu ON cu.customer_id = p.customer_id WHERE 1=1");
        List<Object> a = new ArrayList<Object>();
        if (p.str("claimNo") != null) {
            sql.append(" AND cl.claim_no LIKE ?");
            a.add(p.str("claimNo").toUpperCase() + "%");
        }
        if (p.str("policyNo") != null) {
            sql.append(" AND p.policy_no = ?");
            a.add(p.str("policyNo").toUpperCase());
        }
        if (p.str("status") != null) {
            sql.append(" AND cl.status = ?");
            a.add(p.str("status"));
        }
        if (p.str("adjuster") != null) {
            sql.append(" AND cl.adjuster = ?");
            a.add(p.str("adjuster"));
        }
        if (p.str("lastName") != null) {
            sql.append(" AND UPPER(cu.last_name) LIKE ?");
            a.add(CustomerSvc.like(p.str("lastName")));
        }
        if (p.bool("flagged")) {
            sql.append(" AND cl.siu_status = 'FLAGGED'");
        }
        sql.append(" ORDER BY cl.claim_id DESC LIMIT ").append(p.limit(Cfg.getInt("search.max_rows", 200)));
        return Db.query(sql.toString(), a.toArray());
    }

    public static Map<String, Object> get(Ctx c, Params p) throws Exception {
        c.require("CLAIM_READ");
        long id = p.lng("id", "Claim id");
        Map<String, Object> out = new LinkedHashMap<String, Object>(load(id));
        out.put("policy", Db.queryOne("SELECT p.policy_id, p.policy_no, p.status, p.eff_date, p.exp_date, cu.first_name || ' ' || cu.last_name AS insured FROM policy p JOIN customer cu ON cu.customer_id = p.customer_id WHERE p.policy_id = ?", out.get("policy_id")));
        out.put("coverages", Db.query("SELECT cov_code, limit_amt, deductible FROM policy_coverage WHERE policy_id = ?", out.get("policy_id")));
        out.put("reserves", Db.query("SELECT prev_amount, new_amount, reason, username, ts FROM claim_reserve WHERE claim_id = ? ORDER BY res_id", id));
        out.put("payments", Db.query("SELECT pay_id, payee, pay_type, amount, status, check_no, requested_by, approved_by, ts FROM claim_payment WHERE claim_id = ? ORDER BY pay_id", id));
        out.put("activity", Db.query("SELECT act_type, note, username, ts FROM claim_activity WHERE claim_id = ? ORDER BY act_id DESC", id));
        out.put("fraudHits", Db.query("SELECT f.ind_code, f.description, f.weight FROM claim_fraud_hit h JOIN fraud_indicator f ON f.ind_code = h.ind_code WHERE h.claim_id = ?", id));
        out.put("subrogation", Db.query("SELECT * FROM subrogation WHERE claim_id = ?", id));
        out.put("documents", Db.query("SELECT doc_id, file_name, mime, size_bytes, description, ts FROM document WHERE entity_type = 'CLAIM' AND entity_id = ?", id));
        return out;
    }

    /** First notice of loss: policy must be in force on the loss date. */
    public static Map<String, Object> fnol(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_WRITE");
        final long pid = p.lng("policyId", "Policy");
        final java.sql.Date loss = p.date("lossDate", "Loss date");
        final String type = p.req("lossType", "Loss type", 20);
        final String desc = p.req("description", "Description", 400);
        if (loss.after(Dates.today())) {
            throw BizException.invalid("Loss date cannot be in the future");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = PolicySvc.load(pid);
                java.sql.Date eff = (java.sql.Date) pol.get("eff_date");
                java.sql.Date exp = (java.sql.Date) pol.get("exp_date");
                String st = (String) pol.get("status");
                if (!"ACTIVE".equals(st) && !"CANCELLED".equals(st) && !"EXPIRED".equals(st) && !"RENEWED".equals(st)) {
                    throw BizException.conflict("Policy " + pol.get("policy_no") + " was never in force (status " + st + ")");
                }
                if (loss.before(eff) || loss.after(exp)) {
                    throw BizException.conflict("Loss date is outside the policy period " + eff + " to " + exp);
                }
                java.sql.Date cd = (java.sql.Date) pol.get("cancel_date");
                if ("CANCELLED".equals(st) && cd != null && loss.after(cd)) {
                    throw BizException.conflict("Policy was cancelled before the loss date");
                }
                if (Db.count("SELECT COUNT(*) FROM claim WHERE policy_id = ? AND loss_date = ? AND loss_type = ?", pid, loss, type) > 0) {
                    throw BizException.conflict("A claim for the same loss date and type already exists on this policy");
                }
                String no = "CL" + Db.nextVal("seq_claim_no");
                long id = Db.insert("INSERT INTO claim(claim_no, policy_id, loss_date, report_date, loss_type, description, status, cat_code, created_by) VALUES (?,?,?,?,?,?,'OPEN',?,?)",
                        no, pid, loss, Dates.today(), type, desc, p.opt("catCode", "CAT code", 20), c.user);
                activity(c.user, id, "FNOL", "Claim reported: " + type);
                int score = FraudSvc.score(id);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("claim_id", id);
                out.put("claim_no", no);
                out.put("fraud_score", score);
                String adj = autoAssignee();
                if (adj != null) {
                    Db.update("UPDATE claim SET adjuster = ? WHERE claim_id = ?", adj, id);
                    activity("system", id, "ASSIGN", "Auto-assigned to " + adj);
                    WorkflowSvc.createTaskInternal("Inspect claim " + no, "Initial contact and inspection", adj, Dates.addDays(Dates.today(), 3), "HIGH", "CLAIM", id, "system");
                    out.put("adjuster", adj);
                }
                Audit.log(c.user, "CLAIM_FNOL", "CLAIM", id, "OK", no + " " + type);
                return out;
            }
        });
    }

    /** Least-loaded active adjuster. */
    static String autoAssignee() throws SQLException {
        Map<String, Object> r = Db.queryOne("SELECT u.username, (SELECT COUNT(*) FROM claim cl WHERE cl.adjuster = u.username AND cl.status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED')) AS load_n FROM app_user u WHERE u.role_code = 'ADJUSTER' AND u.status = 'ACTIVE' ORDER BY load_n, u.username LIMIT 1");
        return r == null ? null : (String) r.get("username");
    }

    public static Map<String, Object> assign(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_ASSIGN");
        final long id = p.lng("id", "Claim id");
        final String adj = p.req("adjuster", "Adjuster", 30);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> cl = load(id);
                if ("CLOSED".equals(cl.get("status"))) {
                    throw BizException.conflict("Closed claims cannot be reassigned");
                }
                if (Db.count("SELECT COUNT(*) FROM app_user WHERE username = ? AND role_code IN ('ADJUSTER','CLAIMS_MGR') AND status = 'ACTIVE'", adj) == 0) {
                    throw BizException.invalid(adj + " is not an active adjuster");
                }
                Db.update("UPDATE claim SET adjuster = ? WHERE claim_id = ?", adj, id);
                activity(c.user, id, "ASSIGN", "Assigned to " + adj + " (was " + cl.get("adjuster") + ")");
                WorkflowSvc.notifyUser(adj, "Claim " + cl.get("claim_no") + " assigned to you");
                Audit.log(c.user, "CLAIM_ASSIGN", "CLAIM", id, "OK", adj);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("adjuster", adj);
                return out;
            }
        });
    }

    public static Map<String, Object> addNote(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_WRITE");
        final long id = p.lng("id", "Claim id");
        final String note = p.req("note", "Note", 400);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                load(id);
                activity(c.user, id, "NOTE", note);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    /** Sets the reserve; large changes need CLAIM_RESERVE_HI. Reserve history is kept. */
    public static Map<String, Object> setReserve(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_RESERVE");
        final long id = p.lng("id", "Claim id");
        final BigDecimal amount = p.nonNegMoney("amount", "Reserve");
        final String reason = p.req("reason", "Reason", 200);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> cl = load(id);
                if ("CLOSED".equals(cl.get("status")) || "DENIED".equals(cl.get("status"))) {
                    throw BizException.conflict("Reserves cannot change on a " + cl.get("status") + " claim");
                }
                BigDecimal prev = Money.nz(cl.get("total_reserve"));
                BigDecimal paid = Money.nz(cl.get("total_paid"));
                if (amount.compareTo(paid) < 0) {
                    throw BizException.invalid("Reserve cannot be lower than the amount already paid (" + paid.toPlainString() + ")");
                }
                BigDecimal limit = Cfg.getMoney("approval.reserve_limit", "50000.00");
                if (amount.compareTo(limit) > 0 && !c.has("CLAIM_RESERVE_HI")) {
                    throw BizException.forbidden("Reserves above " + limit.toPlainString() + " need claims manager approval");
                }
                BigDecimal tower = Db.money("SELECT COALESCE(SUM(limit_amt),0) FROM policy_coverage WHERE policy_id = ? AND cov_code IN ('DWELLING','OTHER_STRUCT','PERSONAL_PROP','LOSS_OF_USE')", cl.get("policy_id"));
                if (amount.compareTo(tower) > 0) {
                    throw BizException.invalid("Reserve exceeds total property coverage limits (" + tower.toPlainString() + ")");
                }
                Db.update("UPDATE claim SET total_reserve = ? WHERE claim_id = ?", amount, id);
                Db.update("INSERT INTO claim_reserve(claim_id, prev_amount, new_amount, reason, username) VALUES (?,?,?,?,?)", id, prev, amount, reason, c.user);
                activity(c.user, id, "RESERVE", prev.toPlainString() + " -> " + amount.toPlainString() + ": " + reason);
                Audit.log(c.user, "CLAIM_RESERVE", "CLAIM", id, "OK", prev + "->" + amount);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("total_reserve", amount);
                return out;
            }
        });
    }

    /** Payment request. Needs an approved-status claim, enough remaining reserve; auto-approved under the limit. */
    public static Map<String, Object> requestPayment(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_PAY");
        final long id = p.lng("id", "Claim id");
        final BigDecimal amount = p.positiveMoney("amount", "Payment amount");
        final String payee = p.req("payee", "Payee", 80);
        final String type = p.req("payType", "Payment type", 12);
        if (!type.matches("INDEMNITY|EXPENSE|MEDICAL")) {
            throw BizException.invalid("Payment type must be INDEMNITY, EXPENSE or MEDICAL");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> cl = load(id);
                String st = (String) cl.get("status");
                if (!"APPROVED".equals(st) && !"SETTLED".equals(st) && !"INVESTIGATING".equals(st)) {
                    throw BizException.conflict("Payments are not allowed while the claim is " + st);
                }
                if ("INVESTIGATING".equals(st) && !"EXPENSE".equals(type)) {
                    throw BizException.conflict("Only expense payments are allowed while the claim is under investigation");
                }
                if ("FLAGGED".equals(cl.get("siu_status")) || "CONFIRMED".equals(cl.get("siu_status"))) {
                    throw BizException.conflict("Claim has an open SIU fraud review; payments are blocked");
                }
                BigDecimal remaining = Money.nz(cl.get("total_reserve")).subtract(Money.nz(cl.get("total_paid")))
                        .subtract(Db.money("SELECT COALESCE(SUM(amount),0) FROM claim_payment WHERE claim_id = ? AND status IN ('PENDING','APPROVED')", id));
                if (amount.compareTo(remaining) > 0) {
                    throw BizException.conflict("Payment exceeds remaining reserve of " + remaining.max(Money.ZERO).toPlainString() + "; raise the reserve first");
                }
                BigDecimal auto = Cfg.getMoney("approval.payment_auto", "5000.00");
                boolean needApproval = amount.compareTo(auto) > 0;
                long payId = Db.insert("INSERT INTO claim_payment(claim_id, payee, pay_type, amount, status, requested_by) VALUES (?,?,?,?,?,?)",
                        id, payee, type, amount, needApproval ? "PENDING" : "APPROVED", c.user);
                activity(c.user, id, "PAYMENT_REQ", type + " " + amount.toPlainString() + " to " + payee);
                Audit.log(c.user, "CLAIM_PAY_REQ", "CLAIM", id, "OK", amount + " " + (needApproval ? "pending" : "auto-approved"));
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("pay_id", payId);
                out.put("status", needApproval ? "PENDING" : "APPROVED");
                return out;
            }
        });
    }

    public static Map<String, Object> approvePayment(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_PAY_APPROVE");
        final long payId = p.lng("payId", "Payment id");
        final boolean approve = !"reject".equals(p.str("decision"));
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pay = Db.queryOne("SELECT * FROM claim_payment WHERE pay_id = ?", payId);
                if (pay == null) {
                    throw BizException.notFound("Payment");
                }
                if (!"PENDING".equals(pay.get("status"))) {
                    throw BizException.conflict("Payment is " + pay.get("status"));
                }
                if (c.user.equals(pay.get("requested_by"))) {
                    throw BizException.forbidden("You cannot approve a payment you requested");
                }
                Db.update("UPDATE claim_payment SET status = ?, approved_by = ? WHERE pay_id = ? AND status = 'PENDING'", approve ? "APPROVED" : "VOID", c.user, payId);
                activity(c.user, ((Number) pay.get("claim_id")).longValue(), "PAYMENT_" + (approve ? "APPR" : "REJ"), "Payment " + payId + " " + pay.get("amount"));
                Audit.log(c.user, approve ? "CLAIM_PAY_APPROVE" : "CLAIM_PAY_REJECT", "CLAIM", pay.get("claim_id"), "OK", String.valueOf(pay.get("amount")));
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", approve ? "APPROVED" : "VOID");
                return out;
            }
        });
    }

    /** Issues an approved payment: ledger (total_paid) and activity updated atomically. */
    public static Map<String, Object> issuePayment(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_PAY");
        final long payId = p.lng("payId", "Payment id");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pay = Db.queryOne("SELECT * FROM claim_payment WHERE pay_id = ?", payId);
                if (pay == null) {
                    throw BizException.notFound("Payment");
                }
                if (!"APPROVED".equals(pay.get("status"))) {
                    throw BizException.conflict("Only approved payments can be issued (status " + pay.get("status") + ")");
                }
                long claimId = ((Number) pay.get("claim_id")).longValue();
                Map<String, Object> cl = load(claimId);
                BigDecimal amt = Money.nz(pay.get("amount"));
                BigDecimal newPaid = Money.nz(cl.get("total_paid")).add(amt);
                if (newPaid.compareTo(Money.nz(cl.get("total_reserve"))) > 0) {
                    throw BizException.conflict("Issuing would exceed the reserve");
                }
                String check = "K" + (200000 + payId);
                int n = Db.update("UPDATE claim_payment SET status = 'ISSUED', check_no = ? WHERE pay_id = ? AND status = 'APPROVED'", check, payId);
                if (n != 1) {
                    throw BizException.conflict("Payment was already issued");
                }
                Db.update("UPDATE claim SET total_paid = ? WHERE claim_id = ?", newPaid, claimId);
                activity(c.user, claimId, "PAYMENT", "Issued " + amt.toPlainString() + " check " + check + " to " + pay.get("payee"));
                if (p.str("simulateFailure") != null && c.has("ADMIN")) {
                    throw new IllegalStateException("Simulated failure after ledger update (rollback test)");
                }
                Audit.log(c.user, "CLAIM_PAY_ISSUE", "CLAIM", claimId, "OK", check + " " + amt);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("check_no", check);
                out.put("total_paid", newPaid);
                return out;
            }
        });
    }

    public static Map<String, Object> changeStatus(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_STATUS");
        final long id = p.lng("id", "Claim id");
        final String to = p.req("status", "Status", 12);
        final String reason = p.req("reason", "Reason", 200);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> cl = load(id);
                String from = (String) cl.get("status");
                if (!canTransition(from, to)) {
                    throw BizException.conflict("Claim cannot move from " + from + " to " + to);
                }
                if ("CLOSED".equals(to)) {
                    BigDecimal pend = Db.money("SELECT COALESCE(SUM(amount),0) FROM claim_payment WHERE claim_id = ? AND status IN ('PENDING','APPROVED')", id);
                    if (pend.signum() > 0) {
                        throw BizException.conflict("Close is blocked: " + pend.toPlainString() + " of payments are still pending or unissued");
                    }
                    if (!"NONE".equals(cl.get("siu_status")) && !"CLEARED".equals(cl.get("siu_status"))) {
                        throw BizException.conflict("Close is blocked by an open SIU review");
                    }
                    Db.update("UPDATE claim SET total_reserve = total_paid WHERE claim_id = ?", id);
                    Db.update("INSERT INTO claim_reserve(claim_id, prev_amount, new_amount, reason, username) VALUES (?,?,?,?,?)",
                            id, cl.get("total_reserve"), cl.get("total_paid"), "Reserve released on closure", c.user);
                }
                if ("DENIED".equals(to)) {
                    if (Money.nz(cl.get("total_paid")).signum() > 0) {
                        throw BizException.conflict("Claims with payments cannot be denied");
                    }
                    Db.update("UPDATE claim_payment SET status = 'VOID' WHERE claim_id = ? AND status IN ('PENDING','APPROVED')", id);
                    Db.update("UPDATE claim SET total_reserve = 0 WHERE claim_id = ?", id);
                }
                if ("APPROVED".equals(to) && Money.nz(cl.get("total_reserve")).signum() == 0) {
                    throw BizException.conflict("Set a reserve before approving coverage");
                }
                int n = Db.update("UPDATE claim SET status = ? WHERE claim_id = ? AND status = ?", to, id, from);
                if (n != 1) {
                    throw BizException.conflict("Claim was changed by another user");
                }
                activity(c.user, id, "STATUS", from + " -> " + to + ": " + reason);
                Audit.log(c.user, "CLAIM_STATUS", "CLAIM", id, "OK", from + "->" + to);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", to);
                return out;
            }
        });
    }

    public static Map<String, Object> fraudDecision(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_FRAUD");
        final long id = p.lng("id", "Claim id");
        final String d = p.req("decision", "Decision", 12);
        if (!d.matches("CLEARED|CONFIRMED|FLAGGED")) {
            throw BizException.invalid("Decision must be FLAGGED, CLEARED or CONFIRMED");
        }
        final String note = p.req("note", "Note", 300);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                load(id);
                Db.update("UPDATE claim SET siu_status = ? WHERE claim_id = ?", d, id);
                activity(c.user, id, "SIU", d + ": " + note);
                Audit.log(c.user, "CLAIM_FRAUD", "CLAIM", id, "OK", d);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("siu_status", d);
                return out;
            }
        });
    }

    public static Map<String, Object> addSubrogation(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_RECOVERY");
        final long id = p.lng("id", "Claim id");
        final String party = p.req("party", "Responsible party", 80);
        final BigDecimal sought = p.positiveMoney("amount", "Amount sought");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> cl = load(id);
                if (Money.nz(cl.get("total_paid")).signum() == 0) {
                    throw BizException.conflict("Nothing paid yet; subrogation needs a paid loss");
                }
                if (sought.compareTo(Money.nz(cl.get("total_paid"))) > 0) {
                    throw BizException.invalid("Amount sought exceeds amount paid on the claim");
                }
                long sid = Db.insert("INSERT INTO subrogation(claim_id, target_party, amount_sought, note) VALUES (?,?,?,?)", id, party, sought, p.opt("note", "Note", 200));
                activity(c.user, id, "SUBROGATION", "Opened against " + party + " for " + sought.toPlainString());
                Audit.log(c.user, "SUBRO_OPEN", "CLAIM", id, "OK", party);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("sub_id", sid);
                return out;
            }
        });
    }

    public static Map<String, Object> recordRecovery(final Ctx c, final Params p) throws Exception {
        c.require("CLAIM_RECOVERY");
        final long sid = p.lng("subId", "Subrogation id");
        final BigDecimal amt = p.positiveMoney("amount", "Recovery amount");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> s = Db.queryOne("SELECT * FROM subrogation WHERE sub_id = ?", sid);
                if (s == null) {
                    throw BizException.notFound("Subrogation case");
                }
                BigDecimal rec = Money.nz(s.get("amount_recovered")).add(amt);
                if (rec.compareTo(Money.nz(s.get("amount_sought"))) > 0) {
                    throw BizException.invalid("Total recovery would exceed the amount sought");
                }
                String st = rec.compareTo(Money.nz(s.get("amount_sought"))) == 0 ? "RECOVERED" : "OPEN";
                Db.update("UPDATE subrogation SET amount_recovered = ?, status = ? WHERE sub_id = ?", rec, st, sid);
                activity(c.user, ((Number) s.get("claim_id")).longValue(), "RECOVERY", "Recovered " + amt.toPlainString() + " from " + s.get("target_party"));
                Audit.log(c.user, "SUBRO_RECOVER", "CLAIM", s.get("claim_id"), "OK", String.valueOf(amt));
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("amount_recovered", rec);
                out.put("status", st);
                return out;
            }
        });
    }

    public static List<Map<String, Object>> adjusters(Ctx c) throws Exception {
        c.require("CLAIM_READ");
        return Db.query("SELECT u.username, u.full_name, (SELECT COUNT(*) FROM claim cl WHERE cl.adjuster = u.username AND cl.status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED')) AS open_claims FROM app_user u WHERE u.role_code IN ('ADJUSTER','CLAIMS_MGR') AND u.status = 'ACTIVE' ORDER BY u.username");
    }

    public static List<Map<String, Object>> pendingPayments(Ctx c) throws Exception {
        c.require("CLAIM_READ");
        return Db.query("SELECT pay.pay_id, cl.claim_no, pay.payee, pay.pay_type, pay.amount, pay.status, pay.requested_by FROM claim_payment pay JOIN claim cl ON cl.claim_id = pay.claim_id WHERE pay.status IN ('PENDING','APPROVED') ORDER BY pay.pay_id");
    }
}
