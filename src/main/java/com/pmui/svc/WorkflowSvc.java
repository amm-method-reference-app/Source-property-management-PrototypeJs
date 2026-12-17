package com.pmui.svc;

import com.pmui.sec.Ctx;
import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Cfg;
import com.pmui.util.Dates;
import com.pmui.util.Db;
import com.pmui.util.Params;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tasks, diaries, notifications, document storage and correspondence templates. */
public final class WorkflowSvc {
    private static final String[] ALLOWED_EXT = {"pdf", "txt", "png", "jpg", "jpeg", "csv"};

    private WorkflowSvc() {
    }

    // ---- notifications ----

    public static void notifyUser(String user, String msg) throws SQLException {
        if (user == null) {
            return;
        }
        Db.update("INSERT INTO notification(username, message) VALUES (?,?)", user, PolicySvc.cut(msg, 300));
    }

    public static void notifyRole(String role, String msg) throws SQLException {
        for (Map<String, Object> u : Db.query("SELECT username FROM app_user WHERE role_code = ? AND status = 'ACTIVE'", role)) {
            notifyUser((String) u.get("username"), msg);
        }
    }

    public static Map<String, Object> notifications(Ctx c, Params p) throws Exception {
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        out.put("items", Db.query("SELECT notif_id, message, read_flag, ts FROM notification WHERE username = ? ORDER BY notif_id DESC LIMIT 100", c.user));
        out.put("unread", Db.count("SELECT COUNT(*) FROM notification WHERE username = ? AND read_flag = FALSE", c.user));
        return out;
    }

    public static Map<String, Object> markRead(Ctx c, Params p) throws Exception {
        if (p.str("id") == null) {
            Db.update("UPDATE notification SET read_flag = TRUE WHERE username = ?", c.user);
        } else {
            Db.update("UPDATE notification SET read_flag = TRUE WHERE username = ? AND notif_id = ?", c.user, p.lng("id", "Notification"));
        }
        return new LinkedHashMap<String, Object>();
    }

    // ---- tasks ----

    static long createTaskInternal(String title, String desc, String to, java.sql.Date due, String prio, String etype, Long eid, String by) throws SQLException {
        return Db.insert("INSERT INTO task(title, description, assigned_to, due_date, priority, entity_type, entity_id, created_by) VALUES (?,?,?,?,?,?,?,?)",
                title, desc, to, due, prio, etype, eid, by);
    }

    public static Map<String, Object> createTask(final Ctx c, final Params p) throws Exception {
        c.require("TASK_WRITE");
        final String title = p.req("title", "Title", 120);
        final String to = p.str("assignedTo", c.user);
        final java.sql.Date due = p.date("dueDate", "Due date");
        final String prio = p.str("priority", "MEDIUM");
        if (!prio.matches("LOW|MEDIUM|HIGH")) {
            throw BizException.invalid("Priority must be LOW, MEDIUM or HIGH");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.count("SELECT COUNT(*) FROM app_user WHERE username = ? AND status = 'ACTIVE'", to) == 0) {
                    throw BizException.invalid("Assignee " + to + " is not an active user");
                }
                long id = createTaskInternal(title, p.opt("description", "Description", 400), to, due, prio, p.opt("entityType", "Entity type", 12), p.lngOpt("entityId", "Entity id"), c.user);
                if (!to.equals(c.user)) {
                    notifyUser(to, "New task: " + title);
                }
                Audit.log(c.user, "TASK_CREATE", "TASK", id, "OK", title);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("task_id", id);
                return out;
            }
        });
    }

    public static List<Map<String, Object>> tasks(Ctx c, Params p) throws Exception {
        c.require("TASK_READ");
        String who = p.bool("all") && c.has("TASK_ALL") ? null : c.user;
        String st = p.str("status", "OPEN");
        if (who == null) {
            return Db.query("SELECT t.*, (t.due_date < CURRENT_DATE AND t.status = 'OPEN') AS overdue FROM task t WHERE t.status = ? ORDER BY t.due_date LIMIT 300", st);
        }
        return Db.query("SELECT t.*, (t.due_date < CURRENT_DATE AND t.status = 'OPEN') AS overdue FROM task t WHERE t.assigned_to = ? AND t.status = ? ORDER BY t.due_date LIMIT 300", who, st);
    }

    public static Map<String, Object> completeTask(final Ctx c, final Params p) throws Exception {
        c.require("TASK_WRITE");
        final long id = p.lng("id", "Task id");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> t = Db.queryOne("SELECT * FROM task WHERE task_id = ?", id);
                if (t == null) {
                    throw BizException.notFound("Task");
                }
                if (!c.user.equals(t.get("assigned_to")) && !c.has("TASK_ALL")) {
                    throw BizException.forbidden("Task is assigned to " + t.get("assigned_to"));
                }
                if (Db.update("UPDATE task SET status = 'DONE' WHERE task_id = ? AND status = 'OPEN'", id) == 0) {
                    throw BizException.conflict("Task already completed");
                }
                Audit.log(c.user, "TASK_DONE", "TASK", id, "OK", null);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    // ---- diary ----

    public static Map<String, Object> addDiary(final Ctx c, final Params p) throws Exception {
        c.require("TASK_WRITE");
        final String et = p.req("entityType", "Entity type", 12);
        if (!et.matches("POLICY|CLAIM|CUSTOMER")) {
            throw BizException.invalid("Entity type must be POLICY, CLAIM or CUSTOMER");
        }
        final long eid = p.lng("entityId", "Entity id");
        final String note = p.req("note", "Note", 300);
        final java.sql.Date d = p.date("diaryDate", "Diary date");
        if (d.before(Dates.today())) {
            throw BizException.invalid("Diary date cannot be in the past");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                String table = et.equals("POLICY") ? "policy" : et.equals("CLAIM") ? "claim" : "customer";
                if (Db.count("SELECT COUNT(*) FROM " + table + " WHERE " + table + "_id = ?", eid) == 0) {
                    throw BizException.notFound(et);
                }
                long id = Db.insert("INSERT INTO diary(entity_type, entity_id, note, diary_date, username) VALUES (?,?,?,?,?)", et, eid, note, d, c.user);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("diary_id", id);
                return out;
            }
        });
    }

    public static List<Map<String, Object>> diaries(Ctx c, Params p) throws Exception {
        c.require("TASK_READ");
        return Db.query("SELECT diary_id, entity_type, entity_id, note, diary_date, status, (diary_date <= CURRENT_DATE AND status = 'OPEN') AS due FROM diary WHERE username = ? ORDER BY diary_date LIMIT 200", c.user);
    }

    public static Map<String, Object> closeDiary(Ctx c, Params p) throws Exception {
        c.require("TASK_WRITE");
        Db.update("UPDATE diary SET status = 'DONE' WHERE diary_id = ? AND username = ?", p.lng("id", "Diary id"), c.user);
        return new LinkedHashMap<String, Object>();
    }

    // ---- documents ----

    public static File docDir() {
        File d = new File(Cfg.get("docs.dir", "data/documents"));
        d.mkdirs();
        return d;
    }

    /** Validates name/extension, size cap and entity, stores bytes under a random server-side name. */
    public static Map<String, Object> upload(final Ctx c, final String entityType, final long entityId, final String fileName,
            final String mime, final byte[] data, final String description) throws Exception {
        c.require("DOC_WRITE");
        if (!entityType.matches("POLICY|CLAIM|CUSTOMER")) {
            throw BizException.invalid("Entity type must be POLICY, CLAIM or CUSTOMER");
        }
        if (data == null || data.length == 0) {
            throw BizException.invalid("File is empty");
        }
        int max = Cfg.getInt("docs.max_bytes", 2097152);
        if (data.length > max) {
            throw BizException.invalid("File exceeds the " + max + " byte limit");
        }
        final String clean = safeName(fileName);
        String ext = clean.substring(clean.lastIndexOf('.') + 1).toLowerCase();
        boolean okExt = false;
        for (int i = 0; i < ALLOWED_EXT.length; i++) {
            okExt |= ALLOWED_EXT[i].equals(ext);
        }
        if (!okExt || clean.indexOf('.') < 0) {
            throw BizException.invalid("File type not allowed (pdf, txt, png, jpg, csv)");
        }
        final String stored = UUID.randomUUID().toString().replace("-", "") + "." + ext;
        final File f = new File(docDir(), stored);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                String table = entityType.equals("POLICY") ? "policy" : entityType.equals("CLAIM") ? "claim" : "customer";
                if (Db.count("SELECT COUNT(*) FROM " + table + " WHERE " + table + "_id = ?", entityId) == 0) {
                    throw BizException.notFound(entityType);
                }
                long id = Db.insert("INSERT INTO document(entity_type, entity_id, file_name, mime, size_bytes, stored_name, description, uploaded_by) VALUES (?,?,?,?,?,?,?,?)",
                        entityType, entityId, clean, mime == null ? "application/octet-stream" : PolicySvc.cut(mime, 60), data.length, stored, description, c.user);
                try {
                    OutputStream os = new FileOutputStream(f);
                    try {
                        os.write(data);
                    } finally {
                        os.close();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException("Could not store document: " + e.getMessage());
                }
                Audit.log(c.user, "DOC_UPLOAD", entityType, entityId, "OK", clean);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("doc_id", id);
                return out;
            }
        });
    }

    /** Strips any path, keeps a conservative character set. */
    public static String safeName(String n) {
        if (n == null) {
            throw BizException.invalid("File name is required");
        }
        int i = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        String base = n.substring(i + 1).replaceAll("[^A-Za-z0-9._ -]", "_");
        if (base.length() == 0 || base.startsWith(".")) {
            throw BizException.invalid("Invalid file name");
        }
        return base.length() > 100 ? base.substring(base.length() - 100) : base;
    }

    public static List<Map<String, Object>> documents(Ctx c, Params p) throws Exception {
        c.require("DOC_READ");
        return Db.query("SELECT doc_id, entity_type, entity_id, file_name, mime, size_bytes, description, uploaded_by, ts FROM document WHERE entity_type = ? AND entity_id = ? ORDER BY doc_id DESC",
                p.req("entityType", "Entity type", 12), p.lng("entityId", "Entity id"));
    }

    /** Returns [fileName, mime, stored File] after checking access. */
    public static Object[] openDocument(Ctx c, long id) throws Exception {
        c.require("DOC_READ");
        Map<String, Object> d = Db.queryOne("SELECT * FROM document WHERE doc_id = ?", id);
        if (d == null) {
            throw BizException.notFound("Document");
        }
        File f = new File(docDir(), (String) d.get("stored_name"));
        if (!f.isFile()) {
            throw BizException.notFound("Document file");
        }
        return new Object[] {d.get("file_name"), d.get("mime"), f};
    }

    // ---- correspondence ----

    public static List<Map<String, Object>> templates(Ctx c) throws Exception {
        c.require("DOC_READ");
        return Db.query("SELECT * FROM doc_template ORDER BY tmpl_code");
    }

    /** Merges {{field}} tokens from the entity; unknown tokens are rejected rather than printed. */
    public static Map<String, Object> generateLetter(final Ctx c, final Params p) throws Exception {
        c.require("DOC_WRITE");
        final String code = p.req("template", "Template", 20);
        final long pid = p.lng("policyId", "Policy");
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                Map<String, Object> t = Db.queryOne("SELECT * FROM doc_template WHERE tmpl_code = ?", code);
                if (t == null) {
                    throw BizException.notFound("Template");
                }
                Map<String, Object> pol = Db.queryOne("SELECT p.*, c.first_name, c.last_name, c.addr1, c.city, c.state, c.zip FROM policy p JOIN customer c ON c.customer_id = p.customer_id WHERE p.policy_id = ?", pid);
                if (pol == null) {
                    throw BizException.notFound("Policy");
                }
                Map<String, String> vals = new LinkedHashMap<String, String>();
                vals.put("name", pol.get("first_name") + " " + pol.get("last_name"));
                vals.put("policyNo", String.valueOf(pol.get("policy_no")));
                vals.put("effDate", String.valueOf(pol.get("eff_date")));
                vals.put("expDate", String.valueOf(pol.get("exp_date")));
                vals.put("premium", String.valueOf(pol.get("total_premium")));
                vals.put("today", Dates.fmt(new java.util.Date()));
                vals.put("cancelDate", String.valueOf(pol.get("cancel_date")));
                String subject = merge((String) t.get("subject"), vals);
                String body = merge((String) t.get("body"), vals);
                long id = Db.insert("INSERT INTO correspondence(entity_type, entity_id, tmpl_code, subject, body, created_by) VALUES ('POLICY',?,?,?,?,?)", pid, code, subject, body, c.user);
                Audit.log(c.user, "LETTER", "POLICY", pid, "OK", code);
                Map<String, Object> out = new LinkedHashMap<String, Object>();
                out.put("corr_id", id);
                out.put("subject", subject);
                out.put("body", body);
                return out;
            }
        });
    }

    static String merge(String text, Map<String, String> vals) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (true) {
            int s = text.indexOf("{{", i);
            if (s < 0) {
                sb.append(text.substring(i));
                break;
            }
            int e = text.indexOf("}}", s);
            if (e < 0) {
                throw BizException.invalid("Template has an unclosed {{ token");
            }
            sb.append(text, i, s);
            String key = text.substring(s + 2, e).trim();
            if (!vals.containsKey(key)) {
                throw BizException.invalid("Template uses unknown field {{" + key + "}}");
            }
            sb.append(vals.get(key));
            i = e + 2;
        }
        return sb.toString();
    }

    public static List<Map<String, Object>> letters(Ctx c, Params p) throws Exception {
        c.require("DOC_READ");
        return Db.query("SELECT corr_id, tmpl_code, subject, body, created_by, ts FROM correspondence WHERE entity_type = 'POLICY' AND entity_id = ? ORDER BY corr_id DESC", p.lng("policyId", "Policy"));
    }

    public static Map<String, Object> saveTemplate(final Ctx c, final Params p) throws Exception {
        c.require("DOC_ADMIN");
        final String code = p.req("code", "Code", 20).toUpperCase();
        final String name = p.req("name", "Name", 80);
        final String subj = p.req("subject", "Subject", 120);
        final String body = p.req("body", "Body", 2000);
        merge(subj, sampleVals());
        merge(body, sampleVals());
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.update("UPDATE doc_template SET name = ?, subject = ?, body = ? WHERE tmpl_code = ?", name, subj, body, code) == 0) {
                    Db.update("INSERT INTO doc_template(tmpl_code, name, subject, body) VALUES (?,?,?,?)", code, name, subj, body);
                }
                Audit.log(c.user, "TEMPLATE_SAVE", "TEMPLATE", code, "OK", name);
                return new LinkedHashMap<String, Object>();
            }
        });
    }

    private static Map<String, String> sampleVals() {
        Map<String, String> m = new LinkedHashMap<String, String>();
        for (String k : new String[] {"name", "policyNo", "effDate", "expDate", "premium", "today", "cancelDate"}) {
            m.put(k, "x");
        }
        return m;
    }
}
