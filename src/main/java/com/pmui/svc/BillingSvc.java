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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Invoices, premium payments, refunds, payment plans and agent commissions. */
public final class BillingSvc {
    private BillingSvc() {
    }

    public static int installments(String plan) {
        if ("SEMI".equals(plan)) {
            return 2;
        }
        if ("QUARTERLY".equals(plan)) {
            return 4;
        }
        if ("MONTHLY".equals(plan)) {
            return 12;
        }
        return 1;
    }

    /** Splits total into n installments; the last absorbs the rounding remainder so the sum is exact. */
    public static List<BigDecimal> split(BigDecimal total, int n) {
        List<BigDecimal> out = new ArrayList<BigDecimal>();
        BigDecimal each = total.divide(new BigDecimal(n), 2, RoundingMode.DOWN);
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < n - 1; i++) {
            out.add(each);
            sum = sum.add(each);
        }
        out.add(Money.round(total.subtract(sum)));
        return out;
    }

    static int generateInvoices(long policyId, String plan, BigDecimal total, java.sql.Date eff) throws SQLException {
        int n = installments(plan);
        int step = 12 / n;
        List<BigDecimal> parts = split(total, n);
        for (int i = 0; i < n; i++) {
            createInvoice(policyId, parts.get(i), Dates.addMonths(eff, i * step));
        }
        Db.update("INSERT INTO payment_plan(policy_id, plan_type, installments, down_payment, created_by) VALUES (?,?,?,?,?)",
                policyId, plan, n, parts.get(0), "system");
        return n;
    }

    static long createInvoice(long policyId, BigDecimal amount, java.sql.Date due) throws SQLException {
        String no = "I" + Db.nextVal("seq_inv_no");
        return Db.insert("INSERT INTO invoice(inv_no, policy_id, due_date, amount, status) VALUES (?,?,?,?, 'OPEN')", no, policyId, due, amount);
    }

    static void accrueCommission(long policyId, Object agentId, BigDecimal premium, java.sql.Date eff) throws SQLException {
        if (agentId == null) {
            return;
        }
        BigDecimal rate = (BigDecimal) Db.scalar("SELECT commission_rate FROM agent WHERE agent_id = ?", agentId);
        if (rate == null) {
            return;
        }
        Db.update("INSERT INTO commission(policy_id, agent_id, amount, status, period) VALUES (?,?,?,'ACCRUED',?)",
                policyId, agentId, Money.round(premium.multiply(rate)), Dates.period(eff));
    }

    /** Outstanding = invoiced (non-void) + late fees - payments - issued refunds offset. */
    public static Map<String, Object> balance(long policyId) throws SQLException {
        BigDecimal billed = Db.money("SELECT COALESCE(SUM(amount + late_fee),0) FROM invoice WHERE policy_id = ? AND status <> 'VOID'", policyId);
        BigDecimal applied = Db.money("SELECT COALESCE(SUM(paid_amount),0) FROM invoice WHERE policy_id = ? AND status <> 'VOID'", policyId);
        BigDecimal received = Db.money("SELECT COALESCE(SUM(amount),0) FROM payment WHERE policy_id = ? AND status = 'POSTED'", policyId);
        BigDecimal refunded = Db.money("SELECT COALESCE(SUM(amount),0) FROM refund WHERE policy_id = ? AND status = 'ISSUED'", policyId);
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("billed", billed);
        m.put("received", received);
        m.put("refunded", refunded);
        m.put("outstanding", Money.round(billed.subtract(applied)));
        m.put("credit", Money.round(received.subtract(applied).subtract(refunded)).max(Money.ZERO));
        return m;
    }

    public static Map<String, Object> inquiry(Ctx c, Params p) throws Exception {
        c.require("BILL_READ");
        Long pid = p.lngOpt("policyId", "Policy");
        if (pid == null && p.str("policyNo") != null) {
            Object o = Db.scalar("SELECT policy_id FROM policy WHERE policy_no = ?", p.str("policyNo").toUpperCase());
            if (o == null) {
                throw BizException.notFound("Policy " + p.str("policyNo"));
            }
            pid = ((Number) o).longValue();
        }
        if (pid == null) {
            throw BizException.invalid("Enter a policy number");
        }
        Map<String, Object> pol = Db.queryOne("SELECT p.policy_id, p.policy_no, p.status, p.pay_plan, p.total_premium, c.first_name || ' ' || c.last_name AS insured FROM policy p JOIN customer c ON c.customer_id = p.customer_id WHERE p.policy_id = ?", pid);
        if (pol == null) {
            throw BizException.notFound("Policy");
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>(pol);
        out.put("balance", balance(pid));
        out.put("invoices", Db.query("SELECT inv_id, inv_no, due_date, amount, paid_amount, late_fee, status FROM invoice WHERE policy_id = ? ORDER BY due_date", pid));
        out.put("payments", Db.query("SELECT pmt_id, amount, method, reference, status, username, received_at FROM payment WHERE policy_id = ? ORDER BY pmt_id DESC", pid));
        out.put("refunds", Db.query("SELECT refund_id, amount, reason, status, requested_by, approved_by, check_no, ts FROM refund WHERE policy_id = ? ORDER BY refund_id DESC", pid));
        out.put("plans", Db.query("SELECT plan_type, installments, down_payment, created_at FROM payment_plan WHERE policy_id = ? ORDER BY plan_id DESC", pid));
        return out;
    }

    /** Records a payment and applies it to the oldest open invoices (late fee first). */
    public static Map<String, Object> recordPayment(final Ctx c, final Params p) throws Exception {
        c.require("BILL_PAY");
        final long pid = p.lng("policyId", "Policy");
        final BigDecimal amount = p.positiveMoney("amount", "Payment amount");
        final String method = p.req("method", "Method", 10);
        if (!method.matches("CHECK|EFT|CARD|CASH")) {
            throw BizException.invalid("Method must be CHECK, EFT, CARD or CASH");
        }
        final String ref = p.opt("reference", "Reference", 30);
        if ("CHECK".equals(method) && ref == null) {
            throw BizException.invalid("Check number is required for check payments");
        }
        BigDecimal max = Cfg.getMoney("billing.max_payment", "100000.00");
        if (amount.compareTo(max) > 0) {
            throw BizException.invalid("Payment exceeds the single-payment limit of " + max.toPlainString());
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = PolicySvc.load(pid);
                if ("QUOTE".equals(pol.get("status")) || "REFERRED".equals(pol.get("status")) || "DECLINED".equals(pol.get("status"))) {
                    throw BizException.conflict("Payments can only be taken on bound policies");
                }
                if (ref != null && Db.count("SELECT COUNT(*) FROM payment WHERE policy_id = ? AND reference = ? AND method = ? AND status = 'POSTED'", pid, ref, method) > 0) {
                    throw BizException.conflict("A payment with reference " + ref + " was already posted (duplicate submission?)");
                }
                long pmtId = Db.insert("INSERT INTO payment(policy_id, amount, method, reference, username) VALUES (?,?,?,?,?)", pid, amount, method, ref, c.user);
                BigDecimal left = applyToInvoices(pid, amount, pmtId);
                Audit.log(c.user, "PAYMENT", "POLICY", pid, "OK", method + " " + amount + " unapplied=" + left);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("pmt_id", pmtId);
                out.put("unapplied", left);
                out.put("balance", balance(pid));
                return out;
            }
        });
    }

    static BigDecimal applyToInvoices(long pid, BigDecimal amount, long pmtId) throws SQLException {
        BigDecimal left = amount;
        Long firstInv = null;
        for (Map<String, Object> inv : Db.query("SELECT * FROM invoice WHERE policy_id = ? AND status IN ('OPEN','PARTIAL','OVERDUE') ORDER BY due_date, inv_id", pid)) {
            if (left.signum() <= 0) {
                break;
            }
            BigDecimal due = Money.nz(inv.get("amount")).add(Money.nz(inv.get("late_fee"))).subtract(Money.nz(inv.get("paid_amount")));
            BigDecimal apply = left.min(due);
            BigDecimal newPaid = Money.nz(inv.get("paid_amount")).add(apply);
            String st = newPaid.compareTo(Money.nz(inv.get("amount")).add(Money.nz(inv.get("late_fee")))) >= 0 ? "PAID" : "PARTIAL";
            Db.update("UPDATE invoice SET paid_amount = ?, status = ? WHERE inv_id = ?", newPaid, st, inv.get("inv_id"));
            if (firstInv == null) {
                firstInv = ((Number) inv.get("inv_id")).longValue();
            }
            left = left.subtract(apply);
        }
        if (firstInv != null) {
            Db.update("UPDATE payment SET inv_id = ? WHERE pmt_id = ?", firstInv, pmtId);
        }
        return Money.round(left);
    }

    static Long requestRefundInternal(Ctx c, long pid, BigDecimal amount, String reason) throws SQLException {
        long id = Db.insert("INSERT INTO refund(policy_id, amount, reason, requested_by) VALUES (?,?,?,?)", pid, amount, reason, c.user);
        Audit.log(c.user, "REFUND_REQUEST", "POLICY", pid, "OK", reason + " " + amount);
        return id;
    }

    public static Map<String, Object> requestRefund(final Ctx c, final Params p) throws Exception {
        c.require("BILL_REFUND");
        final long pid = p.lng("policyId", "Policy");
        final BigDecimal amount = p.positiveMoney("amount", "Refund amount");
        final String reason = p.req("reason", "Reason", 120);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                PolicySvc.load(pid);
                BigDecimal credit = (BigDecimal) balance(pid).get("credit");
                BigDecimal pending = Db.money("SELECT COALESCE(SUM(amount),0) FROM refund WHERE policy_id = ? AND status IN ('REQUESTED','APPROVED')", pid);
                if (amount.compareTo(credit.subtract(pending)) > 0) {
                    throw BizException.conflict("Refund exceeds available credit of " + credit.subtract(pending).max(Money.ZERO).toPlainString());
                }
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("refund_id", requestRefundInternal(c, pid, amount, reason));
                return out;
            }
        });
    }

    /** Approval requires BILL_APPROVE; above the threshold it also requires FIN_SUPER; requester cannot approve. */
    public static Map<String, Object> approveRefund(final Ctx c, final Params p) throws Exception {
        c.require("BILL_APPROVE");
        final long id = p.lng("id", "Refund id");
        final boolean approve = !"reject".equals(p.str("decision"));
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> r = Db.queryOne("SELECT * FROM refund WHERE refund_id = ?", id);
                if (r == null) {
                    throw BizException.notFound("Refund");
                }
                if (!"REQUESTED".equals(r.get("status"))) {
                    throw BizException.conflict("Refund is " + r.get("status"));
                }
                if (c.user.equals(r.get("requested_by"))) {
                    throw BizException.forbidden("You cannot approve a refund you requested");
                }
                BigDecimal limit = Cfg.getMoney("approval.refund_limit", "2500.00");
                if (approve && Money.nz(r.get("amount")).compareTo(limit) > 0 && !c.has("FIN_SUPER")) {
                    throw BizException.forbidden("Refunds above " + limit.toPlainString() + " need finance supervisor approval");
                }
                String st = approve ? "APPROVED" : "REJECTED";
                Db.update("UPDATE refund SET status = ?, approved_by = ? WHERE refund_id = ? AND status = 'REQUESTED'", st, c.user, id);
                Audit.log(c.user, approve ? "REFUND_APPROVE" : "REFUND_REJECT", "REFUND", id, "OK", String.valueOf(r.get("amount")));
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("status", st);
                return out;
            }
        });
    }

    public static Map<String, Object> issueRefund(final Ctx c, final Params p) throws Exception {
        c.require("BILL_APPROVE");
        final long id = p.lng("id", "Refund id");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> r = Db.queryOne("SELECT * FROM refund WHERE refund_id = ?", id);
                if (r == null) {
                    throw BizException.notFound("Refund");
                }
                if (!"APPROVED".equals(r.get("status"))) {
                    throw BizException.conflict("Only approved refunds can be issued");
                }
                String check = "R" + (100000 + id);
                Db.update("UPDATE refund SET status = 'ISSUED', check_no = ? WHERE refund_id = ?", check, id);
                Audit.log(c.user, "REFUND_ISSUE", "REFUND", id, "OK", check);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("check_no", check);
                return out;
            }
        });
    }

    public static List<Map<String, Object>> pendingRefunds(Ctx c) throws Exception {
        c.require("BILL_READ");
        return Db.query("SELECT r.refund_id, p.policy_no, r.amount, r.reason, r.status, r.requested_by, r.ts FROM refund r JOIN policy p ON p.policy_id = r.policy_id WHERE r.status IN ('REQUESTED','APPROVED') ORDER BY r.refund_id");
    }

    /** Re-plans the open, unpaid invoices of an active policy into a new installment schedule. */
    public static Map<String, Object> changePlan(final Ctx c, final Params p) throws Exception {
        c.require("BILL_PAY");
        final long pid = p.lng("policyId", "Policy");
        final String plan = p.req("plan", "Plan", 10);
        if (!plan.matches("ANNUAL|SEMI|QUARTERLY|MONTHLY")) {
            throw BizException.invalid("Unknown plan");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> pol = PolicySvc.load(pid);
                if (!"ACTIVE".equals(pol.get("status"))) {
                    throw BizException.conflict("Only active policies can change plans");
                }
                if (Db.count("SELECT COUNT(*) FROM invoice WHERE policy_id = ? AND status IN ('PARTIAL','OVERDUE')", pid) > 0) {
                    throw BizException.conflict("Settle partial or overdue invoices before changing the plan");
                }
                BigDecimal remaining = Db.money("SELECT COALESCE(SUM(amount),0) FROM invoice WHERE policy_id = ? AND status = 'OPEN'", pid);
                if (remaining.signum() == 0) {
                    throw BizException.conflict("No open invoices to re-plan");
                }
                Db.update("UPDATE invoice SET status = 'VOID' WHERE policy_id = ? AND status = 'OPEN'", pid);
                int n = installments(plan);
                java.sql.Date start = Dates.addDays(Dates.today(), 15);
                java.sql.Date exp = (java.sql.Date) pol.get("exp_date");
                List<BigDecimal> parts = split(remaining, n);
                int months = 12 / n;
                int made = 0;
                BigDecimal carry = BigDecimal.ZERO;
                for (int i = 0; i < n; i++) {
                    java.sql.Date due = Dates.addMonths(start, i * months);
                    if (!due.before(exp) && i > 0) {
                        carry = carry.add(parts.get(i));
                        continue;
                    }
                    createInvoice(pid, parts.get(i), due);
                    made++;
                }
                if (carry.signum() > 0) {
                    createInvoice(pid, carry, Dates.addDays(exp, -15));
                    made++;
                }
                Db.update("UPDATE policy SET pay_plan = ? WHERE policy_id = ?", plan, pid);
                Db.update("INSERT INTO payment_plan(policy_id, plan_type, installments, down_payment, created_by) VALUES (?,?,?,?,?)", pid, plan, made, parts.get(0), c.user);
                Audit.log(c.user, "PLAN_CHANGE", "POLICY", pid, "OK", plan + " remaining=" + remaining);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("invoices", made);
                out.put("remaining", remaining);
                return out;
            }
        });
    }

    public static Map<String, Object> commissionStatement(Ctx c, Params p) throws Exception {
        c.require("BILL_READ");
        List<Object> a = new ArrayList<Object>();
        StringBuilder sql = new StringBuilder("SELECT a.agent_code, a.name, cm.period, p.policy_no, cm.amount, cm.status FROM commission cm JOIN agent a ON a.agent_id = cm.agent_id JOIN policy p ON p.policy_id = cm.policy_id WHERE 1=1");
        if (p.str("agentId") != null) {
            sql.append(" AND cm.agent_id = ?");
            a.add(p.lng("agentId", "Agent"));
        }
        if (p.str("period") != null) {
            if (!p.str("period").matches("\\d{4}-\\d{2}")) {
                throw BizException.invalid("Period must be yyyy-mm");
            }
            sql.append(" AND cm.period = ?");
            a.add(p.str("period"));
        }
        sql.append(" ORDER BY a.agent_code, cm.period, p.policy_no LIMIT 1000");
        List<Map<String, Object>> rows = Db.query(sql.toString(), a.toArray());
        BigDecimal total = BigDecimal.ZERO;
        for (Map<String, Object> r : rows) {
            total = total.add(Money.nz(r.get("amount")));
        }
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("rows", rows);
        out.put("total", Money.round(total));
        return out;
    }

    public static Map<String, Object> payCommissions(final Ctx c, final Params p) throws Exception {
        c.require("FIN_SUPER");
        final String period = p.req("period", "Period", 7);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                int n = Db.update("UPDATE commission SET status = 'PAID' WHERE period = ? AND status = 'ACCRUED'", period);
                Audit.log(c.user, "COMMISSION_PAY", "COMMISSION", period, "OK", n + " rows");
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("paid", n);
                return out;
            }
        });
    }
}
