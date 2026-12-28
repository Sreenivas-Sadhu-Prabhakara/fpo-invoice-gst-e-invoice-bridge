package openmsme.fpoinv.domain;

import java.util.Map;
import java.util.TreeMap;

/** GSTIN shape, state code and check character; GST state codes; PIN shape. */
public final class Gstin {

    private Gstin() {
    }

    private static final String CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    /** Upper-cases and drops spaces, hyphens and dots, so "29 abcde..." and "29ABCDE..." are one GSTIN. */
    public static String normalise(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase().replaceAll("[\\s.-]", "");
    }

    /** True when the fifteenth character is the mod-36 check character of the first fourteen. */
    public static boolean checksumOk(String g) {
        if (g.length() != 15) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int v = CHARS.indexOf(g.charAt(i));
            if (v < 0) {
                return false;
            }
            int p = v * (i % 2 == 1 ? 2 : 1);
            sum += p / 36 + p % 36;
        }
        return g.charAt(14) == CHARS.charAt((36 - sum % 36) % 36);
    }

    /** Validates a GSTIN and returns its state code; the message says what is wrong. */
    public static int state(String raw) {
        String g = normalise(raw);
        if (g.length() != 15) {
            throw new IllegalArgumentException("GSTIN " + raw + " is not 15 characters");
        }
        if (!Character.isDigit(g.charAt(0)) || !Character.isDigit(g.charAt(1))) {
            throw new IllegalArgumentException("GSTIN " + raw + " does not start with a two-digit state code");
        }
        int st = Integer.parseInt(g.substring(0, 2));
        if (!STATES.containsKey(st) || st == 99) {
            throw new IllegalArgumentException("GSTIN " + raw + " starts with " + g.substring(0, 2) + ", which is not a state code");
        }
        if (!checksumOk(g)) {
            throw new IllegalArgumentException("GSTIN " + raw + " fails its check character: a character is mistyped");
        }
        return st;
    }

    public static boolean validPin(String pin) {
        return pin != null && pin.trim().matches("[1-9][0-9]{5}");
    }

    /** GST state codes. */
    public static final Map<Integer, String> STATES = new TreeMap<>(Map.ofEntries(
            Map.entry(1, "Jammu and Kashmir"), Map.entry(2, "Himachal Pradesh"), Map.entry(3, "Punjab"),
            Map.entry(4, "Chandigarh"), Map.entry(5, "Uttarakhand"), Map.entry(6, "Haryana"), Map.entry(7, "Delhi"),
            Map.entry(8, "Rajasthan"), Map.entry(9, "Uttar Pradesh"), Map.entry(10, "Bihar"), Map.entry(11, "Sikkim"),
            Map.entry(12, "Arunachal Pradesh"), Map.entry(13, "Nagaland"), Map.entry(14, "Manipur"),
            Map.entry(15, "Mizoram"), Map.entry(16, "Tripura"), Map.entry(17, "Meghalaya"), Map.entry(18, "Assam"),
            Map.entry(19, "West Bengal"), Map.entry(20, "Jharkhand"), Map.entry(21, "Odisha"),
            Map.entry(22, "Chhattisgarh"), Map.entry(23, "Madhya Pradesh"), Map.entry(24, "Gujarat"),
            Map.entry(26, "Dadra and Nagar Haveli and Daman and Diu"), Map.entry(27, "Maharashtra"),
            Map.entry(29, "Karnataka"), Map.entry(30, "Goa"), Map.entry(31, "Lakshadweep"), Map.entry(32, "Kerala"),
            Map.entry(33, "Tamil Nadu"), Map.entry(34, "Puducherry"), Map.entry(35, "Andaman and Nicobar Islands"),
            Map.entry(36, "Telangana"), Map.entry(37, "Andhra Pradesh"), Map.entry(38, "Ladakh"),
            Map.entry(97, "Other Territory")));
}
