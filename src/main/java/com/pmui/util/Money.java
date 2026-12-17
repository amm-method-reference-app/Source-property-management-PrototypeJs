package com.pmui.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Central rounding helpers: all money is DECIMAL scale 2, HALF_UP. */
public final class Money {
    public static final BigDecimal ZERO = new BigDecimal("0.00");

    private Money() {
    }

    public static BigDecimal round(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal of(String v) {
        return round(new BigDecimal(v));
    }

    public static BigDecimal nz(Object o) {
        if (o == null) {
            return ZERO;
        }
        return round(o instanceof BigDecimal ? (BigDecimal) o : new BigDecimal(o.toString()));
    }

    /** RFC-4180 style CSV cell; also neutralizes spreadsheet formula injection. */
    public static String csv(Object o) {
        if (o == null) {
            return "";
        }
        String s = o instanceof BigDecimal ? ((BigDecimal) o).toPlainString() : o.toString();
        if (s.length() > 0 && "=+-@".indexOf(s.charAt(0)) >= 0 && !isNumber(s)) {
            s = "'" + s;
        }
        if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            s = "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    private static boolean isNumber(String s) {
        try {
            new BigDecimal(s);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
