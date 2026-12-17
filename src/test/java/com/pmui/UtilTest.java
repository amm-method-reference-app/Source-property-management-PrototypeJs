package com.pmui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.pmui.sec.PasswordHasher;
import com.pmui.svc.ClaimSvc;
import com.pmui.util.BizException;
import com.pmui.util.Json;
import com.pmui.util.Money;
import com.pmui.util.Params;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.Test;

public class UtilTest {
    @Test
    public void csvEscapesCommasQuotesNewlines() {
        assertEquals("\"a,b\"", Money.csv("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", Money.csv("say \"hi\""));
        assertEquals("\"l1\nl2\"", Money.csv("l1\nl2"));
        assertEquals("", Money.csv(null));
        assertEquals("12.50", Money.csv(new BigDecimal("12.50")));
    }

    @Test
    public void csvNeutralizesFormulas() {
        assertEquals("'=SUM(A1)", Money.csv("=SUM(A1)"));
        assertEquals("'@cmd", Money.csv("@cmd"));
        assertEquals("-5", Money.csv("-5"));
    }

    @Test
    public void moneyParsingRejectsThreeDecimalsAndText() {
        assertEquals(new BigDecimal("10.50"), Params.parseMoney("10.5", "x"));
        assertEquals(new BigDecimal("1234.00"), Params.parseMoney("1,234", "x"));
        try {
            Params.parseMoney("1.234", "Amount");
            fail();
        } catch (BizException e) {
            assertEquals("VALIDATION", e.getCode());
        }
        try {
            Params.parseMoney("abc", "Amount");
            fail();
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("Amount"));
        }
    }

    @Test
    public void positiveMoneyRejectsZeroAndNegative() {
        try {
            Params.of("a", "0.00").positiveMoney("a", "Payment");
            fail();
        } catch (BizException e) {
            assertTrue(e.getMessage().contains("greater than zero"));
        }
        try {
            Params.of("a", "-5").positiveMoney("a", "Payment");
            fail();
        } catch (BizException e) {
            assertEquals("VALIDATION", e.getCode());
        }
    }

    @Test
    public void jsonEscapesMarkupAndControlChars() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("a", "<script>\"x\"\n");
        m.put("n", null);
        m.put("d", new BigDecimal("1.50"));
        assertEquals("{\"a\":\"\\u003cscript\\u003e\\\"x\\\"\\n\",\"n\":null,\"d\":1.50}", Json.write(m));
    }

    @Test
    public void passwordHashUsesStoredSaltAndVerifies() {
        String salt = PasswordHasher.newSalt();
        String h = PasswordHasher.hash("Secret123", salt);
        assertTrue(PasswordHasher.verify("Secret123", salt, h));
        assertFalse(PasswordHasher.verify("secret123", salt, h));
        assertFalse(PasswordHasher.newSalt().equals(salt));
        assertFalse(PasswordHasher.hash("Secret123", PasswordHasher.newSalt()).equals(h));
    }

    @Test
    public void passwordPolicy() {
        assertNotNull(PasswordHasher.policyViolation("short1"));
        assertNotNull(PasswordHasher.policyViolation("allletters"));
        assertNotNull(PasswordHasher.policyViolation("12345678"));
        assertNull(PasswordHasher.policyViolation("Good1234"));
    }

    @Test
    public void claimTransitions() {
        assertTrue(ClaimSvc.canTransition("OPEN", "APPROVED"));
        assertTrue(ClaimSvc.canTransition("CLOSED", "REOPENED"));
        assertFalse(ClaimSvc.canTransition("OPEN", "CLOSED"));
        assertFalse(ClaimSvc.canTransition("DENIED", "APPROVED"));
    }
}
