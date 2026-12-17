package com.pmui.util;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;

/** Date helpers. SimpleDateFormat is not thread-safe, so a new instance is made per call. */
public final class Dates {
    private Dates() {
    }

    public static String fmt(Date d) {
        return new SimpleDateFormat("yyyy-MM-dd").format(d);
    }

    public static String fmtTs(Date d) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(d);
    }

    public static java.sql.Date parse(String s) {
        if (s == null || s.length() != 10) {
            throw BizException.invalid("Date must be yyyy-mm-dd: " + s);
        }
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd");
        f.setLenient(false);
        try {
            return new java.sql.Date(f.parse(s).getTime());
        } catch (ParseException e) {
            throw BizException.invalid("Invalid date: " + s);
        }
    }

    public static java.sql.Date today() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return new java.sql.Date(c.getTimeInMillis());
    }

    public static java.sql.Date addDays(Date d, int days) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.add(Calendar.DAY_OF_MONTH, days);
        return new java.sql.Date(c.getTimeInMillis());
    }

    public static java.sql.Date addMonths(Date d, int months) {
        Calendar c = Calendar.getInstance();
        c.setTime(d);
        c.add(Calendar.MONTH, months);
        return new java.sql.Date(c.getTimeInMillis());
    }

    public static String period(Date d) {
        return new SimpleDateFormat("yyyy-MM").format(d);
    }
}
