package com.pmui.svc;

import com.pmui.sec.Ctx;
import com.pmui.util.BizException;
import com.pmui.util.Db;
import com.pmui.util.Money;
import com.pmui.util.Params;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Filtered reports plus a CSV renderer with correct escaping. */
public final class ReportSvc {
    public static final String[] REPORTS = {"POLICY_PRODUCTION", "CLAIMS_LOSS_RUN", "CLAIMS_AGING", "BILLING_AGING", "COMMISSIONS", "OPERATIONS"};

    private ReportSvc() {
    }

    public static Map<String, Object> run(Ctx c, Params p) throws Exception {
        c.require("REPORT_RUN");
        String name = p.req("report", "Report", 30);
        List<Object> a = new ArrayList<Object>();
        String sql;
        if ("POLICY_PRODUCTION".equals(name)) {
            StringBuilder s = new StringBuilder("SELECT p.policy_no, p.policy_type, p.status, p.eff_date, p.exp_date, p.premium, p.total_premium, cu.last_name || ', ' || cu.first_name AS insured, COALESCE(ag.name,'(direct)') AS agent FROM policy p JOIN customer cu ON cu.customer_id = p.customer_id LEFT JOIN agent ag ON ag.agent_id = p.agent_id WHERE 1=1");
            range(s, a, p, "p.eff_date");
            if (p.str("status") != null) {
                s.append(" AND p.status = ?");
                a.add(p.str("status"));
            }
            sql = s.append(" ORDER BY p.eff_date, p.policy_no LIMIT 2000").toString();
        } else if ("CLAIMS_LOSS_RUN".equals(name)) {
            StringBuilder s = new StringBuilder("SELECT cl.claim_no, p.policy_no, cl.loss_date, cl.loss_type, cl.status, cl.total_reserve, cl.total_paid, cl.fraud_score FROM claim cl JOIN policy p ON p.policy_id = cl.policy_id WHERE 1=1");
            range(s, a, p, "cl.loss_date");
            if (p.str("status") != null) {
                s.append(" AND cl.status = ?");
                a.add(p.str("status"));
            }
            if (p.str("lossType") != null) {
                s.append(" AND cl.loss_type = ?");
                a.add(p.str("lossType"));
            }
            sql = s.append(" ORDER BY cl.loss_date DESC, cl.claim_no LIMIT 2000").toString();
        } else if ("CLAIMS_AGING".equals(name)) {
            sql = "SELECT claim_no, status, adjuster, loss_date, report_date, DATEDIFF('day', report_date, CURRENT_DATE) AS age_days, total_reserve, total_paid FROM claim WHERE status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED') ORDER BY age_days DESC LIMIT 2000";
        } else if ("BILLING_AGING".equals(name)) {
            sql = "SELECT i.inv_no, p.policy_no, i.due_date, i.amount, i.paid_amount, i.late_fee, i.status, DATEDIFF('day', i.due_date, CURRENT_DATE) AS days_past_due FROM invoice i JOIN policy p ON p.policy_id = i.policy_id WHERE i.status IN ('OPEN','PARTIAL','OVERDUE') AND i.due_date < CURRENT_DATE ORDER BY i.due_date LIMIT 2000";
        } else if ("COMMISSIONS".equals(name)) {
            sql = "SELECT a.agent_code, a.name, cm.period, COUNT(*) AS policies, SUM(cm.amount) AS commission FROM commission cm JOIN agent a ON a.agent_id = cm.agent_id GROUP BY a.agent_code, a.name, cm.period ORDER BY a.agent_code, cm.period";
        } else if ("OPERATIONS".equals(name)) {
            sql = "SELECT job_code, status, COUNT(*) AS runs, SUM(processed) AS items, MAX(started) AS last_run FROM job_run GROUP BY job_code, status ORDER BY job_code, status";
        } else {
            throw BizException.invalid("Unknown report " + name);
        }
        List<Map<String, Object>> rows = Db.query(sql, a.toArray());
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("report", name);
        out.put("generated", com.pmui.util.Dates.fmtTs(new Date()));
        out.put("generatedBy", c.user);
        out.put("count", rows.size());
        out.put("rows", rows);
        return out;
    }

    private static void range(StringBuilder s, List<Object> a, Params p, String col) {
        if (p.str("from") != null) {
            s.append(" AND ").append(col).append(" >= ?");
            a.add(p.date("from", "From date"));
        }
        if (p.str("to") != null) {
            s.append(" AND ").append(col).append(" <= ?");
            a.add(p.date("to", "To date"));
        }
    }

    @SuppressWarnings("unchecked")
    public static String toCsv(Map<String, Object> report) {
        List<Map<String, Object>> rows = (List<Map<String, Object>>) report.get("rows");
        StringBuilder sb = new StringBuilder();
        if (rows.isEmpty()) {
            return "No rows\r\n";
        }
        boolean first = true;
        for (String k : rows.get(0).keySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append(Money.csv(k));
        }
        sb.append("\r\n");
        for (Map<String, Object> r : rows) {
            first = true;
            for (Object v : r.values()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(Money.csv(v));
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    public static Map<String, Object> dashboard(Ctx c) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("openClaims", Db.count("SELECT COUNT(*) FROM claim WHERE status IN ('OPEN','INVESTIGATING','APPROVED','REOPENED')"));
        m.put("activePolicies", Db.count("SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE'"));
        m.put("myTasks", Db.count("SELECT COUNT(*) FROM task WHERE assigned_to = ? AND status = 'OPEN'", c.user));
        m.put("overdueTasks", Db.count("SELECT COUNT(*) FROM task WHERE assigned_to = ? AND status = 'OPEN' AND due_date < CURRENT_DATE", c.user));
        m.put("pendingReferrals", Db.count("SELECT COUNT(*) FROM uw_referral WHERE status = 'PENDING'"));
        m.put("overdueInvoices", Db.count("SELECT COUNT(*) FROM invoice WHERE status = 'OVERDUE'"));
        m.put("unreadNotifications", Db.count("SELECT COUNT(*) FROM notification WHERE username = ? AND read_flag = FALSE", c.user));
        m.put("flaggedClaims", Db.count("SELECT COUNT(*) FROM claim WHERE siu_status = 'FLAGGED'"));
        return m;
    }

    public static Map<String, Object> systemInfo(Ctx c) throws Exception {
        c.require("ADMIN");
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("java", System.getProperty("java.version"));
        m.put("os", System.getProperty("os.name"));
        m.put("db", Db.url());
        m.put("dbVersion", Db.scalar("VALUES DATABASE_VERSION()"));
        m.put("customers", Db.count("SELECT COUNT(*) FROM customer"));
        m.put("policies", Db.count("SELECT COUNT(*) FROM policy"));
        m.put("claims", Db.count("SELECT COUNT(*) FROM claim"));
        m.put("auditRows", Db.count("SELECT COUNT(*) FROM audit_log"));
        m.put("activeSessions", Db.count("SELECT COUNT(*) FROM app_session WHERE closed = FALSE"));
        m.put("freeMemoryMb", Runtime.getRuntime().freeMemory() / 1048576);
        return m;
    }
}
