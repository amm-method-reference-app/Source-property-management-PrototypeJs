package com.pmui.util;

import java.sql.SQLException;

/** Writes audit_log rows. Never receives passwords. Joins the caller's transaction when one is active. */
public final class Audit {
    private Audit() {
    }

    public static void log(String user, String action, String entity, Object entityId, String outcome, String detail) {
        try {
            String d = detail == null ? null : (detail.length() > 400 ? detail.substring(0, 400) : detail);
            Db.update("INSERT INTO audit_log(username, action, entity, entity_id, outcome, detail) VALUES (?,?,?,?,?,?)",
                    user, action, entity, entityId == null ? null : String.valueOf(entityId), outcome, d);
        } catch (SQLException e) {
            Log.error("audit", "Audit write failed: " + e.getMessage());
        }
    }

    /** Failure audit; call after a rollback so the failure itself is still recorded. */
    public static void logFailure(String user, String action, String detail) {
        log(user, action, null, null, "FAIL", detail);
    }
}
