package openmsme.fpoinv.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Risk 5: arithmetic. Integer paise, half-up rounding, refused rather than silently rounded input. */
class MoneyTest {

    @Test
    void parsesRupeesExactlyAndRefusesFractionsOfAPaisa() {
        assertEquals(12345650, Money.parseRupees("1,23,456.50", "x"));
        assertEquals(235000, Money.parseRupees("2350", "x"));
        assertEquals(235050, Money.parseRupees("2350.500", "x"));
        assertThrows(IllegalArgumentException.class, () -> Money.parseRupees("2350.505", "x"));
        assertThrows(IllegalArgumentException.class, () -> Money.parseRupees("-5", "x"));
        assertThrows(IllegalArgumentException.class, () -> Money.parseRupees("", "x"));
        assertThrows(IllegalArgumentException.class, () -> Money.parseRupees("12a", "x"));
    }

    @Test
    void quantitiesToThousandths() {
        assertEquals(12500, Money.parseQty("12.5", "q"));
        assertEquals("12.5", Money.qty(12500));
        assertEquals("40", Money.qty(40000));
        assertThrows(IllegalArgumentException.class, () -> Money.parseQty("1.2345", "q"));
    }

    @Test
    void indianGrouping() {
        assertEquals("1,23,45,678.90", Money.inr(1234567890));
        assertEquals("999.00", Money.inr(99900));
        assertEquals("1,000.00", Money.inr(100000));
        assertEquals("0.05", Money.inr(5));
    }

    @Test
    void lineValueRoundsHalfUpOnce() {
        // 12.345 quintal at Rs 2,350.55 = 29,017.53975 -> 29,017.54
        assertEquals(2901754, Money.lineValue(12345, 235055));
        // 0.5 paisa goes up: 0.001 x Rs 5.00 = 0.5 paisa -> 1 paisa
        assertEquals(1, Money.lineValue(1, 500));
    }

    @Test
    void cgstAndSgstAreRoundedSeparately() {
        // Rs 10.01 at 5%: IGST 50.05 paise -> 50; each half 25.025 -> 25, so CGST + SGST = 50
        assertEquals(50, Money.tax(1001, 500, 1));
        assertEquals(25, Money.tax(1001, 500, 2));
        // Rs 10.10 at 5%: IGST 50.5 -> 51; each half 25.25 -> 25, so CGST + SGST = 50, one paisa under IGST
        assertEquals(51, Money.tax(1010, 500, 1));
        assertEquals(25, Money.tax(1010, 500, 2));
        // 0.25%: Rs 1,000 -> Rs 2.50, each half Rs 1.25
        assertEquals(250, Money.tax(100000, 25, 1));
        assertEquals(125, Money.tax(100000, 25, 2));
    }

    @Test
    void gstinCheckCharacterCatchesATypo() {
        String g = Fixtures.FPO;
        assertTrue(Gstin.checksumOk(g));
        String typo = g.substring(0, 5) + (g.charAt(5) == 'A' ? 'B' : 'A') + g.substring(6);
        assertFalse(Gstin.checksumOk(typo));
        assertThrows(IllegalArgumentException.class, () -> Gstin.state(typo));
        assertEquals(29, Gstin.state(" " + g.toLowerCase().substring(0, 2) + " " + g.substring(2) + " "));
        assertThrows(IllegalArgumentException.class, () -> Gstin.state(Fixtures.gstin("25AAFCK1234M1Z")));
    }
}
