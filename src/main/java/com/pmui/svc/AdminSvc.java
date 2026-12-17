package com.pmui.svc;

import com.pmui.sec.AuthSvc;
import com.pmui.sec.Ctx;
import com.pmui.sec.PasswordHasher;
import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Cfg;
import com.pmui.util.Db;
import com.pmui.util.Params;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Users, roles, configuration, lookups, audit and error-log viewers. */
public final class AdminSvc {
    private AdminSvc() {
    }

    public static List<Map<String, Object>> users(Ctx c) throws Exception {
        c.require("ADMIN");
        return Db.query("SELECT user_id, username, full_name, email, role_code, status, failed_logins, last_login, must_change FROM app_user ORDER BY username");
    }

    public static List<Map<String, Object>> roles(Ctx c) throws Exception {
        c.require("ADMIN");
        return Db.query("SELECT r.role_code, r.description, (SELECT COUNT(*) FROM role_perm rp WHERE rp.role_code = r.role_code) AS perms FROM app_role r ORDER BY r.role_code");
    }

    /** Creates a user with a temporary password that must be changed at first login. */
    public static Map<String, Object> createUser(final Ctx c, final Params p) throws Exception {
        c.require("ADMIN");
        final String name = p.req("username", "Username", 30).toLowerCase();
        if (!name.matches("[a-z][a-z0-9._-]{2,29}")) {
            throw BizException.invalid("Username must be 3-30 chars: letters, digits, . _ -");
        }
        final String full = p.req("fullName", "Full name", 80);
        final String role = p.req("role", "Role", 20);
        final String tmp = p.req("tempPassword", "Temporary password", 60);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.count("SELECT COUNT(*) FROM app_role WHERE role_code = ?", role) == 0) {
                    throw BizException.invalid("Unknown role " + role);
                }
                if (Db.count("SELECT COUNT(*) FROM app_user WHERE username = ?", name) > 0) {
                    throw BizException.conflict("Username already exists");
                }
                String v = PasswordHasher.policyViolation(tmp);
                if (v != null) {
                    throw BizException.invalid(v);
                }
                String salt = PasswordHasher.newSalt();
                long id = Db.insert("INSERT INTO app_user(username, full_name, email, role_code, pass_salt, pass_hash, must_change) VALUES (?,?,?,?,?,?,TRUE)",
                        name, full, p.opt("email", "Email", 120), role, salt, PasswordHasher.hash(tmp, salt));
                Audit.log(c.user, "USER_CREATE", "USER", id, "OK", name + " role=" + role);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("user_id", id);
                return out;
            }
        });
    }

    public static Map<String, Object> updateUser(final Ctx c, final Params p) throws Exception {
        c.require("ADMIN");
        final long id = p.lng("id", "User id");
        final String role = p.req("role", "Role", 20);
        final String status = p.req("status", "Status", 10);
        if (!status.matches("ACTIVE|DISABLED|LOCKED")) {
            throw BizException.invalid("Status must be ACTIVE, DISABLED or LOCKED");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> u = Db.queryOne("SELECT * FROM app_user WHERE user_id = ?", id);
                if (u == null) {
                    throw BizException.notFound("User");
                }
                if (Db.count("SELECT COUNT(*) FROM app_role WHERE role_code = ?", role) == 0) {
                    throw BizException.invalid("Unknown role " + role);
                }
                if (id == c.userId && !"ACTIVE".equals(status)) {
                    throw BizException.conflict("You cannot disable or lock your own account");
                }
                if ("ADMIN".equals(u.get("role_code")) && (!"ADMIN".equals(role) || !"ACTIVE".equals(status))
                        && Db.count("SELECT COUNT(*) FROM app_user WHERE role_code = 'ADMIN' AND status = 'ACTIVE' AND user_id <> ?", id) == 0) {
                    throw BizException.conflict("At least one active administrator must remain");
                }
                Db.update("UPDATE app_user SET role_code = ?, status = ?, full_name = ?, email = ?, locked_until = CASE WHEN ? = 'ACTIVE' THEN NULL ELSE locked_until END, failed_logins = 0 WHERE user_id = ?",
                        role, status, p.str("fullName", (String) u.get("full_name")), p.opt("email", "Email", 120), status, id);
                if ("DISABLED".equals(status)) {
                    Db.update("UPDATE app_session SET closed = TRUE WHERE user_id = ?", id);
                }
                Audit.log(c.user, "USER_UPDATE", "USER", id, "OK", role + "/" + status);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    public static Map<String, Object> resetPassword(final Ctx c, final Params p) throws Exception {
        c.require("ADMIN");
        final long id = p.lng("id", "User id");
        final String tmp = p.req("tempPassword", "Temporary password", 60);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.count("SELECT COUNT(*) FROM app_user WHERE user_id = ?", id) == 0) {
                    throw BizException.notFound("User");
                }
                AuthSvc.setPassword(id, tmp, true);
                Db.update("UPDATE app_session SET closed = TRUE WHERE user_id = ?", id);
                Audit.log(c.user, "PWD_RESET", "USER", id, "OK", null);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    public static Map<String, Object> permissions(Ctx c, Params p) throws Exception {
        c.require("ADMIN");
        String role = p.req("role", "Role", 20);
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("all", Db.query("SELECT perm_code, description FROM perm ORDER BY perm_code"));
        List<String> granted = new ArrayList<String>();
        for (Map<String, Object> r : Db.query("SELECT perm_code FROM role_perm WHERE role_code = ?", role)) {
            granted.add((String) r.get("perm_code"));
        }
        out.put("granted", granted);
        return out;
    }

    /** perms is a comma separated list; ADMIN role always keeps the ADMIN permission. */
    public static Map<String, Object> savePermissions(final Ctx c, final Params p) throws Exception {
        c.require("ADMIN");
        final String role = p.req("role", "Role", 20);
        final String list = p.str("perms", "");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.count("SELECT COUNT(*) FROM app_role WHERE role_code = ?", role) == 0) {
                    throw BizException.notFound("Role");
                }
                List<String> codes = new ArrayList<String>();
                for (String s : list.split(",")) {
                    if (s.trim().length() > 0) {
                        if (Db.count("SELECT COUNT(*) FROM perm WHERE perm_code = ?", s.trim()) == 0) {
                            throw BizException.invalid("Unknown permission " + s.trim());
                        }
                        codes.add(s.trim());
                    }
                }
                if ("ADMIN".equals(role) && !codes.contains("ADMIN")) {
                    throw BizException.conflict("The ADMIN role must keep the ADMIN permission");
                }
                Db.update("DELETE FROM role_perm WHERE role_code = ?", role);
                for (String s : codes) {
                    Db.update("INSERT INTO role_perm(role_code, perm_code) VALUES (?,?)", role, s);
                }
                Audit.log(c.user, "ROLE_PERMS", "ROLE", role, "OK", codes.size() + " permissions");
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("count", codes.size());
                return out;
            }
        });
    }

    public static List<Map<String, Object>> config(Ctx c) throws Exception {
        c.require("ADMIN");
        return Db.query("SELECT cfg_key, cfg_value, description FROM config_setting ORDER BY cfg_key");
    }

    public static Map<String, Object> saveConfig(final Ctx c, final Params p) throws Exception {
        c.require("ADMIN");
        final String key = p.req("key", "Key", 40);
        final String val = p.req("value", "Value", 200);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Object old = Db.scalar("SELECT cfg_value FROM config_setting WHERE cfg_key = ?", key);
                if (old == null) {
                    throw BizException.notFound("Setting " + key);
                }
                if (key.endsWith("_minutes") || key.endsWith("_failures") || key.startsWith("search.") || key.endsWith("_days")) {
                    try {
                        if (Integer.parseInt(val) < 1) {
                            throw BizException.invalid(key + " must be a positive whole number");
                        }
                    } catch (NumberFormatException e) {
                        throw BizException.invalid(key + " must be a positive whole number");
                    }
                }
                Db.update("UPDATE config_setting SET cfg_value = ? WHERE cfg_key = ?", val, key);
                Cfg.clear();
                Audit.log(c.user, "CONFIG_SAVE", "CONFIG", key, "OK", old + "->" + val);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    public static List<Map<String, Object>> lookups(Ctx c, Params p) throws Exception {
        c.require("READ_ANY");
        if (p.str("type") != null) {
            return Db.query("SELECT code, label, sort_order, active FROM lookup WHERE lookup_type = ? ORDER BY sort_order, code", p.str("type"));
        }
        return Db.query("SELECT lookup_type, code, label, sort_order, active FROM lookup ORDER BY lookup_type, sort_order, code");
    }

    public static Map<String, Object> saveLookup(final Ctx c, final Params p) throws Exception {
        c.require("ADMIN");
        final String type = p.req("type", "Type", 20).toUpperCase();
        final String code = p.req("code", "Code", 30).toUpperCase();
        final String label = p.req("label", "Label", 80);
        final boolean active = !"false".equals(p.str("active", "true"));
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.update("UPDATE lookup SET label = ?, active = ? WHERE lookup_type = ? AND code = ?", label, active, type, code) == 0) {
                    Db.update("INSERT INTO lookup(lookup_type, code, label, sort_order, active) VALUES (?,?,?,?,?)", type, code, label, p.intOpt("sort", 99), active);
                }
                Audit.log(c.user, "LOOKUP_SAVE", "LOOKUP", type + "." + code, "OK", label);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    public static List<Map<String, Object>> audit(Ctx c, Params p) throws Exception {
        c.require("AUDIT_READ");
        StringBuilder sql = new StringBuilder("SELECT audit_id, ts, username, action, entity, entity_id, outcome, detail FROM audit_log WHERE 1=1");
        List<Object> a = new ArrayList<Object>();
        if (p.str("user") != null) {
            sql.append(" AND username = ?");
            a.add(p.str("user"));
        }
        if (p.str("action") != null) {
            sql.append(" AND action LIKE ?");
            a.add(p.str("action").toUpperCase() + "%");
        }
        if (p.str("entity") != null) {
            sql.append(" AND entity = ?");
            a.add(p.str("entity").toUpperCase());
        }
        if (p.str("outcome") != null) {
            sql.append(" AND outcome = ?");
            a.add(p.str("outcome").toUpperCase());
        }
        if (p.str("from") != null) {
            sql.append(" AND ts >= ?");
            a.add(new java.sql.Timestamp(p.date("from", "From").getTime()));
        }
        sql.append(" ORDER BY audit_id DESC LIMIT ").append(p.limit(500));
        return Db.query(sql.toString(), a.toArray());
    }

    public static List<Map<String, Object>> errors(Ctx c, Params p) throws Exception {
        c.require("AUDIT_READ");
        return Db.query("SELECT error_id, ts, username, source, message FROM error_log ORDER BY error_id DESC LIMIT " + p.limit(200));
    }

    public static void logError(String user, String source, String msg) {
        try {
            Db.update("INSERT INTO error_log(username, source, message) VALUES (?,?,?)", user, source, PolicySvc.cut(msg == null ? "" : msg, 500));
        } catch (Exception ignored) {
            // error logging must never mask the original failure
        }
    }
}
