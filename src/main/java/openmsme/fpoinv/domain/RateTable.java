package openmsme.fpoinv.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import openmsme.fpoinv.domain.Model.Pack;
import openmsme.fpoinv.domain.Model.RateRow;

/**
 * Picks the rate for a lot from the owner's rate table by HSN, the pre-packaged-and-labelled answer and the
 * date of supply. A miss is reported as a miss: it never falls back to nil, because a missing rate read as
 * "exempt" is an under-taxed invoice.
 */
public final class RateTable {

    private RateTable() {
    }

    /** The GST rates the tool accepts, in hundredths of a percent. */
    public static final List<Integer> RATES = List.of(0, 25, 150, 300, 500, 1200, 1800, 2800, 4000);

    /** From this date 12% and 28% went for most goods (rate rationalisation, Notification 9/2025-CT(Rate)). */
    public static final LocalDate RATIONALISATION = LocalDate.of(2025, 9, 22);

    /** The row that applies, or the reason none can be used. */
    public record Match(RateRow row, String error) {
    }

    public static Match match(List<RateRow> rows, String hsn, boolean ppl, LocalDate date) {
        List<RateRow> best = new ArrayList<>();
        int bestLen = -1;
        boolean bestSpecific = false;
        List<String> near = new ArrayList<>();
        for (RateRow r : rows) {
            if (!hsn.startsWith(r.hsn())) {
                continue;
            }
            if (!r.pack().covers(ppl) || !r.inForce(date)) {
                near.add(r.id());
                continue;
            }
            int len = r.hsn().length();
            boolean specific = r.pack() != Pack.ANY;
            if (len > bestLen || (len == bestLen && specific && !bestSpecific)) {
                best.clear();
                bestLen = len;
                bestSpecific = specific;
            }
            if (len == bestLen && specific == bestSpecific) {
                best.add(r);
            }
        }
        String what = "HSN " + hsn + " (" + (ppl ? "pre-packaged and labelled" : "not pre-packaged and labelled")
                + ") on " + date;
        if (best.isEmpty()) {
            return new Match(null, "Not in this tool's rate table: no row covers " + what + "."
                    + (near.isEmpty() ? "" : " Rows " + String.join(", ", near)
                            + " have this HSN but another pack test or dates.")
                    + " Add the rate from the notification under Rates. The tool will not assume it is exempt.");
        }
        if (best.size() > 1) {
            List<String> ids = best.stream().map(RateRow::id).toList();
            return new Match(null, "Rows " + String.join(" and ", ids) + " both cover " + what
                    + ". End-date or delete one so only one rate applies.");
        }
        return new Match(best.get(0), null);
    }

    /** Checks a row as typed; throws with the reason. */
    public static void validate(RateRow r) {
        if (!r.hsn().matches("[0-9]{2,8}")) {
            throw new IllegalArgumentException("HSN of a rate row must be 2 to 8 digits (a chapter, heading or tariff item), not '" + r.hsn() + "'");
        }
        if (!RATES.contains(r.rateBp())) {
            throw new IllegalArgumentException("rate must be one of the GST rates 0, 0.25, 1.5, 3, 5, 12, 18, 28 or 40%");
        }
        if (r.to() != null && r.to().isBefore(r.from())) {
            throw new IllegalArgumentException("the row ends before it starts");
        }
        if (r.description().isBlank()) {
            throw new IllegalArgumentException("describe the goods the row covers, as the notification does");
        }
        boolean oldSlab = r.rateBp() == 1200 || r.rateBp() == 2800;
        boolean afterRationalisation = r.to() == null || !r.to().isBefore(RATIONALISATION);
        if (oldSlab && afterRationalisation && r.notification().isBlank()) {
            throw new IllegalArgumentException("12% and 28% went for most goods from 22 September 2025. A row at that rate in force from then needs the notification that lists this HSN at it");
        }
    }

    /** True for a 12% or 28% row in force on or after 22 September 2025: shown as a warning beside it. */
    public static boolean oldSlabAfterRationalisation(RateRow r) {
        return (r.rateBp() == 1200 || r.rateBp() == 2800) && (r.to() == null || !r.to().isBefore(RATIONALISATION));
    }

    private static final String WB = "West Bengal Commercial Taxes, Consolidated GST rate chart of goods w.e.f. 22.09.2025, as amended up to 31.03.2026 (compiled 16.04.2026); serial numbers as printed there";

    /**
     * Starter rows the owner may load, each copied from one named official compilation with its serial
     * number. Loaded unconfirmed: the owner checks each against the notification before it can be used.
     */
    public static List<RateRow> starters() {
        LocalDate from = RATIONALISATION;
        String ex = "Notification 10/2025-Central Tax (Rate)";
        String tx = "Notification 9/2025-Central Tax (Rate), Schedule I";
        Object[][] rows = {
            {"1001", "Wheat and meslin", "62", "43"},
            {"1005", "Maize (corn)", "66", "47"},
            {"1006", "Rice", "67", "48"},
            {"1008", "Buckwheat, millet and canary seed; other cereals such as jowar, bajra, ragi", "69", "50"},
            {"1101", "Wheat or meslin flour", "70", "51"},
            {"0713", "Dried leguminous vegetables (pulses), shelled, whether or not skinned or split", "39", "20"},
            {"0409", "Natural honey", "19", "10"},
        };
        List<RateRow> out = new ArrayList<>();
        for (Object[] r : rows) {
            out.add(new RateRow("", (String) r[0], r[1] + ", other than pre-packaged and labelled", Pack.NOT_PPL, 0,
                    from, null, ex, (String) r[2], WB, null));
            out.add(new RateRow("", (String) r[0], r[1] + ", pre-packaged and labelled", Pack.PPL, 500,
                    from, null, tx, (String) r[3], WB, null));
        }
        // Seed for sowing (1209) is left out on purpose: the same heading holds tamarind seed for other uses at 5%,
        // and an HSN prefix cannot tell the two apart.
        return out;
    }
}
