package openmsme.fpoinv.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Money is whole paise in a {@code long}; quantities are thousandths of the
 * lot's unit in a {@code long}. No binary float ever touches either. Every
 * rounding is half up (0.5 paisa goes up), done once per line and per tax head.
 */
public final class Money {

    private Money() {
    }

    /** Rupees as typed ("1,23,456.50", "2350") to paise. More than two decimals is refused, not rounded. */
    public static long parseRupees(String raw, String what) {
        BigDecimal v = decimal(raw, what);
        if (v.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException(what + " has more than two decimals (paise): " + raw);
        }
        return v.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    /** A quantity as typed to thousandths. More than three decimals is refused. */
    public static long parseQty(String raw, String what) {
        BigDecimal v = decimal(raw, what);
        if (v.stripTrailingZeros().scale() > 3) {
            throw new IllegalArgumentException(what + " has more than three decimals: " + raw);
        }
        return v.movePointRight(3).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    private static BigDecimal decimal(String raw, String what) {
        String s = raw == null ? "" : raw.trim().replace(",", "").replace("₹", "").trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException(what + " is empty");
        }
        BigDecimal v;
        try {
            v = new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " is not a number: " + raw);
        }
        if (v.signum() < 0) {
            throw new IllegalArgumentException(what + " cannot be negative: " + raw);
        }
        if (v.compareTo(new BigDecimal("1e13")) > 0) {
            throw new IllegalArgumentException(what + " is too large: " + raw);
        }
        return v;
    }

    /** Paise as a plain decimal with two places, the form the IRP file uses. */
    public static BigDecimal decimal(long paise) {
        return BigDecimal.valueOf(paise, 2);
    }

    /** Paise as "1,23,456.50" in the Indian grouping. */
    public static String inr(long paise) {
        String sign = paise < 0 ? "-" : "";
        long a = Math.abs(paise);
        String whole = Long.toString(a / 100);
        String frac = String.format("%02d", a % 100);
        StringBuilder b = new StringBuilder();
        int n = whole.length();
        if (n <= 3) {
            b.append(whole);
        } else {
            String head = whole.substring(0, n - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) {
                    b.append(',');
                }
                b.append(head.charAt(i));
            }
            b.append(',').append(whole.substring(n - 3));
        }
        return sign + b + "." + frac;
    }

    /** Thousandths as a decimal without trailing zeros: 12500 is "12.5". */
    public static String qty(long milli) {
        BigDecimal v = BigDecimal.valueOf(milli, 3).stripTrailingZeros();
        return v.scale() < 0 ? v.setScale(0).toPlainString() : v.toPlainString();
    }

    /** Taxable value of a line: quantity × price per unit, rounded half up to the paisa. */
    public static long lineValue(long qtyMilli, long pricePaise) {
        return BigDecimal.valueOf(qtyMilli).multiply(BigDecimal.valueOf(pricePaise))
                .divide(BigDecimal.valueOf(1000), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /** Price per unit of a credited value over a quantity in thousandths, half up; 0 when no quantity. */
    public static long unitPrice(long taxablePaise, long qtyMilli) {
        if (qtyMilli <= 0) {
            return 0;
        }
        return BigDecimal.valueOf(taxablePaise).multiply(BigDecimal.valueOf(1000))
                .divide(BigDecimal.valueOf(qtyMilli), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * Tax on a taxable value at {@code rateBp} hundredths of a percent, divided
     * by {@code parts} (1 for IGST, 2 for each of CGST and SGST), rounded half up.
     */
    public static long tax(long taxablePaise, int rateBp, int parts) {
        return BigDecimal.valueOf(taxablePaise).multiply(BigDecimal.valueOf(rateBp))
                .divide(BigDecimal.valueOf(10000L * parts), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /** A rate in hundredths of a percent as "5", "0.25", "18". */
    public static String rate(int bp) {
        BigDecimal v = BigDecimal.valueOf(bp, 2).stripTrailingZeros();
        return v.scale() < 0 ? v.setScale(0).toPlainString() : v.toPlainString();
    }
}
