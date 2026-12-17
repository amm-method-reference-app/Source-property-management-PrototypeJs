package com.pmui.sec;

import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Cfg;
import com.pmui.util.Db;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Login, session lifetime, lockout and password management, all enforced server-side. */
public final class AuthSvc {
    private AuthSvc() {
    }

    public static Map<String, Object> login(final String username, final String password) throws Exception {
        if (username == null || username.length() == 0 || password == null || password.length() == 0) {
            throw BizException.invalid("Username and password are required");
        }
        final Map<String, Object> u = Db.queryOne("SELECT * FROM app_user WHERE username = ?", username.trim());
        if (u == null) {
            Audit.log(username.trim(), "LOGIN", "USER", null, "FAIL", "unknown user");
            throw new BizException("AUTH", "Invalid username or password");
        }
        long now = System.currentTimeMillis();
        Timestamp lockedUntil = (Timestamp) u.get("locked_until");
        if ("DISABLED".equals(u.get("status"))) {
            Audit.log(username, "LOGIN", "USER", u.get("user_id"), "FAIL", "disabled");
            throw new BizException("AUTH", "Account is disabled");
        }
        if (lockedUntil != null && lockedUntil.getTime() > now) {
            Audit.log(username, "LOGIN", "USER", u.get("user_id"), "FAIL", "locked");
            throw new BizException("AUTH", "Account locked until " + lockedUntil);
        }
        boolean ok = PasswordHasher.verify(password, (String) u.get("pass_salt"), (String) u.get("pass_hash"));
        final long uid = ((Number) u.get("user_id")).longValue();
        if (!ok) {
            int fails = ((Number) u.get("failed_logins")).intValue() + 1;
            int max = Cfg.getInt("login.max_failures", 5);
            if (fails >= max) {
                int mins = Cfg.getInt("login.lock_minutes", 15);
                Db.update("UPDATE app_user SET failed_logins = 0, status='LOCKED', locked_until = ? WHERE user_id = ?",
                        new Timestamp(now + mins * 60000L), uid);
                Audit.log(username, "LOGIN", "USER", uid, "FAIL", "locked after " + fails + " failures");
            } else {
                Db.update("UPDATE app_user SET failed_logins = ? WHERE user_id = ?", fails, uid);
                Audit.log(username, "LOGIN", "USER", uid, "FAIL", "bad password");
            }
            throw new BizException("AUTH", "Invalid username or password");
        }
        final String token = PasswordHasher.newToken();
        Db.tx(new Db.Unit<Object>() {
            public Object run() throws Exception {
                Db.update("UPDATE app_user SET failed_logins = 0, status = 'ACTIVE', locked_until = NULL, last_login = CURRENT_TIMESTAMP WHERE user_id = ?", uid);
                Db.update("INSERT INTO app_session(token, user_id, created_at, last_seen) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)", token, uid);
                Audit.log((String) u.get("username"), "LOGIN", "USER", uid, "OK", null);
                return null;
            }
        });
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("token", token);
        out.put("username", u.get("username"));
        out.put("fullName", u.get("full_name"));
        out.put("role", u.get("role_code"));
        out.put("mustChange", u.get("must_change"));
        out.put("perms", permsFor((String) u.get("role_code")));
        return out;
    }

    public static Set<String> permsFor(String role) throws SQLException {
        Set<String> s = new HashSet<String>();
        for (Map<String, Object> r : Db.query("SELECT perm_code FROM role_perm WHERE role_code = ?", role)) {
            s.add((String) r.get("perm_code"));
        }
        return s;
    }

    /** Resolves a token, enforcing the idle timeout; returns null when invalid or expired. */
    public static Ctx resolve(String token) throws SQLException {
        if (token == null || token.length() == 0) {
            return null;
        }
        Map<String, Object> s = Db.queryOne(
                "SELECT s.last_seen, s.closed, u.user_id, u.username, u.role_code, u.status FROM app_session s JOIN app_user u ON u.user_id = s.user_id WHERE s.token = ?",
                token);
        if (s == null || Boolean.TRUE.equals(s.get("closed")) || "DISABLED".equals(s.get("status"))) {
            return null;
        }
        long idle = Cfg.getInt("session.idle_minutes", 20) * 60000L;
        if (System.currentTimeMillis() - ((Timestamp) s.get("last_seen")).getTime() > idle) {
            Db.update("UPDATE app_session SET closed = TRUE WHERE token = ?", token);
            return null;
        }
        Db.update("UPDATE app_session SET last_seen = CURRENT_TIMESTAMP WHERE token = ?", token);
        String role = (String) s.get("role_code");
        return new Ctx(token, ((Number) s.get("user_id")).longValue(), (String) s.get("username"), role, permsFor(role));
    }

    public static void logout(Ctx c) throws SQLException {
        Db.update("UPDATE app_session SET closed = TRUE WHERE token = ?", c.token);
        Audit.log(c.user, "LOGOUT", "USER", c.userId, "OK", null);
    }

    public static void changePassword(Ctx c, String oldPw, String newPw) throws Exception {
        Map<String, Object> u = Db.queryOne("SELECT pass_salt, pass_hash FROM app_user WHERE user_id = ?", c.userId);
        if (u == null || !PasswordHasher.verify(oldPw == null ? "" : oldPw, (String) u.get("pass_salt"), (String) u.get("pass_hash"))) {
            Audit.log(c.user, "PWD_CHANGE", "USER", c.userId, "FAIL", "wrong current password");
            throw BizException.invalid("Current password is incorrect");
        }
        setPassword(c.userId, newPw, false);
        Audit.log(c.user, "PWD_CHANGE", "USER", c.userId, "OK", null);
    }

    /** Validates policy, generates a fresh per-user salt and stores the derived hash. */
    public static void setPassword(long userId, String newPw, boolean mustChange) throws SQLException {
        String v = PasswordHasher.policyViolation(newPw);
        if (v != null) {
            throw BizException.invalid(v);
        }
        String salt = PasswordHasher.newSalt();
        Db.update("UPDATE app_user SET pass_salt = ?, pass_hash = ?, must_change = ?, failed_logins = 0, locked_until = NULL, status = 'ACTIVE' WHERE user_id = ?",
                salt, PasswordHasher.hash(newPw, salt), mustChange, userId);
    }

    public static List<Map<String, Object>> purgeExpiredSessions() throws SQLException {
        Db.update("DELETE FROM app_session WHERE closed = TRUE");
        return null;
    }
}
