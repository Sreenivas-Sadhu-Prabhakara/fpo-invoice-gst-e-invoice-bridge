package openmsme.fpoinv.domain;

import java.time.LocalDate;
import java.util.List;

/** The tool's data: master data (settings, buyers, lots, rate rows) and the document register. */
public final class Model {

    private Model() {
    }

    /** Which goods a rate row covers: any pack, only pre-packaged and labelled, or only goods that are not. */
    public enum Pack {
        ANY("any pack"), PPL("pre-packaged and labelled"), NOT_PPL("not pre-packaged and labelled");

        public final String label;

        Pack(String label) {
            this.label = label;
        }

        public boolean covers(boolean ppl) {
            return this == ANY || (this == PPL) == ppl;
        }

        public static Pack parse(String s) {
            for (Pack p : values()) {
                if (p.name().equals(s)) {
                    return p;
                }
            }
            throw new IllegalArgumentException("pack must be ANY, PPL or NOT_PPL, not '" + s + "'");
        }
    }

    /** Units of quantity the tool offers, as the GST unit quantity codes the IRP file carries. */
    public static final List<String> UNITS = List.of("KGS", "QTL", "TON", "BAG", "LTR", "NOS");

    /** A supplier or a buyer as it goes on the document. gstin is "" for an unregistered buyer. */
    public record Party(String gstin, String legalName, String tradeName, String addr1, String addr2, String loc,
            String pin, int state) {

        public boolean registered() {
            return !gstin.isEmpty();
        }
    }

    public record Buyer(String id, Party party) {
    }

    /**
     * A produce lot. ppl is the owner's answer to "pre-packaged and labelled"; packSize is kg or litre per
     * pack ("0" for loose), kept to catch an answer that contradicts the size.
     */
    public record Lot(String id, String name, String hsn, String unit, long qtyMilli, String packSize, boolean ppl,
            LocalDate date, String notes) {
    }

    /** One line of the owner's rate table: the rate for an HSN prefix, pack test and date range, with its citation. */
    public record RateRow(String id, String hsn, String description, Pack pack, int rateBp, LocalDate from, LocalDate to,
            String notification, String serial, String source, LocalDate confirmedOn) {

        public boolean confirmed() {
            return confirmedOn != null;
        }

        public boolean inForce(LocalDate d) {
            return !d.isBefore(from) && (to == null || !d.isAfter(to));
        }

        public String cite() {
            String s = notification.isBlank() ? "no notification entered" : notification.trim();
            return serial.isBlank() ? s : s + ", Sl. " + serial.trim();
        }
    }

    /** highestTurnover and aato are paise, or null when the owner has not entered them. */
    public record Settings(Party supplier, Long highestTurnover, Long aato, String invPrefix, String bosPrefix,
            String crnPrefix, String irpKeyPem) {

        public static Settings empty() {
            return new Settings(new Party("", "", "", "", "", "", "", 0), null, null, "INV/", "BOS/", "CN/", "");
        }
    }

    /** The statutory figures, editable because they change by notification. Money in paise. */
    public record Params(long eInvoiceThreshold, LocalDate thresholdFrom, long reportingAato, int reportingDays,
            int cancelHours, LocalDate schema12From) {

        public static Params defaults() {
            return new Params(5_00_00_000_00L, LocalDate.of(2023, 8, 1), 10_00_00_000_00L, 30, 24,
                    LocalDate.of(2027, 1, 1));
        }
    }

    /**
     * A line as issued: everything it was worked out from is copied in, so later edits to a lot or a rate
     * row cannot change it. origLine is the original document's line for a credit note, else -1.
     */
    public record Line(String lotId, String description, String hsn, String unit, long qtyMilli, long pricePaise,
            long taxable, int rateBp, String rateRowId, String rateCite, long cgst, long sgst, long igst, int origLine) {

        public long total() {
            return taxable + cgst + sgst + igst;
        }
    }

    /** Something that happened to an issued document. Appended, never changed. */
    public record Event(String type, String at, String irn, String ackNo, String ackDt, String signedQr,
            boolean signatureVerified, String reason, String remark) {
    }

    /**
     * An issued document. docType is INV (tax invoice), BOS (bill of supply) or CRN (credit note).
     * taxable is false for a bill of supply and a credit note against one. events only grows.
     */
    public record Document(int id, String docType, boolean taxable, String number, String fy, LocalDate date,
            String recordedAt, Party supplier, Party buyer, int pos, List<Line> lines, int refId, String refNumber,
            LocalDate refDate, String note, List<Event> events) {

        public long taxableTotal() {
            return lines.stream().mapToLong(Line::taxable).sum();
        }

        public long cgst() {
            return lines.stream().mapToLong(Line::cgst).sum();
        }

        public long sgst() {
            return lines.stream().mapToLong(Line::sgst).sum();
        }

        public long igst() {
            return lines.stream().mapToLong(Line::igst).sum();
        }

        public long total() {
            return lines.stream().mapToLong(Line::total).sum();
        }

        public Event last(String type) {
            Event out = null;
            for (Event e : events) {
                if (e.type().equals(type)) {
                    out = e;
                }
            }
            return out;
        }

        public Event irn() {
            return last("IRN");
        }

        /** Cancelled on the IRP, or voided before it was ever reported. Its number stays used. */
        public boolean dead() {
            return last("CANCEL") != null || last("VOID") != null;
        }

        public String kindLabel() {
            return switch (docType) {
                case "INV" -> "Tax invoice";
                case "BOS" -> "Bill of supply";
                default -> taxable ? "Credit note" : "Credit note (exempt supply)";
            };
        }
    }

    /** A finding on a document being prepared: error blocks issuing, warn and info do not. */
    public record Issue(String level, String text) {
    }

    /** Whether the document needs an IRN: REQUIRED, NOT_REQUIRED or UNKNOWN, always with the rule it came from. */
    public record Applicability(String status, String reason) {
    }
}
