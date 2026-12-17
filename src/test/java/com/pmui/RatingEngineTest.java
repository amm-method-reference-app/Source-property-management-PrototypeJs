package com.pmui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.pmui.svc.BillingSvc;
import com.pmui.svc.PolicySvc;
import com.pmui.svc.RatingEngine;
import com.pmui.util.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class RatingEngineTest {
    private static final RatingEngine.FactorTable ONES = new RatingEngine.FactorTable() {
        public BigDecimal factor(String type, String key) {
            return BigDecimal.ONE;
        }
    };

    private static List<RatingEngine.Line> one(String limit, String ded, String rate) {
        List<RatingEngine.Line> l = new ArrayList<RatingEngine.Line>();
        l.add(new RatingEngine.Line("DWELLING", new BigDecimal(limit), new BigDecimal(ded), new BigDecimal(rate)));
        return l;
    }

    @Test
    public void premiumIsLimitOver1000TimesRate() {
        RatingEngine.Result r = RatingEngine.rate(new RatingEngine.Risk(), one("250000", "1000", "2.1"), ONES, new BigDecimal("25"), new BigDecimal("0.03"), Money.ZERO);
        assertEquals(new BigDecimal("525.00"), r.premium);
        assertEquals(new BigDecimal("15.75"), r.taxes);
        assertEquals(new BigDecimal("565.75"), r.total);
    }

    @Test
    public void minimumPremiumApplies() {
        RatingEngine.Result r = RatingEngine.rate(new RatingEngine.Risk(), one("10000", "1000", "1"), ONES, Money.ZERO, BigDecimal.ZERO, new BigDecimal("300"));
        assertEquals(new BigDecimal("300.00"), r.premium);
    }

    @Test
    public void sixMonthTermHalvesPremium() {
        RatingEngine.Risk risk = new RatingEngine.Risk();
        risk.termMonths = 6;
        RatingEngine.Result r = RatingEngine.rate(risk, one("200000", "1000", "2"), ONES, Money.ZERO, BigDecimal.ZERO, Money.ZERO);
        assertEquals(new BigDecimal("200.00"), r.premium);
    }

    @Test(expected = IllegalArgumentException.class)
    public void negativeLimitRejected() {
        RatingEngine.rate(new RatingEngine.Risk(), one("-1", "0", "1"), ONES, Money.ZERO, BigDecimal.ZERO, Money.ZERO);
    }

    @Test
    public void ageBands() {
        assertEquals("0-10", RatingEngine.ageBand(10));
        assertEquals("11-25", RatingEngine.ageBand(11));
        assertEquals("26-50", RatingEngine.ageBand(50));
        assertEquals("51+", RatingEngine.ageBand(51));
    }

    @Test
    public void unearnedProRata() {
        assertEquals(new BigDecimal("500.00"), RatingEngine.unearned(new BigDecimal("1000.00"), 182, 364));
        assertEquals(new BigDecimal("0.00"), RatingEngine.unearned(new BigDecimal("1000.00"), 400, 365));
    }

    @Test
    public void installmentsSumExactly() {
        List<BigDecimal> parts = BillingSvc.split(new BigDecimal("1000.01"), 3);
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal b : parts) {
            sum = sum.add(b);
        }
        assertEquals(3, parts.size());
        assertEquals(new BigDecimal("1000.01"), sum);
    }

    @Test
    public void policyStatusTransitions() {
        assertTrue(PolicySvc.canTransition("QUOTE", "ACTIVE"));
        assertTrue(PolicySvc.canTransition("CANCELLED", "ACTIVE"));
        assertTrue(!PolicySvc.canTransition("EXPIRED", "ACTIVE"));
        assertTrue(!PolicySvc.canTransition("REFERRED", "ACTIVE"));
        assertTrue(!PolicySvc.canTransition("DECLINED", "QUOTE"));
    }
}
