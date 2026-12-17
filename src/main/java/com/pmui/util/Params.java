package com.pmui.util;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;

/** Typed access to request parameters with validation errors that are safe to show. */
public final class Params {
    private final Map<String, String> m;

    public Params(Map<String, String> m) {
        this.m = m == null ? new HashMap<String, String>() : m;
    }

    public static Params of(String... kv) {
        Map<String, String> x = new HashMap<String, String>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            x.put(kv[i], kv[i + 1]);
        }
        return new Params(x);
    }

    public Params with(String k, String v) {
        m.put(k, v);
        return this;
    }

    public String str(String k) {
        String v = m.get(k);
        if (v == null) {
            return null;
        }
        v = v.trim();
        return v.length() == 0 ? null : v;
    }

    public String str(String k, String dflt) {
        String v = str(k);
        return v == null ? dflt : v;
    }

    public String req(String k, String label, int maxLen) {
        String v = str(k);
        if (v == null) {
            throw BizException.invalid(label + " is required");
        }
        if (v.length() > maxLen) {
            throw BizException.invalid(label + " must be at most " + maxLen + " characters");
        }
        return v;
    }

    public String opt(String k, String label, int maxLen) {
        String v = str(k);
        if (v != null && v.length() > maxLen) {
            throw BizException.invalid(label + " must be at most " + maxLen + " characters");
        }
        return v;
    }

    public long lng(String k, String label) {
        String v = str(k);
        if (v == null) {
            throw BizException.invalid(label + " is required");
        }
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw BizException.invalid(label + " must be a whole number");
        }
    }

    public Long lngOpt(String k, String label) {
        return str(k) == null ? null : Long.valueOf(lng(k, label));
    }

    public int intg(String k, String label, int min, int max) {
        long v = lng(k, label);
        if (v < min || v > max) {
            throw BizException.invalid(label + " must be between " + min + " and " + max);
        }
        return (int) v;
    }

    public int intOpt(String k, int dflt) {
        String v = str(k);
        if (v == null) {
            return dflt;
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw BizException.invalid(k + " must be a whole number");
        }
    }

    /** Money with at most two decimals, strictly validated (no silent rounding). */
    public BigDecimal money(String k, String label) {
        String v = str(k);
        if (v == null) {
            throw BizException.invalid(label + " is required");
        }
        return parseMoney(v, label);
    }

    public static BigDecimal parseMoney(String v, String label) {
        BigDecimal b;
        try {
            b = new BigDecimal(v.replace(",", ""));
        } catch (NumberFormatException e) {
            throw BizException.invalid(label + " must be a number");
        }
        if (b.scale() > 2) {
            throw BizException.invalid(label + " may have at most 2 decimal places");
        }
        return b.setScale(2, RoundingMode.UNNECESSARY);
    }

    public BigDecimal positiveMoney(String k, String label) {
        BigDecimal b = money(k, label);
        if (b.signum() <= 0) {
            throw BizException.invalid(label + " must be greater than zero");
        }
        return b;
    }

    public BigDecimal nonNegMoney(String k, String label) {
        BigDecimal b = money(k, label);
        if (b.signum() < 0) {
            throw BizException.invalid(label + " cannot be negative");
        }
        return b;
    }

    public java.sql.Date date(String k, String label) {
        String v = str(k);
        if (v == null) {
            throw BizException.invalid(label + " is required");
        }
        return Dates.parse(v);
    }

    public java.sql.Date dateOpt(String k) {
        String v = str(k);
        return v == null ? null : Dates.parse(v);
    }

    public boolean bool(String k) {
        String v = str(k);
        return "true".equalsIgnoreCase(v) || "1".equals(v) || "on".equalsIgnoreCase(v);
    }

    public int limit(int max) {
        int v = intOpt("limit", max);
        return v < 1 ? 1 : (v > max ? max : v);
    }
}
