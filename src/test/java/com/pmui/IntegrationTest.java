package com.pmui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.pmui.sec.AuthSvc;
import com.pmui.sec.Ctx;
import com.pmui.svc.AdminSvc;
import com.pmui.svc.BillingSvc;
import com.pmui.svc.ClaimSvc;
import com.pmui.svc.CustomerSvc;
import com.pmui.svc.JobSvc;
import com.pmui.svc.PolicySvc;
import com.pmui.svc.ReportSvc;
import com.pmui.svc.UnderwritingSvc;
import com.pmui.svc.WorkflowSvc;
import com.pmui.util.BizException;
import com.pmui.util.Dates;
import com.pmui.util.Db;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.BeforeClass;
import org.junit.Test;

/** End-to-end tests of services against a real HSQLDB file database created by the real schema and seed. */
public class IntegrationTest extends TestBase {
    @BeforeClass
    public static void setUp() throws Exception {
        boot();
    }

    private static void expect(String code, Callable<?> c) throws Exception {
        try {
            c.call();
            fail("Expected " + code);
        } catch (BizException e) {
            assertEquals(code, e.getCode());
        }
    }

    private static String today(int offset) {
        return Dates.fmt(Dates.addDays(Dates.today(), offset));
    }

    // ---------------------------------------------------------------- seed

    @Test
    public void seedMeetsTargets() throws Exception {
        assertTrue(Db.count("SELECT COUNT(*) FROM customer") >= 100);
        assertTrue(Db.count("SELECT COUNT(*) FROM policy") >= 150);
        assertTrue(Db.count("SELECT COUNT(*) FROM app_user") >= 10);
        long ops = Db.count("SELECT COUNT(*) FROM invoice") + Db.count("SELECT COUNT(*) FROM payment") + Db.count("SELECT COUNT(*) FROM claim")
                + Db.count("SELECT COUNT(*) FROM claim_activity") + Db.count("SELECT COUNT(*) FROM policy_coverage");
        assertTrue("operational records " + ops, ops >= 500);
    }

    @Test
    public void seedFinancialStateIsConsistent() throws Exception {
        assertEquals(0, Db.count("SELECT COUNT(*) FROM claim WHERE total_paid > total_reserve"));
        for (Map<String, Object> c : Db.query("SELECT claim_id, total_paid FROM claim")) {
            BigDecimal issued = Db.money("SELECT COALESCE(SUM(amount),0) FROM claim_payment WHERE claim_id = ? AND status = 'ISSUED'", c.get("claim_id"));
            assertEquals(0, issued.compareTo((BigDecimal) c.get("total_paid")));
        }
    }

    // ---------------------------------------------------------------- auth

    @Test
    public void loginUsesStoredSaltAndRejectsBadPassword() throws Exception {
        Ctx c = login("csr1");
        assertEquals("CSR", c.role);
        expect("AUTH", new Callable<Object>() {
            public Object call() throws Exception {
                return AuthSvc.login("csr1", "WrongPass999");
            }
        });
        Map<String, Object> u = Db.queryOne("SELECT pass_salt, pass_hash FROM app_user WHERE username = 'csr1'");
        assertEquals(32, ((String) u.get("pass_salt")).length());
        assertEquals(0, Db.count("SELECT COUNT(*) FROM audit_log WHERE detail LIKE ?", "%" + readPassword() + "%"));
    }

    @Test
    public void lockoutAfterConfiguredFailures() throws Exception {
        Db.update("INSERT INTO app_user(username, full_name, role_code, pass_salt, pass_hash) VALUES ('locktest','Lock Test','CSR','00','00')");
        for (int i = 0; i < 5; i++) {
            try {
                AuthSvc.login("locktest", "Nope12345");
            } catch (BizException expected) {
                assertEquals("AUTH", expected.getCode());
            }
        }
        assertEquals("LOCKED", Db.scalar("SELECT status FROM app_user WHERE username = 'locktest'"));
        try {
            AuthSvc.login("locktest", "Nope12345");
            fail();
        } catch (BizException e) {
            assertTrue(e.getMessage().startsWith("Account locked"));
        }
    }

    @Test
    public void sessionExpiresWhenIdle() throws Exception {
        Ctx c = login("csr2");
        assertNotNull(AuthSvc.resolve(c.token));
        Db.update("UPDATE app_session SET last_seen = TIMESTAMPADD(SQL_TSI_MINUTE, -45, CURRENT_TIMESTAMP) WHERE token = ?", c.token);
        assertNull(AuthSvc.resolve(c.token));
        assertNull(AuthSvc.resolve(c.token));
    }

    @Test
    public void logoutClosesSession() throws Exception {
        Ctx c = login("csr2");
        AuthSvc.logout(c);
        assertNull(AuthSvc.resolve(c.token));
    }

    @Test
    public void changePasswordRequiresOldAndPolicy() throws Exception {
        Db.update("INSERT INTO app_user(username, full_name, role_code, pass_salt, pass_hash) VALUES ('pwtest','Pw Test','CSR','00','00')");
        long id = ((Number) Db.scalar("SELECT user_id FROM app_user WHERE username = 'pwtest'")).longValue();
        AuthSvc.setPassword(id, "OldPass123", false);
        final Ctx fake = new Ctx("x", id, "pwtest", "CSR", java.util.Collections.<String>emptySet());
        try {
            AuthSvc.changePassword(fake, "bad", "NewPass123");
            fail();
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("incorrect"));
        }
        try {
            AuthSvc.changePassword(fake, "OldPass123", "short");
            fail();
        } catch (BizException e) {
            assertEquals("VALIDATION", e.getCode());
        }
        AuthSvc.changePassword(fake, "OldPass123", "NewPass123");
        assertNotNull(AuthSvc.login("pwtest", "NewPass123"));
    }

    @Test
    public void authorizationDeniedAtServiceBoundary() throws Exception {
        final Ctx audit = login("audit1");
        final Ctx adj = login("adj1");
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return CustomerSvc.create(audit, p("firstName", "A", "lastName", "B"));
            }
        });
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return AdminSvc.users(adj);
            }
        });
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.recordPayment(audit, p("policyId", "1", "amount", "1.00", "method", "EFT"));
            }
        });
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return JobSvc.run(adj, "FRAUD");
            }
        });
    }

    // ---------------------------------------------------------------- customers

    @Test
    public void customerValidationAndDuplicateCheck() throws Exception {
        final Ctx csr = login("csr1");
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return CustomerSvc.create(csr, p("firstName", "", "lastName", "X"));
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return CustomerSvc.create(csr, p("firstName", "Zed", "lastName", "Zork", "email", "not-an-email"));
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return CustomerSvc.create(csr, p("firstName", "Zed", "lastName", "Zork", "zip", "12"));
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return CustomerSvc.create(csr, p("firstName", "Zed", "lastName", "Zork", "dob", "2999-01-01"));
            }
        });
        Map<String, Object> a = CustomerSvc.create(csr, p("firstName", "Dupe", "lastName", "Tester", "zip", "78701"));
        assertTrue(a.get("cust_no").toString().startsWith("C"));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return CustomerSvc.create(csr, p("firstName", "dupe", "lastName", "TESTER", "zip", "78701"));
            }
        });
        assertNotNull(CustomerSvc.create(csr, p("firstName", "Dupe", "lastName", "Tester", "zip", "78701", "force", "true")));
    }

    @Test
    public void searchIsBoundedAndParameterized() throws Exception {
        Ctx csr = login("csr1");
        List<Map<String, Object>> r = CustomerSvc.search(csr, p("lastName", "e", "limit", "5"));
        assertTrue(r.size() <= 5);
        assertEquals(0, CustomerSvc.search(csr, p("lastName", "x' OR '1'='1")).size());
        assertTrue(CustomerSvc.search(csr, p("lastName", "zzzznotfound")).isEmpty());
    }

    // ---------------------------------------------------------------- helpers

    /** Creates a customer and a property; returns propertyId * 1,000,000 + customerId. */
    private long newCustomerWithProperty(Ctx csr, String last, String year, String roof, String protection) throws Exception {
        Map<String, Object> c = CustomerSvc.create(csr, p("firstName", "Test", "lastName", last, "zip", "78701", "state", "TX"));
        long cid = ((Number) c.get("customer_id")).longValue();
        Map<String, Object> pr = CustomerSvc.addProperty(csr, p("customerId", String.valueOf(cid), "addr1", "1 Test Way", "city", "Austin", "state", "TX", "zip", "78701",
                "yearBuilt", year, "sqFt", "2000", "construction", "MASONRY", "roofType", roof, "protectionClass", protection, "dwellingValue", "300000.00"));
        return ((Number) pr.get("property_id")).longValue() * 1000000L + cid;
    }

    private com.pmui.util.Params quoteParams(long packed, String eff) {
        return p("customerId", String.valueOf(packed % 1000000L), "propertyId", String.valueOf(packed / 1000000L), "type", "HO3", "effDate", eff,
                "term", "12", "payPlan", "QUARTERLY", "claimFreeYears", "3", "cov_DWELLING_limit", "300000.00");
    }

    private long boundPolicy(Ctx csr, String last, String plan) throws Exception {
        long packed = newCustomerWithProperty(csr, last, "2009", "TILE", "4");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(-3)).with("payPlan", plan));
        long pid = ((Number) q.get("policy_id")).longValue();
        PolicySvc.bind(csr, p("id", String.valueOf(pid)));
        return pid;
    }

    private long claimOn(Ctx csr, long pid) throws Exception {
        Map<String, Object> f = ClaimSvc.fnol(csr, p("policyId", String.valueOf(pid), "lossDate", today(-1), "lossType", "WATER", "description", "Burst pipe in kitchen"));
        return ((Number) f.get("claim_id")).longValue();
    }

    // ---------------------------------------------------------------- policy lifecycle

    @Test
    public void quoteBindCreatesInvoicesAndCommission() throws Exception {
        final Ctx csr = login("csr1");
        long packed = newCustomerWithProperty(csr, "Binder", "2005", "ASPHALT", "4");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(1)).with("agentId", "1"));
        assertEquals("QUOTE", q.get("status"));
        final long pid = ((Number) q.get("policy_id")).longValue();
        BigDecimal total = (BigDecimal) q.get("total");
        Map<String, Object> b = PolicySvc.bind(csr, p("id", String.valueOf(pid)));
        assertEquals(4, b.get("invoices"));
        assertEquals(0, Db.money("SELECT SUM(amount) FROM invoice WHERE policy_id = ?", pid).compareTo(total));
        assertEquals(1, Db.count("SELECT COUNT(*) FROM commission WHERE policy_id = ?", pid));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return PolicySvc.bind(csr, p("id", String.valueOf(pid)));
            }
        });
    }

    @Test
    public void oldHomeWithBadRoofIsReferredAndCannotBeBound() throws Exception {
        final Ctx csr = login("csr1");
        final Ctx uw = login("uw1");
        long packed = newCustomerWithProperty(csr, "Referral", "1930", "WOOD_SHAKE", "9");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(2)));
        assertEquals("REFERRED", q.get("status"));
        final long pid = ((Number) q.get("policy_id")).longValue();
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return PolicySvc.bind(csr, p("id", String.valueOf(pid)));
            }
        });
        final long ref = ((Number) Db.scalar("SELECT referral_id FROM uw_referral WHERE policy_id = ?", pid)).longValue();
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return UnderwritingSvc.decide(csr, p("id", String.valueOf(ref), "decision", "APPROVED", "note", "x"));
            }
        });
        UnderwritingSvc.decide(uw, p("id", String.valueOf(ref), "decision", "APPROVED", "note", "Roof inspection passed"));
        assertEquals("QUOTE", Db.scalar("SELECT status FROM policy WHERE policy_id = ?", pid));
        assertEquals("ACTIVE", PolicySvc.bind(csr, p("id", String.valueOf(pid))).get("status"));
    }

    @Test
    public void dwellingLimitMustBeNearReplacementCost() throws Exception {
        final Ctx csr = login("csr1");
        final long packed = newCustomerWithProperty(csr, "Under", "2010", "METAL", "3");
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return PolicySvc.saveQuote(csr, quoteParams(packed, today(1)).with("cov_DWELLING_limit", "100000.00"));
            }
        });
    }

    @Test
    public void backdatedEffectiveDateRejected() throws Exception {
        final Ctx csr = login("csr1");
        final long packed = newCustomerWithProperty(csr, "Backdate", "2010", "METAL", "3");
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return PolicySvc.saveQuote(csr, quoteParams(packed, today(-200)));
            }
        });
    }

    @Test
    public void cancelProRatesRefundOnlyOnMoneyReceivedAndReinstates() throws Exception {
        Ctx csr = login("csr1");
        long pid = boundPolicy(csr, "Canceller", "ANNUAL");
        BigDecimal total = Db.money("SELECT total_premium FROM policy WHERE policy_id = ?", pid);
        BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", total.toPlainString(), "method", "EFT", "reference", "CANC-1"));
        Map<String, Object> c = PolicySvc.cancel(csr, p("id", String.valueOf(pid), "cancelDate", today(0), "reason", "Insured request"));
        BigDecimal refund = (BigDecimal) c.get("refund");
        assertTrue("refund " + refund, refund.signum() > 0 && refund.compareTo(total) <= 0);
        assertEquals("CANCELLED", Db.scalar("SELECT status FROM policy WHERE policy_id = ?", pid));
        assertEquals("REQUESTED", Db.scalar("SELECT status FROM refund WHERE policy_id = ?", pid));
        PolicySvc.reinstate(csr, p("id", String.valueOf(pid), "reason", "Cancelled in error"));
        assertEquals("ACTIVE", Db.scalar("SELECT status FROM policy WHERE policy_id = ?", pid));
        assertEquals("REJECTED", Db.scalar("SELECT status FROM refund WHERE policy_id = ?", pid));
    }

    @Test
    public void endorsementChangesPremiumAndBills() throws Exception {
        Ctx csr = login("csr1");
        long packed = newCustomerWithProperty(csr, "Endorse", "2012", "METAL", "3");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(-5)).with("payPlan", "ANNUAL"));
        long pid = ((Number) q.get("policy_id")).longValue();
        PolicySvc.bind(csr, p("id", String.valueOf(pid)));
        Map<String, Object> e = PolicySvc.endorse(csr, p("id", String.valueOf(pid), "covCode", "PERSONAL_PROP", "newLimit", "250000.00", "effDate", today(0), "reason", "Added valuables"));
        assertTrue(((BigDecimal) e.get("premiumChange")).signum() > 0);
        assertEquals(2, Db.count("SELECT COUNT(*) FROM invoice WHERE policy_id = ?", pid));
        assertEquals(1, Db.count("SELECT COUNT(*) FROM policy_txn WHERE policy_id = ? AND txn_type = 'ENDORSE'", pid));
    }

    @Test
    public void bindFailureRollsBackInvoicesAndStatus() throws Exception {
        Ctx csr = login("csr1");
        Ctx admin = login("admin");
        long packed = newCustomerWithProperty(csr, "Rollback", "2009", "TILE", "4");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(1)));
        long pid = ((Number) q.get("policy_id")).longValue();
        try {
            PolicySvc.bind(admin, p("id", String.valueOf(pid), "simulateFailure", "after_invoices"));
            fail();
        } catch (IllegalStateException e) {
            assertTrue(e.getMessage().contains("Simulated"));
        }
        assertEquals("QUOTE", Db.scalar("SELECT status FROM policy WHERE policy_id = ?", pid));
        assertEquals(0, Db.count("SELECT COUNT(*) FROM invoice WHERE policy_id = ?", pid));
        assertEquals(0, Db.count("SELECT COUNT(*) FROM commission WHERE policy_id = ?", pid));
        assertEquals(0, Db.count("SELECT COUNT(*) FROM policy_txn WHERE policy_id = ? AND txn_type = 'BIND'", pid));
    }

    @Test
    public void renewalCreatesLinkedQuoteOnlyOnce() throws Exception {
        final Ctx csr = login("csr1");
        long packed = newCustomerWithProperty(csr, "Renewer", "2011", "METAL", "3");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(-3)).with("payPlan", "ANNUAL"));
        final long pid = ((Number) q.get("policy_id")).longValue();
        PolicySvc.bind(csr, p("id", String.valueOf(pid)));
        Db.update("UPDATE policy SET eff_date = ?, exp_date = ? WHERE policy_id = ?", Dates.addDays(Dates.today(), -300), Dates.addDays(Dates.today(), 65), pid);
        Map<String, Object> r = PolicySvc.renew(csr, pid, false);
        assertEquals(pid, ((Number) Db.scalar("SELECT renewal_of FROM policy WHERE policy_id = ?", r.get("policy_id"))).longValue());
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return PolicySvc.renew(csr, pid, false);
            }
        });
    }

    @Test
    public void moratoriumBlocksNewQuotes() throws Exception {
        final Ctx csr = login("csr1");
        Ctx uw = login("uw1");
        final long packed = newCustomerWithProperty(csr, "Moratorium", "2010", "METAL", "3");
        Map<String, Object> m = UnderwritingSvc.saveMoratorium(uw, p("name", "Test storm", "state", "TX", "zipPrefix", "787", "startDate", today(-1), "endDate", today(10)));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return PolicySvc.saveQuote(csr, quoteParams(packed, today(1)));
            }
        });
        UnderwritingSvc.liftMoratorium(uw, p("id", String.valueOf(m.get("mor_id"))));
        assertNotNull(PolicySvc.saveQuote(csr, quoteParams(packed, today(1))));
    }

    // ---------------------------------------------------------------- billing

    @Test
    public void paymentValidationAndApplication() throws Exception {
        final Ctx csr = login("csr1");
        final long pid = boundPolicy(csr, "Payer", "QUARTERLY");
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", "0.00", "method", "EFT"));
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", "-10", "method", "EFT"));
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", "10.00", "method", "CHECK"));
            }
        });
        BigDecimal first = Db.money("SELECT amount FROM invoice WHERE policy_id = ? ORDER BY due_date LIMIT 1", pid);
        Map<String, Object> r = BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", first.add(new BigDecimal("10.00")).toPlainString(), "method", "EFT", "reference", "PAY-1"));
        assertEquals(new BigDecimal("0.00"), r.get("unapplied"));
        assertEquals(1, Db.count("SELECT COUNT(*) FROM invoice WHERE policy_id = ? AND status = 'PAID'", pid));
        assertEquals(1, Db.count("SELECT COUNT(*) FROM invoice WHERE policy_id = ? AND status = 'PARTIAL'", pid));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", "5.00", "method", "EFT", "reference", "PAY-1"));
            }
        });
    }

    @Test
    public void overpaymentBecomesCreditAndRefundNeedsSeparateApprover() throws Exception {
        final Ctx csr = login("csr1");
        final Ctx bill = login("bill1");
        final Ctx fin = login("fin1");
        final long pid = boundPolicy(csr, "Overpay", "ANNUAL");
        BigDecimal total = Db.money("SELECT total_premium FROM policy WHERE policy_id = ?", pid);
        BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", total.add(new BigDecimal("300.00")).toPlainString(), "method", "CARD", "reference", "OVER-1"));
        assertEquals(new BigDecimal("300.00"), BillingSvc.balance(pid).get("credit"));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.requestRefund(csr, p("policyId", String.valueOf(pid), "amount", "400.00", "reason", "too much"));
            }
        });
        final long rid = ((Number) BillingSvc.requestRefund(bill, p("policyId", String.valueOf(pid), "amount", "300.00", "reason", "Overpayment")).get("refund_id")).longValue();
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.approveRefund(bill, p("id", String.valueOf(rid)));
            }
        });
        BillingSvc.approveRefund(fin, p("id", String.valueOf(rid)));
        assertNotNull(BillingSvc.issueRefund(fin, p("id", String.valueOf(rid))).get("check_no"));
        assertEquals(new BigDecimal("0.00"), BillingSvc.balance(pid).get("credit"));
    }

    @Test
    public void largeRefundNeedsFinanceSupervisor() throws Exception {
        final Ctx csr = login("csr1");
        final Ctx other = login("bill1");
        final long pid = boundPolicy(csr, "BigRefund", "ANNUAL");
        BillingSvc.recordPayment(csr, p("policyId", String.valueOf(pid), "amount", "9000.00", "method", "EFT", "reference", "BIG-1"));
        final long rid = ((Number) BillingSvc.requestRefund(csr, p("policyId", String.valueOf(pid), "amount", "3000.00", "reason", "Overpayment")).get("refund_id")).longValue();
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return BillingSvc.approveRefund(other, p("id", String.valueOf(rid)));
            }
        });
    }

    @Test
    public void paymentJobAppliesLateFeeOnce() throws Exception {
        Ctx csr = login("csr1");
        Ctx fin = login("fin1");
        long pid = boundPolicy(csr, "Late", "MONTHLY");
        Db.update("UPDATE invoice SET due_date = ? WHERE policy_id = ? AND due_date = (SELECT MIN(due_date) FROM invoice WHERE policy_id = ?)", Dates.addDays(Dates.today(), -40), pid, pid);
        Map<String, Object> r1 = JobSvc.run(fin, "PAYMENT");
        assertTrue(((Number) r1.get("processed")).intValue() >= 1);
        assertEquals(new BigDecimal("15.00"), Db.scalar("SELECT late_fee FROM invoice WHERE policy_id = ? AND status = 'OVERDUE'", pid));
        JobSvc.run(fin, "PAYMENT");
        assertEquals(new BigDecimal("15.00"), Db.scalar("SELECT late_fee FROM invoice WHERE policy_id = ? AND status = 'OVERDUE'", pid));
    }

    // ---------------------------------------------------------------- claims

    @Test
    public void fnolValidatesCoverageDates() throws Exception {
        final Ctx csr = login("csr1");
        final long pid = boundPolicy(csr, "Fnol", "ANNUAL");
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.fnol(csr, p("policyId", String.valueOf(pid), "lossDate", today(5), "lossType", "FIRE", "description", "future"));
            }
        });
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.fnol(csr, p("policyId", String.valueOf(pid), "lossDate", today(-400), "lossType", "FIRE", "description", "before inception"));
            }
        });
        long cid = claimOn(csr, pid);
        assertNotNull(Db.scalar("SELECT adjuster FROM claim WHERE claim_id = ?", cid));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.fnol(csr, p("policyId", String.valueOf(pid), "lossDate", today(-1), "lossType", "WATER", "description", "dup"));
            }
        });
    }

    @Test
    public void claimReserveApprovePayCloseFlow() throws Exception {
        Ctx csr = login("csr1");
        final Ctx mgr = login("cmgr");
        final Ctx adj = login("adj1");
        long pid = boundPolicy(csr, "Flow", "ANNUAL");
        final long cid = claimOn(csr, pid);
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "no reserve"));
            }
        });
        ClaimSvc.setReserve(adj, p("id", String.valueOf(cid), "amount", "12000.00", "reason", "Initial"));
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "Covered"));
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.requestPayment(adj, p("id", String.valueOf(cid), "amount", "0", "payee", "Insured", "payType", "INDEMNITY"));
            }
        });
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.requestPayment(adj, p("id", String.valueOf(cid), "amount", "13000.00", "payee", "Insured", "payType", "INDEMNITY"));
            }
        });
        final long pay = ((Number) ClaimSvc.requestPayment(adj, p("id", String.valueOf(cid), "amount", "9000.00", "payee", "Insured", "payType", "INDEMNITY")).get("pay_id")).longValue();
        assertEquals("PENDING", Db.scalar("SELECT status FROM claim_payment WHERE pay_id = ?", pay));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.issuePayment(adj, p("payId", String.valueOf(pay)));
            }
        });
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.approvePayment(adj, p("payId", String.valueOf(pay)));
            }
        });
        ClaimSvc.approvePayment(mgr, p("payId", String.valueOf(pay)));
        ClaimSvc.issuePayment(adj, p("payId", String.valueOf(pay)));
        assertEquals(0, Db.money("SELECT total_paid FROM claim WHERE claim_id = ?", cid).compareTo(new BigDecimal("9000.00")));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.issuePayment(adj, p("payId", String.valueOf(pay)));
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.setReserve(adj, p("id", String.valueOf(cid), "amount", "5000.00", "reason", "below paid"));
            }
        });
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "SETTLED", "reason", "Settled"));
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "CLOSED", "reason", "Closed"));
        assertEquals(0, Db.money("SELECT total_reserve FROM claim WHERE claim_id = ?", cid).compareTo(new BigDecimal("9000.00")));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "illegal"));
            }
        });
    }

    @Test
    public void issueFailureRollsBackLedger() throws Exception {
        Ctx csr = login("csr1");
        Ctx mgr = login("cmgr");
        Ctx admin = login("admin");
        long pid = boundPolicy(csr, "LedgerFail", "ANNUAL");
        long cid = claimOn(csr, pid);
        ClaimSvc.setReserve(mgr, p("id", String.valueOf(cid), "amount", "4000.00", "reason", "Initial"));
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "ok"));
        long pay = ((Number) ClaimSvc.requestPayment(mgr, p("id", String.valueOf(cid), "amount", "3000.00", "payee", "Insured", "payType", "INDEMNITY")).get("pay_id")).longValue();
        try {
            ClaimSvc.issuePayment(admin, p("payId", String.valueOf(pay), "simulateFailure", "1"));
            fail();
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("Simulated"));
        }
        assertEquals("APPROVED", Db.scalar("SELECT status FROM claim_payment WHERE pay_id = ?", pay));
        assertEquals(0, Db.money("SELECT total_paid FROM claim WHERE claim_id = ?", cid).signum());
    }

    @Test
    public void concurrentIssueOfSamePaymentPaysOnce() throws Exception {
        Ctx csr = login("csr1");
        final Ctx mgr = login("cmgr");
        long pid = boundPolicy(csr, "Race", "ANNUAL");
        long cid = claimOn(csr, pid);
        ClaimSvc.setReserve(mgr, p("id", String.valueOf(cid), "amount", "4000.00", "reason", "Initial"));
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "ok"));
        final long pay = ((Number) ClaimSvc.requestPayment(mgr, p("id", String.valueOf(cid), "amount", "3000.00", "payee", "Insured", "payType", "INDEMNITY")).get("pay_id")).longValue();
        ExecutorService ex = Executors.newFixedThreadPool(4);
        List<Future<Boolean>> fs = new ArrayList<Future<Boolean>>();
        for (int i = 0; i < 4; i++) {
            fs.add(ex.submit(new Callable<Boolean>() {
                public Boolean call() {
                    try {
                        ClaimSvc.issuePayment(mgr, p("payId", String.valueOf(pay)));
                        return Boolean.TRUE;
                    } catch (Exception e) {
                        return Boolean.FALSE;
                    }
                }
            }));
        }
        int ok = 0;
        for (Future<Boolean> f : fs) {
            if (f.get()) {
                ok++;
            }
        }
        ex.shutdown();
        assertEquals(1, ok);
        assertEquals(0, Db.money("SELECT total_paid FROM claim WHERE claim_id = ?", cid).compareTo(new BigDecimal("3000.00")));
    }

    @Test
    public void earlyLossScoresFraudAndBlocksPayments() throws Exception {
        Ctx csr = login("csr1");
        Ctx mgr = login("cmgr");
        final Ctx adj = login("adj1");
        long packed = newCustomerWithProperty(csr, "Fraudster", "2009", "TILE", "4");
        Map<String, Object> q = PolicySvc.saveQuote(csr, quoteParams(packed, today(-10)).with("payPlan", "ANNUAL"));
        long pid = ((Number) q.get("policy_id")).longValue();
        PolicySvc.bind(csr, p("id", String.valueOf(pid)));
        Map<String, Object> f = ClaimSvc.fnol(csr, p("policyId", String.valueOf(pid), "lossDate", today(-2), "lossType", "FIRE", "description", "Fire shortly after inception"));
        final long cid = ((Number) f.get("claim_id")).longValue();
        assertTrue(((Number) f.get("fraud_score")).intValue() >= 30);
        Db.update("UPDATE claim SET siu_status = 'FLAGGED' WHERE claim_id = ?", cid);
        ClaimSvc.setReserve(mgr, p("id", String.valueOf(cid), "amount", "5000.00", "reason", "r"));
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "ok"));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.requestPayment(adj, p("id", String.valueOf(cid), "amount", "100.00", "payee", "Insured", "payType", "INDEMNITY"));
            }
        });
        ClaimSvc.fraudDecision(mgr, p("id", String.valueOf(cid), "decision", "CLEARED", "note", "Documents verified"));
        assertNotNull(ClaimSvc.requestPayment(adj, p("id", String.valueOf(cid), "amount", "100.00", "payee", "Insured", "payType", "INDEMNITY")));
    }

    @Test
    public void subrogationCannotExceedPaid() throws Exception {
        Ctx csr = login("csr1");
        final Ctx mgr = login("cmgr");
        long pid = boundPolicy(csr, "Subro", "ANNUAL");
        final long cid = claimOn(csr, pid);
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.addSubrogation(mgr, p("id", String.valueOf(cid), "party", "Acme Plumbing", "amount", "100.00"));
            }
        });
        ClaimSvc.setReserve(mgr, p("id", String.valueOf(cid), "amount", "4000.00", "reason", "r"));
        ClaimSvc.changeStatus(mgr, p("id", String.valueOf(cid), "status", "APPROVED", "reason", "ok"));
        long pay = ((Number) ClaimSvc.requestPayment(mgr, p("id", String.valueOf(cid), "amount", "2000.00", "payee", "Insured", "payType", "INDEMNITY")).get("pay_id")).longValue();
        ClaimSvc.issuePayment(mgr, p("payId", String.valueOf(pay)));
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.addSubrogation(mgr, p("id", String.valueOf(cid), "party", "Acme Plumbing", "amount", "2500.00"));
            }
        });
        final long sid = ((Number) ClaimSvc.addSubrogation(mgr, p("id", String.valueOf(cid), "party", "Acme Plumbing", "amount", "1500.00")).get("sub_id")).longValue();
        ClaimSvc.recordRecovery(mgr, p("subId", String.valueOf(sid), "amount", "1000.00"));
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return ClaimSvc.recordRecovery(mgr, p("subId", String.valueOf(sid), "amount", "600.00"));
            }
        });
    }

    // ---------------------------------------------------------------- workflow / admin / jobs / reports

    @Test
    public void documentUploadRulesAndDownload() throws Exception {
        Ctx csr = login("csr1");
        final Ctx adj = login("adj1");
        long pid = boundPolicy(csr, "Docs", "ANNUAL");
        final long cid = claimOn(csr, pid);
        byte[] data = "synthetic photo report".getBytes("UTF-8");
        Map<String, Object> r = WorkflowSvc.upload(adj, "CLAIM", cid, "..\\..\\evil/report.txt", "text/plain", data, "Adjuster notes");
        Object[] d = WorkflowSvc.openDocument(adj, ((Number) r.get("doc_id")).longValue());
        assertEquals("report.txt", d[0]);
        assertTrue(((java.io.File) d[2]).getName().matches("[0-9a-f]{32}\\.txt"));
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return WorkflowSvc.upload(adj, "CLAIM", cid, "run.exe", "application/octet-stream", new byte[] {1, 2, 3}, null);
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return WorkflowSvc.upload(adj, "CLAIM", cid, "empty.txt", "text/plain", new byte[0], null);
            }
        });
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return WorkflowSvc.upload(adj, "CLAIM", cid, "big.txt", "text/plain", new byte[3 * 1024 * 1024], null);
            }
        });
        expect("NOTFOUND", new Callable<Object>() {
            public Object call() throws Exception {
                return WorkflowSvc.upload(adj, "CLAIM", 99999999L, "x.txt", "text/plain", new byte[] {1}, null);
            }
        });
    }

    @Test
    public void letterMergeRejectsUnknownTokens() throws Exception {
        Ctx csr = login("csr1");
        Ctx admin = login("admin");
        long pid = boundPolicy(csr, "Letter", "ANNUAL");
        Map<String, Object> l = WorkflowSvc.generateLetter(csr, p("template", "WELCOME", "policyId", String.valueOf(pid)));
        assertTrue(l.get("body").toString().contains("Letter"));
        assertFalse(l.get("body").toString().contains("{{"));
        try {
            WorkflowSvc.saveTemplate(admin, p("code", "BAD", "name", "Bad", "subject", "s", "body", "Hello {{ssn}}"));
            fail();
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("unknown field"));
        }
    }

    @Test
    public void tasksAreScopedToAssigneeUnlessManager() throws Exception {
        final Ctx csr = login("csr1");
        Ctx mgr = login("cmgr");
        Map<String, Object> t = WorkflowSvc.createTask(csr, p("title", "Call insured", "assignedTo", "bill1", "dueDate", today(2)));
        final long id = ((Number) t.get("task_id")).longValue();
        expect("FORBIDDEN", new Callable<Object>() {
            public Object call() throws Exception {
                return WorkflowSvc.completeTask(csr, p("id", String.valueOf(id)));
            }
        });
        WorkflowSvc.completeTask(mgr, p("id", String.valueOf(id)));
        assertTrue(Db.count("SELECT COUNT(*) FROM notification WHERE username = 'bill1' AND message = 'New task: Call insured'") >= 1);
    }

    @Test
    public void adminGuardsLastAdministratorAndAuditsWithoutSecrets() throws Exception {
        final Ctx admin = login("admin");
        final long adminId = ((Number) Db.scalar("SELECT user_id FROM app_user WHERE username = 'admin'")).longValue();
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return AdminSvc.updateUser(admin, p("id", String.valueOf(adminId), "role", "CSR", "status", "ACTIVE"));
            }
        });
        Map<String, Object> u = AdminSvc.createUser(admin, p("username", "newhire", "fullName", "New Hire", "role", "CSR", "tempPassword", "TempPass123"));
        assertNotNull(u.get("user_id"));
        assertEquals(0, Db.count("SELECT COUNT(*) FROM audit_log WHERE detail LIKE '%TempPass123%'"));
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return AdminSvc.createUser(admin, p("username", "newhire", "fullName", "Dup", "role", "CSR", "tempPassword", "TempPass123"));
            }
        });
        assertEquals(Boolean.TRUE, Db.scalar("SELECT must_change FROM app_user WHERE username = 'newhire'"));
    }

    @Test
    public void adminCannotRemoveOwnAdminPermission() throws Exception {
        final Ctx admin = login("admin");
        expect("CONFLICT", new Callable<Object>() {
            public Object call() throws Exception {
                return AdminSvc.savePermissions(admin, p("role", "ADMIN", "perms", "READ_ANY"));
            }
        });
    }

    @Test
    public void configChangesTakeEffectAndAreValidated() throws Exception {
        final Ctx admin = login("admin");
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return AdminSvc.saveConfig(admin, p("key", "search.max_rows", "value", "abc"));
            }
        });
        AdminSvc.saveConfig(admin, p("key", "search.max_rows", "value", "3"));
        assertTrue(CustomerSvc.search(login("csr1"), p()).size() <= 3);
        AdminSvc.saveConfig(admin, p("key", "search.max_rows", "value", "200"));
    }

    @Test
    public void jobsAreRecordedAndIdempotent() throws Exception {
        Ctx fin = login("fin1");
        for (String j : JobSvc.JOBS) {
            Map<String, Object> r = JobSvc.run(fin, j);
            assertEquals(0, ((Number) r.get("failed")).intValue());
        }
        assertTrue(Db.count("SELECT COUNT(*) FROM job_run WHERE status = 'SUCCESS'") >= JobSvc.JOBS.length);
        long cessions = Db.count("SELECT COUNT(*) FROM cession");
        JobSvc.run(fin, "REINSURANCE");
        assertEquals(cessions, Db.count("SELECT COUNT(*) FROM cession"));
        assertTrue(cessions > 0);
        JobSvc.run(fin, "RENEWAL");
        JobSvc.run(fin, "RENEWAL");
        assertEquals(0, Db.count("SELECT COUNT(*) FROM (SELECT renewal_of FROM policy WHERE renewal_of IS NOT NULL GROUP BY renewal_of HAVING COUNT(*) > 1) x"));
    }

    @Test
    public void expirationJobExpiresPastPolicies() throws Exception {
        Ctx csr = login("csr1");
        Ctx fin = login("fin1");
        long pid = boundPolicy(csr, "Expirer", "ANNUAL");
        Db.update("UPDATE policy SET exp_date = ?, eff_date = ? WHERE policy_id = ?", Dates.addDays(Dates.today(), -2), Dates.addDays(Dates.today(), -367), pid);
        JobSvc.run(fin, "EXPIRATION");
        assertEquals("EXPIRED", Db.scalar("SELECT status FROM policy WHERE policy_id = ?", pid));
    }

    @Test
    public void reportsFilterAndEscapeCsv() throws Exception {
        final Ctx csr = login("csr1");
        Map<String, Object> rep = ReportSvc.run(csr, p("report", "POLICY_PRODUCTION", "status", "ACTIVE"));
        assertTrue(((Number) rep.get("count")).intValue() > 0);
        assertNotNull(rep.get("generated"));
        assertTrue(ReportSvc.toCsv(rep).startsWith("policy_no,policy_type"));
        Map<String, Object> empty = ReportSvc.run(csr, p("report", "CLAIMS_LOSS_RUN", "from", "1990-01-01", "to", "1990-01-02"));
        assertEquals(0, empty.get("count"));
        assertEquals("No rows\r\n", ReportSvc.toCsv(empty));
        expect("VALIDATION", new Callable<Object>() {
            public Object call() throws Exception {
                return ReportSvc.run(csr, p("report", "NOPE"));
            }
        });
        Db.update("UPDATE customer SET last_name = 'O\"Brien, =Jr' WHERE cust_no = (SELECT MIN(cust_no) FROM customer)");
        String csv = ReportSvc.toCsv(ReportSvc.run(csr, p("report", "POLICY_PRODUCTION")));
        assertTrue(csv.contains("\"O\"\"Brien, =Jr"));
    }

    @Test
    public void databaseConstraintsRejectBadRowsDirectly() throws Exception {
        try {
            Db.update("INSERT INTO claim_payment(claim_id, payee, pay_type, amount, status) VALUES (1,'x','INDEMNITY',-5,'PENDING')");
            fail();
        } catch (java.sql.SQLException e) {
            assertTrue(e.getMessage().toLowerCase().contains("check") || e.getMessage().toLowerCase().contains("constraint"));
        }
        try {
            Db.update("INSERT INTO policy(policy_no, customer_id, property_id, policy_type, status, eff_date, exp_date) VALUES ('PX',1,1,'HO3','QUOTE',DATE '2020-01-02',DATE '2020-01-01')");
            fail();
        } catch (java.sql.SQLException e) {
            assertTrue(e.getMessage().toLowerCase().contains("constraint") || e.getMessage().toLowerCase().contains("check"));
        }
    }

    @Test
    public void auditRecordsFailuresAndSuccesses() throws Exception {
        Ctx audit = login("audit1");
        List<Map<String, Object>> a = AdminSvc.audit(audit, p("action", "LOGIN", "limit", "50"));
        assertFalse(a.isEmpty());
        boolean okSeen = false;
        for (Map<String, Object> r : a) {
            okSeen |= "OK".equals(r.get("outcome"));
        }
        assertTrue(okSeen);
        assertTrue(Db.count("SELECT COUNT(*) FROM audit_log WHERE outcome = 'FAIL'") > 0);
    }
}
