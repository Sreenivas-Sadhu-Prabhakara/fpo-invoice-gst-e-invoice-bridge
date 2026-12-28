package openmsme.fpoinv.app;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import openmsme.fpoinv.domain.Book;
import openmsme.fpoinv.domain.Model.Buyer;
import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Event;
import openmsme.fpoinv.domain.Model.Line;
import openmsme.fpoinv.domain.Model.Lot;
import openmsme.fpoinv.domain.Model.Pack;
import openmsme.fpoinv.domain.Model.Params;
import openmsme.fpoinv.domain.Model.Party;
import openmsme.fpoinv.domain.Model.RateRow;
import openmsme.fpoinv.domain.Model.Settings;

/** The data file's shape: Book to JSON maps and back. Money is paise and quantity thousandths, as integers. */
final class Codec {

    private Codec() {
    }

    static final int FORMAT = 1;

    static Map<String, Object> book(Book b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", "fpo-invoice-gst-e-invoice-bridge/" + FORMAT);
        m.put("settings", settings(b.settings));
        m.put("params", params(b.params));
        m.put("next", List.of(b.nextBuyer, b.nextLot, b.nextRate));
        m.put("buyers", b.buyers.stream().map(x -> (Object) buyer(x)).toList());
        m.put("lots", b.lots.stream().map(x -> (Object) lot(x)).toList());
        m.put("rates", b.rates.stream().map(x -> (Object) rate(x)).toList());
        m.put("docs", b.docs.stream().map(x -> (Object) doc(x)).toList());
        return m;
    }

    static Book book(Map<String, Object> m) {
        if (!("fpo-invoice-gst-e-invoice-bridge/" + FORMAT).equals(m.get("format"))) {
            throw new IllegalArgumentException("it is not this tool's data file (format " + m.get("format") + ")");
        }
        Book b = new Book();
        b.settings = settings(obj(m, "settings"));
        b.params = params(obj(m, "params"));
        List<Object> next = list(m, "next");
        b.nextBuyer = ((BigDecimal) next.get(0)).intValueExact();
        b.nextLot = ((BigDecimal) next.get(1)).intValueExact();
        b.nextRate = ((BigDecimal) next.get(2)).intValueExact();
        for (Object o : list(m, "buyers")) {
            b.buyers.add(buyer(cast(o)));
        }
        for (Object o : list(m, "lots")) {
            b.lots.add(lot(cast(o)));
        }
        for (Object o : list(m, "rates")) {
            b.rates.add(rate(cast(o)));
        }
        for (Object o : list(m, "docs")) {
            Document d = doc(cast(o));
            if (d.id() != b.docs.size() + 1) {
                throw new IllegalArgumentException("document " + d.id() + " is out of order: the register is damaged");
            }
            b.docs.add(d);
        }
        return b;
    }

    // ---------- pieces

    static Map<String, Object> party(Party p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("gstin", p.gstin());
        m.put("legalName", p.legalName());
        m.put("tradeName", p.tradeName());
        m.put("addr1", p.addr1());
        m.put("addr2", p.addr2());
        m.put("loc", p.loc());
        m.put("pin", p.pin());
        m.put("state", p.state());
        return m;
    }

    static Party party(Map<String, Object> m) {
        return new Party(str(m, "gstin"), str(m, "legalName"), str(m, "tradeName"), str(m, "addr1"), str(m, "addr2"),
                str(m, "loc"), str(m, "pin"), integer(m, "state", 0));
    }

    static Map<String, Object> settings(Settings s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("supplier", party(s.supplier()));
        m.put("highestTurnover", s.highestTurnover());
        m.put("aato", s.aato());
        m.put("invPrefix", s.invPrefix());
        m.put("bosPrefix", s.bosPrefix());
        m.put("crnPrefix", s.crnPrefix());
        m.put("irpKeyPem", s.irpKeyPem());
        return m;
    }

    static Settings settings(Map<String, Object> m) {
        return new Settings(party(obj(m, "supplier")), optLong(m, "highestTurnover"), optLong(m, "aato"),
                str(m, "invPrefix"), str(m, "bosPrefix"), str(m, "crnPrefix"), str(m, "irpKeyPem"));
    }

    static Map<String, Object> params(Params p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("eInvoiceThreshold", p.eInvoiceThreshold());
        m.put("thresholdFrom", p.thresholdFrom().toString());
        m.put("reportingAato", p.reportingAato());
        m.put("reportingDays", p.reportingDays());
        m.put("cancelHours", p.cancelHours());
        m.put("schema12From", p.schema12From().toString());
        return m;
    }

    static Params params(Map<String, Object> m) {
        return new Params(lng(m, "eInvoiceThreshold"), date(m, "thresholdFrom"), lng(m, "reportingAato"),
                integer(m, "reportingDays", 0), integer(m, "cancelHours", 0), date(m, "schema12From"));
    }

    static Map<String, Object> buyer(Buyer b) {
        Map<String, Object> m = party(b.party());
        m.put("id", b.id());
        return m;
    }

    static Buyer buyer(Map<String, Object> m) {
        return new Buyer(str(m, "id"), party(m));
    }

    static Map<String, Object> lot(Lot l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", l.id());
        m.put("name", l.name());
        m.put("hsn", l.hsn());
        m.put("unit", l.unit());
        m.put("qtyMilli", l.qtyMilli());
        m.put("packSize", l.packSize());
        m.put("ppl", l.ppl());
        m.put("date", l.date().toString());
        m.put("notes", l.notes());
        return m;
    }

    static Lot lot(Map<String, Object> m) {
        return new Lot(str(m, "id"), str(m, "name"), str(m, "hsn"), str(m, "unit"), lng(m, "qtyMilli"),
                str(m, "packSize"), bool(m, "ppl"), date(m, "date"), str(m, "notes"));
    }

    static Map<String, Object> rate(RateRow r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.id());
        m.put("hsn", r.hsn());
        m.put("description", r.description());
        m.put("pack", r.pack().name());
        m.put("rateBp", r.rateBp());
        m.put("from", r.from().toString());
        m.put("to", r.to() == null ? "" : r.to().toString());
        m.put("notification", r.notification());
        m.put("serial", r.serial());
        m.put("source", r.source());
        m.put("confirmedOn", r.confirmedOn() == null ? "" : r.confirmedOn().toString());
        return m;
    }

    static RateRow rate(Map<String, Object> m) {
        return new RateRow(str(m, "id"), str(m, "hsn"), str(m, "description"), Pack.parse(str(m, "pack")),
                integer(m, "rateBp", -1), date(m, "from"), optDate(m, "to"), str(m, "notification"), str(m, "serial"),
                str(m, "source"), optDate(m, "confirmedOn"));
    }

    static Map<String, Object> line(Line l) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lotId", l.lotId());
        m.put("description", l.description());
        m.put("hsn", l.hsn());
        m.put("unit", l.unit());
        m.put("qtyMilli", l.qtyMilli());
        m.put("pricePaise", l.pricePaise());
        m.put("taxable", l.taxable());
        m.put("rateBp", l.rateBp());
        m.put("rateRowId", l.rateRowId());
        m.put("rateCite", l.rateCite());
        m.put("cgst", l.cgst());
        m.put("sgst", l.sgst());
        m.put("igst", l.igst());
        m.put("origLine", l.origLine());
        return m;
    }

    static Line line(Map<String, Object> m) {
        return new Line(str(m, "lotId"), str(m, "description"), str(m, "hsn"), str(m, "unit"), lng(m, "qtyMilli"),
                lng(m, "pricePaise"), lng(m, "taxable"), integer(m, "rateBp", 0), str(m, "rateRowId"), str(m, "rateCite"),
                lng(m, "cgst"), lng(m, "sgst"), lng(m, "igst"), integer(m, "origLine", -1));
    }

    static Map<String, Object> event(Event e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", e.type());
        m.put("at", e.at());
        m.put("irn", e.irn());
        m.put("ackNo", e.ackNo());
        m.put("ackDt", e.ackDt());
        m.put("signedQr", e.signedQr());
        m.put("signatureVerified", e.signatureVerified());
        m.put("reason", e.reason());
        m.put("remark", e.remark());
        return m;
    }

    static Event event(Map<String, Object> m) {
        return new Event(str(m, "type"), str(m, "at"), str(m, "irn"), str(m, "ackNo"), str(m, "ackDt"),
                str(m, "signedQr"), bool(m, "signatureVerified"), str(m, "reason"), str(m, "remark"));
    }

    static Map<String, Object> doc(Document d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.id());
        m.put("docType", d.docType());
        m.put("taxable", d.taxable());
        m.put("number", d.number());
        m.put("fy", d.fy());
        m.put("date", d.date().toString());
        m.put("recordedAt", d.recordedAt());
        m.put("supplier", party(d.supplier()));
        m.put("buyer", party(d.buyer()));
        m.put("pos", d.pos());
        m.put("lines", d.lines().stream().map(x -> (Object) line(x)).toList());
        m.put("refId", d.refId());
        m.put("refNumber", d.refNumber());
        m.put("refDate", d.refDate() == null ? "" : d.refDate().toString());
        m.put("note", d.note());
        m.put("events", d.events().stream().map(x -> (Object) event(x)).toList());
        return m;
    }

    static Document doc(Map<String, Object> m) {
        List<Line> lines = new ArrayList<>();
        for (Object o : list(m, "lines")) {
            lines.add(line(cast(o)));
        }
        List<Event> events = new ArrayList<>();
        for (Object o : list(m, "events")) {
            events.add(event(cast(o)));
        }
        return new Document(integer(m, "id", 0), str(m, "docType"), bool(m, "taxable"), str(m, "number"), str(m, "fy"),
                date(m, "date"), str(m, "recordedAt"), party(obj(m, "supplier")), party(obj(m, "buyer")),
                integer(m, "pos", 0), List.copyOf(lines), integer(m, "refId", 0), str(m, "refNumber"),
                optDate(m, "refDate"), str(m, "note"), events);
    }

    // ---------- readers, used for request bodies too

    @SuppressWarnings("unchecked")
    static Map<String, Object> cast(Object o) {
        if (!(o instanceof Map)) {
            throw new IllegalArgumentException("expected an object");
        }
        return (Map<String, Object>) o;
    }

    static Map<String, Object> obj(Map<String, Object> m, String k) {
        return cast(m.get(k));
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) {
            return List.of();
        }
        if (!(v instanceof List)) {
            throw new IllegalArgumentException(k + " must be a list");
        }
        return (List<Object>) v;
    }

    static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) {
            return "";
        }
        if (v instanceof BigDecimal b) {
            return b.toPlainString();
        }
        if (!(v instanceof String)) {
            throw new IllegalArgumentException(k + " must be text");
        }
        return (String) v;
    }

    static boolean bool(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) {
            return false;
        }
        if (!(v instanceof Boolean)) {
            throw new IllegalArgumentException(k + " must be true or false");
        }
        return (Boolean) v;
    }

    static long lng(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (!(v instanceof BigDecimal)) {
            throw new IllegalArgumentException(k + " must be a whole number");
        }
        try {
            return ((BigDecimal) v).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(k + " must be a whole number");
        }
    }

    static Long optLong(Map<String, Object> m, String k) {
        return m.get(k) == null ? null : lng(m, k);
    }

    static int integer(Map<String, Object> m, String k, int dflt) {
        Object v = m.get(k);
        if (v == null || (v instanceof String s && s.isBlank())) {
            return dflt;
        }
        try {
            return v instanceof BigDecimal b ? b.intValueExact() : Integer.parseInt(((String) v).trim());
        } catch (ArithmeticException | NumberFormatException | ClassCastException e) {
            throw new IllegalArgumentException(k + " must be a whole number");
        }
    }

    static LocalDate date(Map<String, Object> m, String k) {
        LocalDate d = optDate(m, k);
        if (d == null) {
            throw new IllegalArgumentException("enter " + k);
        }
        return d;
    }

    static LocalDate optDate(Map<String, Object> m, String k) {
        String s = str(m, k).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(k + " must be a date (YYYY-MM-DD), not '" + s + "'");
        }
    }
}
