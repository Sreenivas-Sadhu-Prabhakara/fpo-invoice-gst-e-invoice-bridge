package openmsme.fpoinv.domain;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import openmsme.fpoinv.domain.Model.Applicability;
import openmsme.fpoinv.domain.Model.Buyer;
import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Event;
import openmsme.fpoinv.domain.Model.Issue;
import openmsme.fpoinv.domain.Model.Line;
import openmsme.fpoinv.domain.Model.Lot;
import openmsme.fpoinv.domain.Model.Params;
import openmsme.fpoinv.domain.Model.Party;
import openmsme.fpoinv.domain.Model.RateRow;
import openmsme.fpoinv.domain.Model.Settings;

/**
 * Everything the tool knows, and every rule it applies. The document register is append-only: a document
 * is never edited or deleted once issued; an IRN, a cancellation or a void is a new event on it, and a
 * correction is a credit note. Lot balances are worked out from the register every time, never stored.
 */
public final class Book {

    public Settings settings = Settings.empty();
    public Params params = Params.defaults();
    public final List<Buyer> buyers = new ArrayList<>();
    public final List<Lot> lots = new ArrayList<>();
    public final List<RateRow> rates = new ArrayList<>();
    public final List<Document> docs = new ArrayList<>();
    public int nextBuyer = 1;
    public int nextLot = 1;
    public int nextRate = 1;

    /** Notification 78/2020-Central Tax: above this aggregate turnover in the preceding year, 6-digit HSN on invoices. */
    public static final long HSN6_TURNOVER = 5_00_00_000_00L;

    public static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // ---------------------------------------------------------------- settings

    public void saveSettings(Settings s) {
        Party p = s.supplier();
        int st = Gstin.state(p.gstin());
        checkParty(p, "your business");
        String gstin = Gstin.normalise(p.gstin());
        String[] prefixes = {s.invPrefix().trim().toUpperCase(), s.bosPrefix().trim().toUpperCase(), s.crnPrefix().trim().toUpperCase()};
        for (String x : prefixes) {
            if (!x.isEmpty() && !x.matches("[A-Z1-9][A-Z0-9/-]{0,11}")) {
                throw new IllegalArgumentException("number prefix '" + x + "' may hold only A-Z, 0-9, / and -, must not start with 0, / or -, and at most 12 characters");
            }
        }
        if (prefixes[0].equals(prefixes[1]) || prefixes[0].equals(prefixes[2]) || prefixes[1].equals(prefixes[2])) {
            throw new IllegalArgumentException("tax invoices, bills of supply and credit notes need different number prefixes, or two documents would carry the same number");
        }
        if (!s.irpKeyPem().isBlank()) {
            Signed.publicKey(s.irpKeyPem());
        }
        settings = new Settings(new Party(gstin, p.legalName().trim(), p.tradeName().trim(), p.addr1().trim(),
                p.addr2().trim(), p.loc().trim(), p.pin().trim(), st), s.highestTurnover(), s.aato(), prefixes[0],
                prefixes[1], prefixes[2], s.irpKeyPem().trim());
    }

    public void saveParams(Params p) {
        if (p.eInvoiceThreshold() <= 0 || p.reportingAato() <= 0 || p.reportingDays() <= 0 || p.cancelHours() <= 0) {
            throw new IllegalArgumentException("thresholds, days and hours must be above zero");
        }
        params = p;
    }

    private static void checkParty(Party p, String who) {
        if (p.legalName().trim().length() < 3 || p.legalName().trim().length() > 100) {
            throw new IllegalArgumentException("legal name of " + who + " must be 3 to 100 characters");
        }
        if (p.addr1().isBlank() || p.addr1().trim().length() > 100) {
            throw new IllegalArgumentException("address line 1 of " + who + " must be 1 to 100 characters");
        }
        if (p.loc().trim().length() < 3 || p.loc().trim().length() > 50) {
            throw new IllegalArgumentException("place (town or city) of " + who + " must be 3 to 50 characters");
        }
        if (!Gstin.validPin(p.pin())) {
            throw new IllegalArgumentException("PIN code of " + who + " must be six digits not starting with 0");
        }
    }

    public boolean settingsComplete() {
        return !settings.supplier().gstin().isEmpty();
    }

    // ---------------------------------------------------------------- buyers

    /** Adds (id empty) or updates a buyer. Issued documents keep the buyer as it was when they were issued. */
    public Buyer saveBuyer(String id, Party p) {
        checkParty(p, "the buyer");
        String g = Gstin.normalise(p.gstin());
        int st;
        if (g.isEmpty()) {
            st = p.state();
            if (!Gstin.STATES.containsKey(st)) {
                throw new IllegalArgumentException("choose the state of an unregistered buyer");
            }
        } else {
            st = Gstin.state(g);
            for (Buyer b : buyers) {
                if (b.party().gstin().equals(g) && !b.id().equals(id)) {
                    throw new IllegalArgumentException("buyer " + b.id() + " (" + b.party().legalName() + ") already has GSTIN " + g);
                }
            }
        }
        Party clean = new Party(g, p.legalName().trim(), p.tradeName().trim(), p.addr1().trim(), p.addr2().trim(),
                p.loc().trim(), p.pin().trim(), st);
        if (id == null || id.isEmpty()) {
            Buyer b = new Buyer("B" + nextBuyer++, clean);
            buyers.add(b);
            return b;
        }
        int i = indexOf(buyers.stream().map(Buyer::id).toList(), id, "buyer");
        Buyer b = new Buyer(id, clean);
        buyers.set(i, b);
        return b;
    }

    public Buyer buyer(String id) {
        return buyers.get(indexOf(buyers.stream().map(Buyer::id).toList(), id, "buyer"));
    }

    // ---------------------------------------------------------------- lots

    /**
     * Adds or updates a lot. Once any document has drawn on it, its HSN, unit and pack answer are fixed
     * (start a new lot instead), and its quantity cannot go below what has been sold from it.
     */
    public Lot saveLot(String id, Lot in) {
        String hsn = in.hsn().replaceAll("\\s", "");
        if (!hsn.matches("[0-9]{4}|[0-9]{6}|[0-9]{8}")) {
            throw new IllegalArgumentException("HSN of a lot must be 4, 6 or 8 digits, not '" + in.hsn() + "'");
        }
        if (in.name().isBlank() || in.name().length() > 300) {
            throw new IllegalArgumentException("describe the produce in 1 to 300 characters");
        }
        if (!Model.UNITS.contains(in.unit())) {
            throw new IllegalArgumentException("unit must be one of " + Model.UNITS);
        }
        if (in.qtyMilli() <= 0) {
            throw new IllegalArgumentException("quantity of the lot must be above zero");
        }
        long pack = Money.parseQty(in.packSize().isBlank() ? "0" : in.packSize(), "pack size");
        if (in.ppl() && pack == 0) {
            throw new IllegalArgumentException("a pre-packaged and labelled lot needs its pack size (kg or litre per pack)");
        }
        if (in.ppl() && pack > 25_000) {
            throw new IllegalArgumentException("a pack of more than 25 kg or 25 litre is not 'pre-packaged and labelled' for GST: answer No, or check the pack size");
        }
        if (in.date() == null) {
            throw new IllegalArgumentException("enter the date the lot was aggregated or received");
        }
        Lot clean = new Lot("", in.name().trim(), hsn, in.unit(), in.qtyMilli(), Money.qty(pack), in.ppl(), in.date(), in.notes().trim());
        if (id == null || id.isEmpty()) {
            Lot l = new Lot("L" + nextLot++, clean.name(), clean.hsn(), clean.unit(), clean.qtyMilli(), clean.packSize(),
                    clean.ppl(), clean.date(), clean.notes());
            lots.add(l);
            return l;
        }
        int i = indexOf(lots.stream().map(Lot::id).toList(), id, "lot");
        Lot old = lots.get(i);
        if (used(id)) {
            if (!old.hsn().equals(clean.hsn()) || !old.unit().equals(clean.unit()) || old.ppl() != clean.ppl()
                    || !old.packSize().equals(clean.packSize())) {
                throw new IllegalStateException("documents have already been issued from lot " + id
                        + ": its HSN, unit and pack cannot change. Record the produce as a new lot");
            }
            long sold = old.qtyMilli() - balance(id);
            if (clean.qtyMilli() < sold) {
                throw new IllegalStateException("lot " + id + " has " + Money.qty(sold) + " " + old.unit()
                        + " already sold; its quantity cannot go below that");
            }
        }
        Lot l = new Lot(id, clean.name(), clean.hsn(), clean.unit(), clean.qtyMilli(), clean.packSize(), clean.ppl(),
                clean.date(), clean.notes());
        lots.set(i, l);
        return l;
    }

    public Lot lot(String id) {
        return lots.get(indexOf(lots.stream().map(Lot::id).toList(), id, "lot"));
    }

    private boolean used(String lotId) {
        return docs.stream().anyMatch(d -> d.lines().stream().anyMatch(l -> l.lotId().equals(lotId)));
    }

    /** What is left of a lot: its quantity, less what live invoices and bills sold, plus what live credit notes took back. */
    public long balance(String lotId) {
        long q = lot(lotId).qtyMilli();
        for (Document d : docs) {
            if (d.dead()) {
                continue;
            }
            for (Line l : d.lines()) {
                if (l.lotId().equals(lotId)) {
                    q += d.docType().equals("CRN") ? l.qtyMilli() : -l.qtyMilli();
                }
            }
        }
        return q;
    }

    /** A warning when the pack answer looks wrong for the size: the test is the pack, not whether it is branded. */
    public static String packWarning(Lot l) {
        long pack = Money.parseQty(l.packSize(), "pack size");
        if (!l.ppl() && pack > 0 && pack <= 25_000) {
            return "Lot " + l.id() + " is in packs of " + l.packSize() + " kg/litre but was answered 'not pre-packaged and labelled'. A labelled retail pack of up to 25 kg or 25 litre is pre-packaged and labelled whether or not it carries a brand; such goods are taxed. Check the answer.";
        }
        return null;
    }

    // ---------------------------------------------------------------- rates

    /** Adds or edits a rate row. An edit clears its confirmation. Returns what the owner must be told. */
    public List<String> saveRate(String id, RateRow in) {
        RateRow r = new RateRow("", in.hsn().replaceAll("\\s", ""), in.description().trim(), in.pack(), in.rateBp(),
                in.from(), in.to(), in.notification().trim(), in.serial().trim(), in.source().trim(), null);
        if (r.from() == null) {
            throw new IllegalArgumentException("enter the date the rate applies from");
        }
        RateTable.validate(r);
        List<String> notes = new ArrayList<>();
        if (id == null || id.isEmpty()) {
            rates.add(withId(r, "R" + nextRate++));
            return notes;
        }
        int i = indexOf(rates.stream().map(RateRow::id).toList(), id, "rate row");
        RateRow old = rates.get(i);
        rates.set(i, withId(r, id));
        if (old.rateBp() != r.rateBp()) {
            List<String> hit = new ArrayList<>();
            for (Document d : docs) {
                if (!d.dead() && d.lines().stream().anyMatch(l -> id.equals(l.rateRowId()) && l.rateBp() != r.rateBp())) {
                    hit.add(d.number());
                }
            }
            if (!hit.isEmpty()) {
                notes.add("Issued documents " + String.join(", ", hit) + " used " + id + " at " + Money.rate(old.rateBp())
                        + "% and keep that rate. If it was wrong for them, raise a credit note and issue a new document.");
            }
        }
        return notes;
    }

    private static RateRow withId(RateRow r, String id) {
        return new RateRow(id, r.hsn(), r.description(), r.pack(), r.rateBp(), r.from(), r.to(), r.notification(),
                r.serial(), r.source(), r.confirmedOn());
    }

    /** The owner has checked the row against the notification. */
    public void confirmRate(String id, LocalDate today) {
        int i = indexOf(rates.stream().map(RateRow::id).toList(), id, "rate row");
        RateRow r = rates.get(i);
        if (r.notification().isBlank()) {
            throw new IllegalStateException("enter the notification (and serial number) the rate comes from before confirming it");
        }
        rates.set(i, new RateRow(r.id(), r.hsn(), r.description(), r.pack(), r.rateBp(), r.from(), r.to(),
                r.notification(), r.serial(), r.source(), today));
    }

    public void deleteRate(String id) {
        rates.remove(indexOf(rates.stream().map(RateRow::id).toList(), id, "rate row"));
    }

    /** Loads the starter rows that are not already in the table, unconfirmed. Returns how many were added. */
    public int loadStarters() {
        int n = 0;
        for (RateRow s : RateTable.starters()) {
            boolean have = rates.stream().anyMatch(r -> r.hsn().equals(s.hsn()) && r.pack() == s.pack() && r.from().equals(s.from()));
            if (!have) {
                rates.add(withId(s, "R" + nextRate++));
                n++;
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- documents

    public record SaleLine(String lotId, long qtyMilli, long pricePaise) {
    }

    public record CreditLine(int origLine, long qtyMilli, long taxable) {
    }

    /** A document worked out but not issued: what Issue would make, with every finding. */
    public record Computed(String docType, boolean taxable, LocalDate date, Party buyer, int pos, List<Line> lines,
            Applicability applicability, List<Issue> issues, Document ref) {

        public boolean ok() {
            return issues.stream().noneMatch(i -> i.level().equals("error"));
        }

        public long total() {
            return lines.stream().mapToLong(Line::total).sum();
        }
    }

    public static String fy(LocalDate d) {
        int y = d.getMonthValue() >= 4 ? d.getYear() : d.getYear() - 1;
        return y + "-" + String.format("%02d", (y + 1) % 100);
    }

    /** Works out a tax invoice or bill of supply. Nothing is saved. */
    public Computed computeSale(String buyerId, LocalDate date, Integer posIn, List<SaleLine> in, LocalDate today) {
        List<Issue> issues = new ArrayList<>();
        Party buyer = null;
        if (!settingsComplete()) {
            issues.add(err("Fill in your business under Settings first: GSTIN, name and address go on every document."));
        }
        if (buyerId == null || buyerId.isEmpty()) {
            issues.add(err("Choose the buyer."));
        } else {
            buyer = buyer(buyerId).party();
        }
        checkDate(date, today, issues);
        int pos = posIn != null && posIn > 0 ? posIn : buyer != null ? buyer.state() : 0;
        if (!Gstin.STATES.containsKey(pos)) {
            issues.add(err("Choose the place of supply (the state where the goods are delivered)."));
        }
        if (in.isEmpty()) {
            issues.add(err("Add at least one line."));
        }
        boolean intra = pos == settings.supplier().state();
        boolean known = settings.highestTurnover() != null;
        boolean overThreshold = known && settings.highestTurnover() > params.eInvoiceThreshold();
        Map<String, Long> drawn = new HashMap<>();
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) {
            SaleLine s = in.get(i);
            String n = "Line " + (i + 1) + ": ";
            if (s.lotId() == null || s.lotId().isEmpty()) {
                issues.add(err(n + "choose a lot."));
                continue;
            }
            Lot lot = lot(s.lotId());
            if (s.qtyMilli() <= 0) {
                issues.add(err(n + "quantity must be above zero."));
            }
            if (s.pricePaise() <= 0) {
                issues.add(err(n + "price per " + lot.unit() + " must be above zero."));
            }
            long want = drawn.merge(lot.id(), s.qtyMilli(), Long::sum);
            long left = balance(lot.id());
            if (want > left) {
                issues.add(err(n + "lot " + lot.id() + " has " + Money.qty(left) + " " + lot.unit() + " left; this document takes " + Money.qty(want) + "."));
            }
            if (lot.hsn().length() == 4) {
                if (settings.aato() != null && settings.aato() > HSN6_TURNOVER) {
                    issues.add(err(n + "HSN " + lot.hsn() + " has 4 digits. With last year's turnover above Rs 5 crore the invoice needs at least 6 (Notification 78/2020-Central Tax). Correct it on a new lot."));
                } else if (settings.aato() == null && overThreshold) {
                    issues.add(new Issue("warn", n + "HSN " + lot.hsn() + " has 4 digits. If last year's turnover was above Rs 5 crore the invoice needs at least 6 (Notification 78/2020-Central Tax). Enter your AATO under Settings so the tool can tell."));
                }
            }
            String pw = packWarning(lot);
            if (pw != null && issues.stream().noneMatch(x -> x.text().equals(pw))) {
                issues.add(new Issue("warn", pw));
            }
            if (date == null) {
                continue;
            }
            RateTable.Match m = RateTable.match(rates, lot.hsn(), lot.ppl(), date);
            if (m.row() == null) {
                issues.add(err(n + m.error()));
                continue;
            }
            RateRow r = m.row();
            if (!r.confirmed()) {
                issues.add(err(n + "DRAFT: rate row " + r.id() + " (" + Money.rate(r.rateBp()) + "%, " + r.cite()
                        + ") is not confirmed. Check it against the notification and confirm it under Rates."));
            }
            if (RateTable.oldSlabAfterRationalisation(r) && !date.isBefore(RateTable.RATIONALISATION)) {
                issues.add(new Issue("warn", n + Money.rate(r.rateBp()) + "% after 22 September 2025 applies only to goods listed at that rate. Check " + r.cite() + "."));
            }
            long taxable = Money.lineValue(s.qtyMilli(), s.pricePaise());
            long c = intra ? Money.tax(taxable, r.rateBp(), 2) : 0;
            long g = intra ? 0 : Money.tax(taxable, r.rateBp(), 1);
            if (r.rateBp() > 0 && taxable > 0 && c == 0 && g == 0) {
                issues.add(new Issue("warn", n + "the tax on " + Money.inr(taxable) + " rounds to nothing at " + Money.rate(r.rateBp()) + "%. The goods are still taxable."));
            }
            lines.add(new Line(lot.id(), lot.name(), lot.hsn(), lot.unit(), s.qtyMilli(), s.pricePaise(), taxable,
                    r.rateBp(), r.id(), r.cite(), c, c, g, -1));
        }
        boolean anyTax = lines.stream().anyMatch(l -> l.rateBp() > 0);
        boolean anyNil = lines.stream().anyMatch(l -> l.rateBp() == 0);
        if (anyTax && anyNil) {
            issues.add(err("This document mixes taxable and nil-rated or exempt goods. Issue a tax invoice for the taxable lines and a bill of supply for the rest. This tool does not make the combined invoice-cum-bill of supply."));
        }
        String type = anyTax || lines.isEmpty() ? "INV" : "BOS";
        if (date != null) {
            seriesOrder(type, date, issues);
        }
        Applicability app = buyer == null || date == null ? new Applicability("UNKNOWN", "Complete the document first.")
                : applicability(type, !type.equals("BOS"), buyer, date);
        window(app, date, today, issues);
        return new Computed(type, !type.equals("BOS"), date, buyer, pos, lines, app, issues, null);
    }

    /** Works out a credit note against an issued tax invoice or bill of supply, at the rates it was issued at. */
    public Computed computeCredit(int refId, LocalDate date, List<CreditLine> in, LocalDate today) {
        List<Issue> issues = new ArrayList<>();
        Document ref = doc(refId);
        if (ref.docType().equals("CRN")) {
            throw new IllegalArgumentException("a credit note is raised against a tax invoice or a bill of supply, not another credit note");
        }
        if (ref.dead()) {
            issues.add(err(ref.number() + " is cancelled or void: there is nothing to credit."));
        }
        checkDate(date, today, issues);
        if (date != null && date.isBefore(ref.date())) {
            issues.add(err("A credit note cannot be dated before the document it corrects (" + ref.date() + ")."));
        }
        LocalDate s34 = LocalDate.of(Integer.parseInt(ref.fy().substring(0, 4)) + 1, 11, 30);
        if (ref.taxable() && date != null && date.isAfter(s34)) {
            issues.add(new Issue("warn", "The supply on " + ref.number() + " was made in " + ref.fy() + ". Section 34(2) of the CGST Act lets a credit note reduce your tax only if it is declared by 30 November after that year ("
                    + s34 + "), or by the annual return if filed earlier. The GST on this credit note will not come off your tax: ask your adviser before you refund it to the buyer."));
        }
        long[] retQty = new long[ref.lines().size()];
        long[] credited = new long[ref.lines().size()];
        for (Document d : docs) {
            if (d.docType().equals("CRN") && d.refId() == refId && !d.dead()) {
                for (Line l : d.lines()) {
                    retQty[l.origLine()] += l.qtyMilli();
                    credited[l.origLine()] += l.taxable();
                }
            }
        }
        boolean intra = ref.pos() == ref.supplier().state();
        List<Line> lines = new ArrayList<>();
        for (CreditLine c : in) {
            if (c.origLine() < 0 || c.origLine() >= ref.lines().size()) {
                throw new IllegalArgumentException("no line " + (c.origLine() + 1) + " on " + ref.number());
            }
            if (c.qtyMilli() == 0 && c.taxable() == 0) {
                continue;
            }
            Line o = ref.lines().get(c.origLine());
            String n = "Line " + (c.origLine() + 1) + ": ";
            if (c.qtyMilli() + retQty[c.origLine()] > o.qtyMilli()) {
                issues.add(err(n + "only " + Money.qty(o.qtyMilli() - retQty[c.origLine()]) + " " + o.unit() + " can still be taken back."));
            }
            if (c.taxable() + credited[c.origLine()] > o.taxable()) {
                issues.add(err(n + "only Rs " + Money.inr(o.taxable() - credited[c.origLine()]) + " of value can still be credited."));
            }
            if (c.taxable() == 0) {
                issues.add(err(n + "enter the value credited."));
            }
            long cg = intra ? Money.tax(c.taxable(), o.rateBp(), 2) : 0;
            long ig = intra ? 0 : Money.tax(c.taxable(), o.rateBp(), 1);
            long unit = Money.unitPrice(c.taxable(), c.qtyMilli());
            lines.add(new Line(o.lotId(), o.description(), o.hsn(), o.unit(), c.qtyMilli(), unit, c.taxable(),
                    o.rateBp(), o.rateRowId(), o.rateCite(), cg, cg, ig, c.origLine()));
        }
        if (lines.isEmpty()) {
            issues.add(err("Enter what is taken back or credited on at least one line."));
        }
        if (date != null) {
            seriesOrder("CRN", date, issues);
        }
        Applicability app = date == null ? new Applicability("UNKNOWN", "Enter the date.")
                : applicability("CRN", ref.taxable(), ref.buyer(), date);
        window(app, date, today, issues);
        return new Computed("CRN", ref.taxable(), date, ref.buyer(), ref.pos(), lines, app, issues, ref);
    }

    private void window(Applicability app, LocalDate date, LocalDate today, List<Issue> issues) {
        if (date != null && !date.isAfter(today) && app.status().equals("REQUIRED")) {
            Issue w = reportingWindow(date, today);
            if (w != null) {
                issues.add(w);
            }
        }
    }

    private static Issue err(String text) {
        return new Issue("error", text);
    }

    private static void checkDate(LocalDate date, LocalDate today, List<Issue> issues) {
        if (date == null) {
            issues.add(err("Enter the document date."));
        } else if (date.isAfter(today)) {
            issues.add(err("The document date " + date + " is after today (" + today + ")."));
        }
    }

    /** This tool's own rule: within a series and year, a later number never carries an earlier date. */
    private void seriesOrder(String type, LocalDate date, List<Issue> issues) {
        String fy = fy(date);
        for (Document d : docs) {
            if (d.docType().equals(type) && d.fy().equals(fy) && d.date().isAfter(date)) {
                issues.add(err(d.number() + " in the same series is already dated " + d.date()
                        + ". A new number cannot carry an earlier date (" + date + ")."));
                return;
            }
        }
    }

    /** Whether a document needs an IRN, with the rule the answer comes from. Worked out from current settings. */
    public Applicability applicability(String type, boolean taxable, Party buyer, LocalDate date) {
        if (!taxable) {
            return new Applicability("NOT_REQUIRED", (type.equals("BOS") ? "Bill of supply" : "Credit note on an exempt supply")
                    + ": e-invoicing does not apply to nil-rated or wholly exempt supplies, for which a bill of supply is issued (GST e-invoice FAQ version 1.3, Q11).");
        }
        if (!buyer.registered()) {
            return new Applicability("NOT_REQUIRED", "The buyer has no GSTIN. E-invoicing under Rule 48(4) of the CGST Rules covers supplies to registered persons and exports.");
        }
        if (settings.highestTurnover() == null) {
            return new Applicability("UNKNOWN", "Enter under Settings the highest aggregate turnover of any financial year from 2017-18. Until then the tool cannot say whether this needs an IRN.");
        }
        if (date.isBefore(params.thresholdFrom())) {
            return new Applicability("UNKNOWN", "This tool holds the e-invoice threshold only from " + params.thresholdFrom() + "; check the threshold that applied on " + date + ".");
        }
        String t = "Rs " + Money.inr(params.eInvoiceThreshold());
        if (settings.highestTurnover() > params.eInvoiceThreshold()) {
            return new Applicability("REQUIRED", "Your highest turnover (Rs " + Money.inr(settings.highestTurnover()) + ") exceeds " + t
                    + " (Rule 48(4) CGST Rules, Notification 10/2023-Central Tax, from 1 August 2023). The document is valid only with an IRN and the signed QR code.");
        }
        return new Applicability("NOT_REQUIRED", "Your highest turnover (Rs " + Money.inr(settings.highestTurnover()) + ") does not exceed " + t
                + " (Notification 10/2023-Central Tax). If it crosses in any year, e-invoicing applies from then.");
    }

    public Applicability applicability(Document d) {
        return applicability(d.docType(), d.taxable(), d.buyer(), d.date());
    }

    /** Issues the computed document: numbers it in its series and year and appends it to the register. */
    public Document issue(Computed c, String note, LocalDateTime now) {
        if (!c.ok()) {
            List<String> errs = c.issues().stream().filter(i -> i.level().equals("error")).map(Issue::text).toList();
            throw new IllegalStateException("not issued: " + String.join(" ", errs));
        }
        String fy = fy(c.date());
        String prefix = switch (c.docType()) {
            case "INV" -> settings.invPrefix();
            case "BOS" -> settings.bosPrefix();
            default -> settings.crnPrefix();
        };
        long seq = docs.stream().filter(d -> d.docType().equals(c.docType()) && d.fy().equals(fy)).count() + 1;
        String number = prefix + seq;
        if (!number.matches("[A-Z1-9][A-Z0-9/-]{0,15}")) {
            throw new IllegalStateException("the next number " + number + " is longer than 16 characters or not in the allowed form; shorten the prefix under Settings");
        }
        // a prefix changed or swapped during the year can land on a number already given out
        for (Document x : docs) {
            if (x.fy().equals(fy) && x.number().equals(number)) {
                throw new IllegalStateException("the next number " + number + " was already used in " + fy + " by " + x.kindLabel().toLowerCase()
                        + " of " + x.date() + ". Choose a prefix under Settings that no document this year has used");
            }
        }
        Document ref = c.ref();
        Document d = new Document(docs.size() + 1, c.docType(), c.taxable(), number, fy, c.date(), now.format(STAMP),
                settings.supplier(), c.buyer(), c.pos(), List.copyOf(c.lines()), ref == null ? 0 : ref.id(),
                ref == null ? "" : ref.number(), ref == null ? null : ref.date(), note == null ? "" : note.trim(),
                new ArrayList<>());
        docs.add(d);
        return d;
    }

    public Document doc(int id) {
        if (id < 1 || id > docs.size()) {
            throw new IllegalArgumentException("no document " + id);
        }
        return docs.get(id - 1);
    }

    /** A credit note that is live against this document blocks cancelling or voiding it. */
    private void noLiveCredits(Document d) {
        for (Document x : docs) {
            if (x.docType().equals("CRN") && x.refId() == d.id() && !x.dead()) {
                throw new IllegalStateException("credit note " + x.number() + " stands against " + d.number() + ": deal with it first");
            }
        }
    }

    /** Records the IRP's reply after checking it belongs to this document. */
    public Event recordIrn(int id, String raw, LocalDateTime now) {
        Document d = doc(id);
        if (!d.taxable() || !d.buyer().registered()) {
            throw new IllegalStateException(d.number() + " is a " + d.kindLabel().toLowerCase() + (d.buyer().registered() ? "" : " to an unregistered buyer") + ": it does not go to the IRP");
        }
        if (d.dead()) {
            throw new IllegalStateException(d.number() + " is cancelled or void");
        }
        if (d.irn() != null) {
            throw new IllegalStateException(d.number() + " already has IRN " + d.irn().irn());
        }
        Signed.Response r = Signed.parseResponse(raw);
        Signed.QrData q = Signed.decodeQr(r.signedQr());
        List<String> bad = Signed.crossCheck(d, r, q);
        if (!bad.isEmpty()) {
            throw new IllegalStateException("this reply does not belong to " + d.number() + ": " + String.join(" ", bad));
        }
        boolean verified = false;
        if (!settings.irpKeyPem().isBlank()) {
            Signed.verify(r.signedQr(), Signed.publicKey(settings.irpKeyPem()));
            verified = true;
        }
        Event e = new Event("IRN", now.format(STAMP), r.irn(), r.ackNo(), r.ackDt(), r.signedQr(), verified, "", "");
        d.events().add(e);
        return e;
    }

    public static final Map<String, String> CANCEL_REASONS = Map.of("1", "Duplicate", "2", "Data entry mistake",
            "3", "Order cancelled", "4", "Other");

    /** Records a cancellation the owner made on the IRP. Allowed only inside the IRP's window from the acknowledgement. */
    public void recordCancel(int id, String reason, String remark, LocalDateTime now) {
        Document d = doc(id);
        Event irn = d.irn();
        if (irn == null || d.dead()) {
            throw new IllegalStateException(d.number() + " has no live IRN to cancel");
        }
        if (!CANCEL_REASONS.containsKey(reason)) {
            throw new IllegalArgumentException("choose a cancellation reason");
        }
        if (remark == null || remark.isBlank()) {
            throw new IllegalArgumentException("write why it was cancelled");
        }
        LocalDateTime ack = LocalDateTime.parse(irn.ackDt(), STAMP);
        if (Duration.between(ack, now).toMinutes() > params.cancelHours() * 60L) {
            throw new IllegalStateException("the IRN was acknowledged at " + irn.ackDt() + ", more than " + params.cancelHours()
                    + " hours ago. The IRP no longer cancels it: raise a credit note instead");
        }
        noLiveCredits(d);
        d.events().add(new Event("CANCEL", now.format(STAMP), "", "", "", "", false, reason + " " + CANCEL_REASONS.get(reason), remark.trim()));
    }

    /**
     * Voids a document that needs an IRN and never got one: it was never reported, so it is not a valid
     * invoice. Its number stays used and is never given out again.
     */
    public void recordVoid(int id, String remark, LocalDateTime now) {
        Document d = doc(id);
        if (d.dead()) {
            throw new IllegalStateException(d.number() + " is already cancelled or void");
        }
        if (d.irn() != null) {
            throw new IllegalStateException(d.number() + " has an IRN: cancel it on the IRP within the window, or raise a credit note");
        }
        if (applicability(d).status().equals("NOT_REQUIRED")) {
            throw new IllegalStateException(d.number() + " needs no IRN, so it was valid when issued. Correct it with a credit note");
        }
        if (remark == null || remark.isBlank()) {
            throw new IllegalArgumentException("write why it is void");
        }
        noLiveCredits(d);
        d.events().add(new Event("VOID", now.format(STAMP), "", "", "", "", false, "", remark.trim()));
    }

    /** IRN, IRN_NEEDED, NO_IRN_NEEDED, IRN_UNKNOWN, CANCELLED or VOID. */
    public String status(Document d) {
        if (d.last("CANCEL") != null) {
            return "CANCELLED";
        }
        if (d.last("VOID") != null) {
            return "VOID";
        }
        if (d.irn() != null) {
            return "IRN";
        }
        return switch (applicability(d).status()) {
            case "REQUIRED" -> "IRN_NEEDED";
            case "NOT_REQUIRED" -> "NO_IRN_NEEDED";
            default -> "IRN_UNKNOWN";
        };
    }

    /**
     * The IRP's reporting window: an error when the IRP would refuse a document of this date as too old,
     * a warning when the AATO needed to tell is missing, else null.
     */
    public Issue reportingWindow(LocalDate date, LocalDate today) {
        long age = Duration.between(date.atStartOfDay(), today.atStartOfDay()).toDays();
        // The document date is day 1: the GSTN advisory of 5 Nov 2024 says one dated 1 April cannot be reported after 30 April.
        LocalDate last = date.plusDays(params.reportingDays() - 1L);
        if (!today.isAfter(last)) {
            return null;
        }
        String rule = "With AATO of Rs " + Money.inr(params.reportingAato()) + " or more the IRP accepts a document only within "
                + params.reportingDays() + " days, counting its date as day 1 (GSTN advisory: dated 1 April, not after 30 April). This one dated "
                + date + " could be reported until " + last + "; it is " + age + " days old.";
        if (settings.aato() == null) {
            return new Issue("warn", rule + " Enter your AATO under Settings so the tool can tell.");
        }
        if (settings.aato() >= params.reportingAato()) {
            return new Issue("error", rule + " It cannot be reported now: talk to your adviser.");
        }
        return null;
    }

    private static int indexOf(List<String> ids, String id, String what) {
        int i = ids.indexOf(id);
        if (i < 0) {
            throw new IllegalArgumentException("no " + what + " " + id);
        }
        return i;
    }
}
