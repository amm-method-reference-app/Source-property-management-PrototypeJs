package com.pmui.svc;

import com.pmui.util.Cfg;
import com.pmui.util.Db;
import com.pmui.util.Money;
import java.sql.SQLException;
import java.util.Calendar;
import java.util.Map;

/** Rule-based fraud scoring. Indicators and weights live in fraud_indicator; hits are stored per claim. */
public final class FraudSvc {
    private FraudSvc() {
    }

    static boolean applies(String code, Map<String, Object> cl, Map<String, Object> pol) throws SQLException {
        Object claimId = cl.get("claim_id");
        java.sql.Date loss = (java.sql.Date) cl.get("loss_date");
        if ("EARLY_LOSS".equals(code)) {
            return (loss.getTime() - ((java.sql.Date) pol.get("eff_date")).getTime()) / 86400000L < 30;
        }
        if ("LATE_REPORT".equals(code)) {
            return (((java.sql.Date) cl.get("report_date")).getTime() - loss.getTime()) / 86400000L > 30;
        }
        if ("REPEAT_CLAIMANT".equals(code)) {
            return Db.count("SELECT COUNT(*) FROM claim c2 JOIN policy p2 ON p2.policy_id = c2.policy_id WHERE p2.customer_id = ? AND c2.claim_id <> ?", pol.get("customer_id"), claimId) >= 2;
        }
        if ("HIGH_VALUE".equals(code)) {
            return Money.nz(cl.get("total_reserve")).compareTo(Cfg.getMoney("fraud.high_value", "75000")) > 0;
        }
        if ("PRE_CANCEL".equals(code)) {
            return pol.get("cancel_date") != null;
        }
        if ("WEEKEND_FIRE".equals(code)) {
            Calendar c = Calendar.getInstance();
            c.setTime(loss);
            int d = c.get(Calendar.DAY_OF_WEEK);
            return "FIRE".equals(cl.get("loss_type")) && (d == Calendar.SATURDAY || d == Calendar.SUNDAY);
        }
        if ("NEAR_EXPIRY".equals(code)) {
            return (((java.sql.Date) pol.get("exp_date")).getTime() - loss.getTime()) / 86400000L < 15;
        }
        return false;
    }

    /** Recomputes hits and score (0-100, capped) and flags the claim for SIU at/above the threshold. */
    public static int score(long claimId) throws SQLException {
        Map<String, Object> cl = Db.queryOne("SELECT * FROM claim WHERE claim_id = ?", claimId);
        Map<String, Object> pol = Db.queryOne("SELECT * FROM policy WHERE policy_id = ?", cl.get("policy_id"));
        Db.update("DELETE FROM claim_fraud_hit WHERE claim_id = ?", claimId);
        int total = 0;
        for (Map<String, Object> ind : Db.query("SELECT * FROM fraud_indicator WHERE active = TRUE ORDER BY ind_code")) {
            String code = (String) ind.get("ind_code");
            if (applies(code, cl, pol)) {
                Db.update("INSERT INTO claim_fraud_hit(claim_id, ind_code) VALUES (?,?)", claimId, code);
                total += ((Number) ind.get("weight")).intValue();
            }
        }
        total = Math.min(100, total);
        Db.update("UPDATE claim SET fraud_score = ? WHERE claim_id = ?", total, claimId);
        if (total >= Cfg.getInt("fraud.siu_threshold", 60) && "NONE".equals(cl.get("siu_status"))) {
            Db.update("UPDATE claim SET siu_status = 'FLAGGED' WHERE claim_id = ?", claimId);
            ClaimSvc.activity("system", claimId, "SIU", "Auto-flagged for SIU review, score " + total);
            WorkflowSvc.notifyRole("CLAIMS_MGR", "Claim " + cl.get("claim_no") + " flagged for SIU (score " + total + ")");
        }
        return total;
    }
}
