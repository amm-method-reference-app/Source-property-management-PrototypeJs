package com.pmui.svc;

import com.pmui.sec.Ctx;
import com.pmui.util.Audit;
import com.pmui.util.BizException;
import com.pmui.util.Db;
import com.pmui.util.Params;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Customers and their insured properties. */
public final class CustomerSvc {
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern PHONE = Pattern.compile("^[0-9()+\\-. ]{7,20}$");
    private static final Pattern ZIP = Pattern.compile("^[0-9]{5}(-[0-9]{4})?$");

    private CustomerSvc() {
    }

    public static List<Map<String, Object>> search(Ctx c, Params p) throws Exception {
        c.require("CUST_READ");
        StringBuilder sql = new StringBuilder("SELECT customer_id, cust_no, first_name, last_name, email, phone, city, state, zip, status,"
                + " (SELECT COUNT(*) FROM policy p WHERE p.customer_id = customer.customer_id) AS policies FROM customer WHERE 1=1");
        List<Object> a = new ArrayList<Object>();
        if (p.str("lastName") != null) {
            sql.append(" AND UPPER(last_name) LIKE ?");
            a.add(like(p.str("lastName")));
        }
        if (p.str("firstName") != null) {
            sql.append(" AND UPPER(first_name) LIKE ?");
            a.add(like(p.str("firstName")));
        }
        if (p.str("custNo") != null) {
            sql.append(" AND cust_no = ?");
            a.add(p.str("custNo"));
        }
        if (p.str("zip") != null) {
            sql.append(" AND zip LIKE ?");
            a.add(p.str("zip") + "%");
        }
        if (p.str("email") != null) {
            sql.append(" AND UPPER(email) LIKE ?");
            a.add(like(p.str("email")));
        }
        sql.append(" ORDER BY last_name, first_name LIMIT ").append(p.limit(Cfg_max()));
        return Db.query(sql.toString(), a.toArray());
    }

    private static int Cfg_max() {
        return com.pmui.util.Cfg.getInt("search.max_rows", 200);
    }

    static String like(String s) {
        return "%" + s.toUpperCase().replace("%", "").replace("_", "") + "%";
    }

    public static Map<String, Object> get(Ctx c, Params p) throws Exception {
        c.require("CUST_READ");
        Map<String, Object> cust = Db.queryOne("SELECT * FROM customer WHERE customer_id = ?", p.lng("id", "Customer id"));
        if (cust == null) {
            throw BizException.notFound("Customer");
        }
        Object id = cust.get("customer_id");
        Map<String, Object> out = new LinkedHashMap<String, Object>(cust);
        out.put("properties", Db.query("SELECT * FROM property WHERE customer_id = ? ORDER BY property_id", id));
        out.put("policies", Db.query("SELECT policy_id, policy_no, policy_type, status, eff_date, exp_date, total_premium FROM policy WHERE customer_id = ? ORDER BY policy_id DESC", id));
        out.put("claims", Db.query("SELECT cl.claim_id, cl.claim_no, cl.loss_type, cl.status, cl.loss_date, cl.total_paid FROM claim cl JOIN policy p ON p.policy_id = cl.policy_id WHERE p.customer_id = ? ORDER BY cl.claim_id DESC", id));
        out.put("history", Db.query("SELECT ts, action, outcome, username, detail FROM audit_log WHERE entity = 'CUSTOMER' AND entity_id = ? ORDER BY audit_id DESC LIMIT 20", String.valueOf(id)));
        return out;
    }

    /** Validates and normalizes customer fields; throws a VALIDATION error naming the first problem. */
    static Object[] validate(Params p) {
        String first = p.req("firstName", "First name", 40);
        String last = p.req("lastName", "Last name", 40);
        String email = p.opt("email", "Email", 120);
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw BizException.invalid("Email address is not valid");
        }
        String phone = p.opt("phone", "Phone", 20);
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw BizException.invalid("Phone number is not valid");
        }
        String zip = p.opt("zip", "ZIP", 10);
        if (zip != null && !ZIP.matcher(zip).matches()) {
            throw BizException.invalid("ZIP must be 5 digits or ZIP+4");
        }
        String state = p.opt("state", "State", 2);
        if (state != null && !state.matches("[A-Za-z]{2}")) {
            throw BizException.invalid("State must be a 2-letter code");
        }
        java.sql.Date dob = p.dateOpt("dob");
        if (dob != null) {
            if (dob.after(com.pmui.util.Dates.today())) {
                throw BizException.invalid("Date of birth cannot be in the future");
            }
            if (dob.before(com.pmui.util.Dates.parse("1900-01-01"))) {
                throw BizException.invalid("Date of birth is implausible");
            }
        }
        return new Object[] {first, last, dob, email, phone, p.opt("addr1", "Address", 80), p.opt("city", "City", 40),
            state == null ? null : state.toUpperCase(), zip};
    }

    public static Map<String, Object> create(final Ctx c, final Params p) throws Exception {
        c.require("CUST_WRITE");
        final Object[] v = validate(p);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (!p.bool("force")) {
                    List<Map<String, Object>> dups = Db.query(
                            "SELECT cust_no, first_name, last_name, zip FROM customer WHERE UPPER(last_name) = ? AND UPPER(first_name) = ? AND (zip = ? OR dob = ?)",
                            ((String) v[1]).toUpperCase(), ((String) v[0]).toUpperCase(), v[8], v[2]);
                    if (!dups.isEmpty()) {
                        throw BizException.conflict("Possible duplicate of customer " + dups.get(0).get("cust_no")
                                + " (same name and ZIP/birth date). Resubmit with force=true to create anyway.");
                    }
                }
                String no = "C" + Db.nextVal("seq_cust_no");
                long id = Db.insert("INSERT INTO customer(cust_no, first_name, last_name, dob, email, phone, addr1, city, state, zip, created_by) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                        no, v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], c.user);
                Audit.log(c.user, "CUST_CREATE", "CUSTOMER", id, "OK", no);
                Map<String, Object> r = new LinkedHashMap<String, Object>();
                r.put("customer_id", id);
                r.put("cust_no", no);
                return r;
            }
        });
    }

    public static Map<String, Object> update(final Ctx c, final Params p) throws Exception {
        c.require("CUST_WRITE");
        final long id = p.lng("id", "Customer id");
        final Object[] v = validate(p);
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                int n = Db.update("UPDATE customer SET first_name=?, last_name=?, dob=?, email=?, phone=?, addr1=?, city=?, state=?, zip=? WHERE customer_id=?",
                        v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], id);
                if (n == 0) {
                    throw BizException.notFound("Customer");
                }
                String st = p.str("status");
                if (st != null) {
                    if (!"ACTIVE".equals(st) && !"INACTIVE".equals(st)) {
                        throw BizException.invalid("Status must be ACTIVE or INACTIVE");
                    }
                    Db.update("UPDATE customer SET status = ? WHERE customer_id = ?", st, id);
                }
                Audit.log(c.user, "CUST_UPDATE", "CUSTOMER", id, "OK", null);
                Map<String, Object> r = new LinkedHashMap<String, Object>();
                r.put("customer_id", id);
                return r;
            }
        });
    }

    // ---- properties ----

    public static Map<String, Object> addProperty(final Ctx c, final Params p) throws Exception {
        c.require("CUST_WRITE");
        final long cid = p.lng("customerId", "Customer");
        final String addr = p.req("addr1", "Address", 80);
        final String city = p.req("city", "City", 40);
        final String state = p.req("state", "State", 2).toUpperCase();
        final String zip = p.req("zip", "ZIP", 10);
        if (!ZIP.matcher(zip).matches()) {
            throw BizException.invalid("ZIP must be 5 digits or ZIP+4");
        }
        final int yb = p.intg("yearBuilt", "Year built", 1800, 2100);
        final int sq = p.intg("sqFt", "Square feet", 200, 100000);
        final java.math.BigDecimal value = p.positiveMoney("dwellingValue", "Dwelling value");
        final String cons = p.req("construction", "Construction", 20);
        final String roof = p.req("roofType", "Roof type", 20);
        final int pc = p.intg("protectionClass", "Protection class", 1, 10);
        final String type = p.str("propType", "SINGLE_FAMILY");
        final String flood = p.str("floodZone", "X");
        final int stories = p.str("stories") == null ? 1 : p.intg("stories", "Stories", 1, 10);
        if (yb > java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1) {
            throw BizException.invalid("Year built cannot be in the future");
        }
        return Db.tx(new Db.Unit<Map<String, Object>>() {
            public Map<String, Object> run() throws Exception {
                if (Db.count("SELECT COUNT(*) FROM customer WHERE customer_id = ?", cid) == 0) {
                    throw BizException.notFound("Customer");
                }
                long id = Db.insert("INSERT INTO property(customer_id, addr1, city, state, zip, prop_type, year_built, sq_ft, construction, roof_type, protection_class, stories, dwelling_value, flood_zone, alarm) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        cid, addr, city, state, zip, type, yb, sq, cons, roof, pc, stories, value, flood, p.bool("alarm"));
                Audit.log(c.user, "PROP_CREATE", "PROPERTY", id, "OK", addr);
                Map<String, Object> r = new LinkedHashMap<String, Object>();
                r.put("property_id", id);
                return r;
            }
        });
    }

    public static List<Map<String, Object>> propertiesOf(Ctx c, Params p) throws Exception {
        c.require("CUST_READ");
        return Db.query("SELECT * FROM property WHERE customer_id = ? ORDER BY property_id", p.lng("customerId", "Customer"));
    }

    public static Map<String, Object> propertyHistory(Ctx c, Params p) throws Exception {
        c.require("CUST_READ");
        long id = p.lng("id", "Property id");
        Map<String, Object> out = new LinkedHashMap<String, Object>();
        Map<String, Object> prop = Db.queryOne("SELECT * FROM property WHERE property_id = ?", id);
        if (prop == null) {
            throw BizException.notFound("Property");
        }
        out.put("property", prop);
        out.put("policies", Db.query("SELECT policy_id, policy_no, policy_type, status, eff_date, exp_date FROM policy WHERE property_id = ? ORDER BY policy_id DESC", id));
        out.put("claims", Db.query("SELECT cl.claim_no, cl.loss_type, cl.loss_date, cl.status, cl.total_paid FROM claim cl JOIN policy p ON p.policy_id = cl.policy_id WHERE p.property_id = ? ORDER BY cl.loss_date DESC", id));
        return out;
    }
}
