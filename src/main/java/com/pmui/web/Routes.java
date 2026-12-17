package com.pmui.web;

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
import com.pmui.util.Params;
import java.util.LinkedHashMap;
import java.util.Map;

/** The complete API surface: action name -> handler. Authorization is enforced inside the services. */
public final class Routes {
    private static final Map<String, Handler> MAP = new LinkedHashMap<String, Handler>();

    private Routes() {
    }

    public static Handler get(String action) {
        return MAP.get(action);
    }

    public static int count() {
        return MAP.size();
    }

    public static java.util.Set<String> names() {
        return MAP.keySet();
    }

    private static void r(String name, Handler h) {
        MAP.put(name, h);
    }

    static {
        // session
        r("auth.logout", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                AuthSvc.logout(c);
                return new LinkedHashMap<String, Object>();
            }
        });
        r("auth.password", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                AuthSvc.changePassword(c, p.str("oldPassword"), p.str("newPassword"));
                return new LinkedHashMap<String, Object>();
            }
        });
        r("auth.me", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("username", c.user);
                m.put("role", c.role);
                m.put("perms", c.perms);
                return m;
            }
        });
        r("dashboard", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ReportSvc.dashboard(c);
            }
        });
        // customers
        r("customer.search", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.search(c, p);
            }
        });
        r("customer.get", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.get(c, p);
            }
        });
        r("customer.create", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.create(c, p);
            }
        });
        r("customer.update", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.update(c, p);
            }
        });
        r("property.add", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.addProperty(c, p);
            }
        });
        r("property.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.propertiesOf(c, p);
            }
        });
        r("property.history", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return CustomerSvc.propertyHistory(c, p);
            }
        });
        // policies
        r("policy.search", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.search(c, p);
            }
        });
        r("policy.get", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.get(c, p);
            }
        });
        r("policy.coverages", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.coverageDefs(c);
            }
        });
        r("policy.agents", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.agents(c);
            }
        });
        r("quote.rate", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.rateQuote(c, p);
            }
        });
        r("quote.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.saveQuote(c, p);
            }
        });
        r("policy.bind", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.bind(c, p);
            }
        });
        r("policy.endorse", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.endorse(c, p);
            }
        });
        r("policy.cancel", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.cancel(c, p);
            }
        });
        r("policy.reinstate", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.reinstate(c, p);
            }
        });
        r("policy.renew", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return PolicySvc.renewManual(c, p);
            }
        });
        // claims
        r("claim.search", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.search(c, p);
            }
        });
        r("claim.get", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.get(c, p);
            }
        });
        r("claim.fnol", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.fnol(c, p);
            }
        });
        r("claim.assign", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.assign(c, p);
            }
        });
        r("claim.note", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.addNote(c, p);
            }
        });
        r("claim.reserve", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.setReserve(c, p);
            }
        });
        r("claim.pay.request", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.requestPayment(c, p);
            }
        });
        r("claim.pay.approve", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.approvePayment(c, p);
            }
        });
        r("claim.pay.issue", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.issuePayment(c, p);
            }
        });
        r("claim.pay.pending", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.pendingPayments(c);
            }
        });
        r("claim.status", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.changeStatus(c, p);
            }
        });
        r("claim.fraud", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.fraudDecision(c, p);
            }
        });
        r("claim.subro.add", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.addSubrogation(c, p);
            }
        });
        r("claim.subro.recover", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.recordRecovery(c, p);
            }
        });
        r("claim.adjusters", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ClaimSvc.adjusters(c);
            }
        });
        // underwriting
        r("uw.referrals", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.referrals(c, p);
            }
        });
        r("uw.decide", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.decide(c, p);
            }
        });
        r("uw.factors", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.rateFactors(c);
            }
        });
        r("uw.factor.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.saveFactor(c, p);
            }
        });
        r("uw.moratoria", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.moratoria(c);
            }
        });
        r("uw.moratorium.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.saveMoratorium(c, p);
            }
        });
        r("uw.moratorium.lift", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.liftMoratorium(c, p);
            }
        });
        r("reins.view", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.reinsurance(c, p);
            }
        });
        r("reins.treaty.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return UnderwritingSvc.saveTreaty(c, p);
            }
        });
        // billing
        r("billing.inquiry", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.inquiry(c, p);
            }
        });
        r("billing.pay", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.recordPayment(c, p);
            }
        });
        r("billing.refund.request", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.requestRefund(c, p);
            }
        });
        r("billing.refund.decide", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.approveRefund(c, p);
            }
        });
        r("billing.refund.issue", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.issueRefund(c, p);
            }
        });
        r("billing.refund.pending", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.pendingRefunds(c);
            }
        });
        r("billing.plan", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.changePlan(c, p);
            }
        });
        r("billing.commissions", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.commissionStatement(c, p);
            }
        });
        r("billing.commissions.pay", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return BillingSvc.payCommissions(c, p);
            }
        });
        // workflow and documents
        r("task.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.tasks(c, p);
            }
        });
        r("task.create", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.createTask(c, p);
            }
        });
        r("task.done", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.completeTask(c, p);
            }
        });
        r("diary.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.diaries(c, p);
            }
        });
        r("diary.add", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.addDiary(c, p);
            }
        });
        r("diary.close", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.closeDiary(c, p);
            }
        });
        r("notify.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.notifications(c, p);
            }
        });
        r("notify.read", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.markRead(c, p);
            }
        });
        r("doc.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.documents(c, p);
            }
        });
        r("letter.templates", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.templates(c);
            }
        });
        r("letter.generate", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.generateLetter(c, p);
            }
        });
        r("letter.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.letters(c, p);
            }
        });
        r("letter.template.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return WorkflowSvc.saveTemplate(c, p);
            }
        });
        // reports and jobs
        r("report.run", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ReportSvc.run(c, p);
            }
        });
        r("job.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return JobSvc.list(c);
            }
        });
        r("job.run", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return JobSvc.run(c, p);
            }
        });
        // admin
        r("admin.users", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.users(c);
            }
        });
        r("admin.roles", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.roles(c);
            }
        });
        r("admin.user.create", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.createUser(c, p);
            }
        });
        r("admin.user.update", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.updateUser(c, p);
            }
        });
        r("admin.user.reset", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.resetPassword(c, p);
            }
        });
        r("admin.perms", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.permissions(c, p);
            }
        });
        r("admin.perms.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.savePermissions(c, p);
            }
        });
        r("admin.config", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.config(c);
            }
        });
        r("admin.config.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.saveConfig(c, p);
            }
        });
        r("lookup.list", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.lookups(c, p);
            }
        });
        r("lookup.save", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.saveLookup(c, p);
            }
        });
        r("admin.audit", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.audit(c, p);
            }
        });
        r("admin.errors", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return AdminSvc.errors(c, p);
            }
        });
        r("admin.system", new Handler() {
            public Object handle(Ctx c, Params p) throws Exception {
                return ReportSvc.systemInfo(c);
            }
        });
    }
}
