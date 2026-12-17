package com.pmui.svc;

import com.pmui.util.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure premium calculation (no database access) so it can be unit tested.
 * premium(cov) = limit / 1000 * rate_per_1000 * product(risk factors) * deductible credit
 */
public final class RatingEngine {
    private RatingEngine() {
    }

    /** One coverage line on the worksheet. */
    public static final class Line {
        public final String code;
        public final BigDecimal limit;
        public final BigDecimal deductible;
        public final BigDecimal ratePer1000;
        public BigDecimal premium = Money.ZERO;

        public Line(String code, BigDecimal limit, BigDecimal deductible, BigDecimal ratePer1000) {
            this.code = code;
            this.limit = limit;
            this.deductible = deductible;
            this.ratePer1000 = ratePer1000;
        }
    }

    /** Risk inputs taken from the property and the quote. */
    public static final class Risk {
        public String policyType = "HO3";
        public String construction = "FRAME";
        public String roofType = "ASPHALT";
        public String state = "TX";
        public int protectionClass = 5;
        public int yearBuilt = 2000;
        public int currentYear = 2011;
        public int claimFreeYears;
        public boolean alarm;
        public int termMonths = 12;
    }

    /** Result with factor breakdown for the quote worksheet. */
    public static final class Result {
        public final List<Line> lines = new ArrayList<Line>();
        public final Map<String, BigDecimal> factors = new LinkedHashMap<String, BigDecimal>();
        public BigDecimal premium = Money.ZERO;
        public BigDecimal fees = Money.ZERO;
        public BigDecimal taxes = Money.ZERO;
        public BigDecimal total = Money.ZERO;
    }

    /** Looks up a factor; table key is TYPE.KEY. Missing keys default to 1. */
    public interface FactorTable {
        BigDecimal factor(String type, String key);
    }

    public static String ageBand(int age) {
        if (age <= 10) {
            return "0-10";
        }
        if (age <= 25) {
            return "11-25";
        }
        if (age <= 50) {
            return "26-50";
        }
        return "51+";
    }

    public static String deductibleBand(BigDecimal ded) {
        if (ded.compareTo(new BigDecimal("2500")) >= 0) {
            return "2500+";
        }
        if (ded.compareTo(new BigDecimal("1000")) >= 0) {
            return "1000";
        }
        return "500";
    }

    public static Result rate(Risk r, List<Line> lines, FactorTable t, BigDecimal policyFee, BigDecimal taxRate, BigDecimal minPremium) {
        Result res = new Result();
        BigDecimal f = BigDecimal.ONE;
        f = apply(res, f, "Policy form " + r.policyType, t.factor("FORM", r.policyType));
        f = apply(res, f, "Construction " + r.construction, t.factor("CONSTRUCTION", r.construction));
        f = apply(res, f, "Roof " + r.roofType, t.factor("ROOF", r.roofType));
        f = apply(res, f, "Protection class " + r.protectionClass, t.factor("PROTECTION", String.valueOf(r.protectionClass)));
        String band = ageBand(Math.max(0, r.currentYear - r.yearBuilt));
        f = apply(res, f, "Home age " + band, t.factor("AGE", band));
        f = apply(res, f, "Territory " + r.state, t.factor("TERRITORY", r.state));
        int cfy = Math.min(Math.max(r.claimFreeYears, 0), 5);
        f = apply(res, f, "Claim-free " + cfy + " yrs", t.factor("CLAIM_FREE", String.valueOf(cfy)));
        if (r.alarm) {
            f = apply(res, f, "Alarm credit", t.factor("CREDIT", "ALARM"));
        }
        BigDecimal termF = new BigDecimal(r.termMonths).divide(new BigDecimal("12"), 6, RoundingMode.HALF_UP);
        BigDecimal sum = BigDecimal.ZERO;
        for (Line l : lines) {
            if (l.limit.signum() < 0 || l.deductible.signum() < 0) {
                throw new IllegalArgumentException("Negative limit or deductible on " + l.code);
            }
            BigDecimal dedF = t.factor("DEDUCTIBLE", deductibleBand(l.deductible));
            BigDecimal p = l.limit.divide(new BigDecimal("1000"), 6, RoundingMode.HALF_UP)
                    .multiply(l.ratePer1000).multiply(f).multiply(dedF).multiply(termF);
            l.premium = Money.round(p);
            sum = sum.add(l.premium);
            res.lines.add(l);
        }
        if (sum.compareTo(minPremium) < 0 && !lines.isEmpty()) {
            res.factors.put("Minimum premium applied", minPremium);
            sum = minPremium;
        }
        res.premium = Money.round(sum);
        res.fees = Money.round(policyFee);
        res.taxes = Money.round(res.premium.multiply(taxRate));
        res.total = res.premium.add(res.fees).add(res.taxes);
        return res;
    }

    private static BigDecimal apply(Result res, BigDecimal f, String label, BigDecimal factor) {
        res.factors.put(label, factor);
        return f.multiply(factor);
    }

    /** Pro-rata fraction of a term remaining from 'onDayIndex' (days elapsed) of 'termDays'. */
    public static BigDecimal unearned(BigDecimal premium, long daysElapsed, long termDays) {
        if (termDays <= 0) {
            return Money.ZERO;
        }
        long remaining = Math.max(0, Math.min(termDays, termDays - daysElapsed));
        return Money.round(premium.multiply(new BigDecimal(remaining)).divide(new BigDecimal(termDays), 6, RoundingMode.HALF_UP));
    }
}
