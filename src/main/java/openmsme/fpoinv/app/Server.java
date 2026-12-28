package openmsme.fpoinv.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import openmsme.fpoinv.domain.Book;
import openmsme.fpoinv.domain.Gstin;
import openmsme.fpoinv.domain.Irp;
import openmsme.fpoinv.domain.Json;
import openmsme.fpoinv.domain.Model;
import openmsme.fpoinv.domain.Model.Applicability;
import openmsme.fpoinv.domain.Model.Buyer;
import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Event;
import openmsme.fpoinv.domain.Model.Issue;
import openmsme.fpoinv.domain.Model.Line;
import openmsme.fpoinv.domain.Model.Lot;
import openmsme.fpoinv.domain.Model.Pack;
import openmsme.fpoinv.domain.Model.Params;
import openmsme.fpoinv.domain.Model.Party;
import openmsme.fpoinv.domain.Model.RateRow;
import openmsme.fpoinv.domain.Model.Settings;
import openmsme.fpoinv.domain.Money;
import openmsme.fpoinv.domain.Printer;
import openmsme.fpoinv.domain.RateTable;

/**
 * The local web interface and its JSON API, on the JDK's built-in HTTP server. Same-origin only; no
 * outbound request of any kind. Dates and times are India Standard Time.
 */
final class Server {

    private static final int MAX_BODY = 1 << 20;
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final Store store;
    private final Clock clock;
    private final HttpServer http;

    Server(Store store, Clock clock, InetSocketAddress addr) throws IOException {
        this.store = store;
        this.clock = clock.withZone(IST);
        this.http = HttpServer.create(addr, 0);
        http.createContext("/api/", this::api);
        http.createContext("/", this::asset);
    }

    void start() {
        http.start();
    }

    void stop() {
        http.stop(0);
    }

    InetSocketAddress address() {
        return http.getAddress();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).withNano(0);
    }

    // ---------- static files

    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8", "css", "text/css; charset=utf-8",
            "js", "text/javascript; charset=utf-8", "svg", "image/svg+xml");

    private void asset(HttpExchange ex) throws IOException {
        try (ex) {
            if (!"GET".equals(ex.getRequestMethod()) && !"HEAD".equals(ex.getRequestMethod())) {
                send(ex, 405, "text/plain; charset=utf-8", "method not allowed");
                return;
            }
            String p = ex.getRequestURI().getPath();
            if (p.equals("/")) {
                p = "/index.html";
            }
            if (p.contains("..") || p.contains("\\") || !p.matches("/[A-Za-z0-9_./-]+")) {
                send(ex, 404, "text/plain; charset=utf-8", "not found");
                return;
            }
            String type = TYPES.get(p.substring(p.lastIndexOf('.') + 1));
            try (InputStream in = Server.class.getResourceAsStream("/web" + p)) {
                if (in == null || type == null) {
                    send(ex, 404, "text/plain; charset=utf-8", "not found");
                    return;
                }
                send(ex, 200, type, in.readAllBytes());
            }
        }
    }

    // ---------- API

    private void api(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            try {
                if (!"GET".equals(method) && !sameOrigin(ex)) {
                    sendError(ex, 403, "cross-origin request refused");
                    return;
                }
                route(ex, method + " " + path, q);
            } catch (IllegalArgumentException e) {
                sendError(ex, 400, e.getMessage());
            } catch (ArithmeticException e) {
                sendError(ex, 400, "a quantity, price or total is too large to work out");
            } catch (IllegalStateException e) {
                sendError(ex, 409, e.getMessage());
            } catch (IOException e) {
                sendError(ex, 500, "could not save the data file: " + e.getMessage());
            }
        }
    }

    private void route(HttpExchange ex, String key, Map<String, String> q) throws IOException {
        switch (key) {
            case "GET /api/state" -> sendJson(ex, 200, store.read(this::state));
            case "PUT /api/settings" -> {
                Map<String, Object> b = body(ex);
                Settings s = new Settings(Codec.party(b), optRupees(b, "highestTurnover", "highest turnover"),
                        optRupees(b, "aato", "AATO"), Codec.str(b, "invPrefix"), Codec.str(b, "bosPrefix"),
                        Codec.str(b, "crnPrefix"), Codec.str(b, "irpKeyPem"));
                store.update(book -> book.saveSettings(s));
                sendJson(ex, 200, Map.of("ok", true));
            }
            case "PUT /api/params" -> {
                Map<String, Object> b = body(ex);
                Params p = new Params(Money.parseRupees(Codec.str(b, "eInvoiceThreshold"), "e-invoice threshold"),
                        Codec.date(b, "thresholdFrom"), Money.parseRupees(Codec.str(b, "reportingAato"), "reporting AATO"),
                        Codec.integer(b, "reportingDays", 0), Codec.integer(b, "cancelHours", 0), Codec.date(b, "schema12From"));
                store.update(book -> book.saveParams(p));
                sendJson(ex, 200, Map.of("ok", true));
            }
            case "POST /api/buyer" -> {
                Map<String, Object> b = body(ex);
                Party p = Codec.party(b);
                Buyer saved = store.write(book -> book.saveBuyer(Codec.str(b, "id"), p));
                sendJson(ex, 200, Map.of("id", saved.id()));
            }
            case "POST /api/lot" -> {
                Map<String, Object> b = body(ex);
                Lot in = new Lot("", Codec.str(b, "name"), Codec.str(b, "hsn"), Codec.str(b, "unit"),
                        Money.parseQty(Codec.str(b, "qty"), "quantity"), Codec.str(b, "packSize"), ppl(b),
                        Codec.optDate(b, "date"), Codec.str(b, "notes"));
                Lot saved = store.write(book -> book.saveLot(Codec.str(b, "id"), in));
                sendJson(ex, 200, Map.of("id", saved.id()));
            }
            case "POST /api/rate" -> {
                Map<String, Object> b = body(ex);
                RateRow in = new RateRow("", Codec.str(b, "hsn"), Codec.str(b, "description"), Pack.parse(Codec.str(b, "pack")),
                        rateBp(Codec.str(b, "rate")), Codec.optDate(b, "from"), Codec.optDate(b, "to"),
                        Codec.str(b, "notification"), Codec.str(b, "serial"), Codec.str(b, "source"), null);
                List<String> notes = store.write(book -> book.saveRate(Codec.str(b, "id"), in));
                sendJson(ex, 200, Map.of("notes", notes));
            }
            case "POST /api/rate/confirm" -> {
                store.update(book -> book.confirmRate(q.getOrDefault("id", ""), today()));
                sendJson(ex, 200, Map.of("ok", true));
            }
            case "DELETE /api/rate" -> {
                store.update(book -> book.deleteRate(q.getOrDefault("id", "")));
                sendJson(ex, 200, Map.of("ok", true));
            }
            case "POST /api/rate/starters" -> {
                int n = store.write(Book::loadStarters);
                sendJson(ex, 200, Map.of("added", n));
            }
            case "POST /api/preview" -> {
                Map<String, Object> b = body(ex);
                sendJson(ex, 200, store.read(book -> computed(book, sale(book, b))));
            }
            case "POST /api/issue" -> {
                Map<String, Object> b = body(ex);
                int id = store.write(book -> book.issue(sale(book, b), Codec.str(b, "note"), now()).id());
                sendJson(ex, 200, store.read(book -> docView(book, book.doc(id))));
            }
            case "POST /api/credit/preview" -> {
                Map<String, Object> b = body(ex);
                sendJson(ex, 200, store.read(book -> computed(book, credit(book, b))));
            }
            case "POST /api/credit/issue" -> {
                Map<String, Object> b = body(ex);
                int id = store.write(book -> book.issue(credit(book, b), Codec.str(b, "note"), now()).id());
                sendJson(ex, 200, store.read(book -> docView(book, book.doc(id))));
            }
            case "GET /api/doc" -> sendJson(ex, 200, store.read(book -> docView(book, book.doc(docId(q)))));
            case "GET /api/irp.json" -> {
                String json = store.read(book -> {
                    Document d = book.doc(docId(q));
                    Issue w = book.reportingWindow(d.date(), today());
                    if (w != null && w.level().equals("error")) {
                        throw new IllegalStateException(w.text());
                    }
                    return Json.pretty(Irp.payload(d, book.params));
                });
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"irp-document-" + docId(q) + ".json\"");
                send(ex, 200, "application/json; charset=utf-8", json);
            }
            case "POST /api/irn" -> {
                Map<String, Object> b = body(ex);
                int id = docId(q);
                store.update(book -> book.recordIrn(id, Codec.str(b, "reply"), now()));
                sendJson(ex, 200, store.read(book -> docView(book, book.doc(id))));
            }
            case "POST /api/cancel" -> {
                Map<String, Object> b = body(ex);
                int id = docId(q);
                store.update(book -> book.recordCancel(id, Codec.str(b, "reason"), Codec.str(b, "remark"), now()));
                sendJson(ex, 200, store.read(book -> docView(book, book.doc(id))));
            }
            case "POST /api/void" -> {
                Map<String, Object> b = body(ex);
                int id = docId(q);
                store.update(book -> book.recordVoid(id, Codec.str(b, "remark"), now()));
                sendJson(ex, 200, store.read(book -> docView(book, book.doc(id))));
            }
            case "GET /api/print" -> {
                String html = store.read(book -> {
                    Document d = book.doc(docId(q));
                    return Printer.html(d, book.status(d), book.applicability(d));
                });
                send(ex, 200, "text/html; charset=utf-8", html);
            }
            default -> sendError(ex, 404, "no such endpoint: " + key);
        }
    }

    // ---------- requests

    private static boolean ppl(Map<String, Object> b) {
        String v = Codec.str(b, "ppl");
        if (!v.equals("yes") && !v.equals("no")) {
            throw new IllegalArgumentException("answer whether the lot is pre-packaged and labelled");
        }
        return v.equals("yes");
    }

    /** A rate typed as a percent ("5", "0.25") to hundredths of a percent; the two-decimal parse is the same as for rupees. */
    private static int rateBp(String raw) {
        if (raw.isBlank()) {
            throw new IllegalArgumentException("choose the rate");
        }
        long bp = Money.parseRupees(raw, "rate");
        if (bp > 10_000 || !RateTable.RATES.contains((int) bp)) { // over 100% would wrap round in the int cast
            throw new IllegalArgumentException("rate must be one of the GST rates");
        }
        return (int) bp;
    }

    private static Long optRupees(Map<String, Object> b, String k, String what) {
        String s = Codec.str(b, k);
        return s.isBlank() ? null : Money.parseRupees(s, what);
    }

    private static int docId(Map<String, String> q) {
        try {
            return Integer.parseInt(q.getOrDefault("id", "").trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("which document? (id)");
        }
    }

    private Book.Computed sale(Book book, Map<String, Object> b) {
        List<Book.SaleLine> lines = new ArrayList<>();
        int n = 1;
        for (Object o : Codec.list(b, "lines")) {
            Map<String, Object> l = Codec.cast(o);
            String what = "line " + n++;
            lines.add(new Book.SaleLine(Codec.str(l, "lotId"), Money.parseQty(Codec.str(l, "qty"), what + " quantity"),
                    Money.parseRupees(Codec.str(l, "price"), what + " price")));
        }
        int pos = Codec.integer(b, "pos", 0);
        return book.computeSale(Codec.str(b, "buyerId"), Codec.optDate(b, "date"), pos, lines, today());
    }

    private Book.Computed credit(Book book, Map<String, Object> b) {
        List<Book.CreditLine> lines = new ArrayList<>();
        for (Object o : Codec.list(b, "lines")) {
            Map<String, Object> l = Codec.cast(o);
            int idx = Codec.integer(l, "origLine", -1);
            String what = "line " + (idx + 1);
            String qty = Codec.str(l, "qty");
            String value = Codec.str(l, "value");
            lines.add(new Book.CreditLine(idx, qty.isBlank() ? 0 : Money.parseQty(qty, what + " quantity"),
                    value.isBlank() ? 0 : Money.parseRupees(value, what + " value")));
        }
        return book.computeCredit(Codec.integer(b, "refId", 0), Codec.optDate(b, "date"), lines, today());
    }

    // ---------- views

    private Map<String, Object> state(Book book) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("today", today().toString());
        m.put("dataFile", store.path().toString());
        Settings s = book.settings;
        Map<String, Object> st = Codec.party(s.supplier());
        st.put("highestTurnover", s.highestTurnover() == null ? "" : Money.decimal(s.highestTurnover()).toPlainString());
        st.put("aato", s.aato() == null ? "" : Money.decimal(s.aato()).toPlainString());
        st.put("invPrefix", s.invPrefix());
        st.put("bosPrefix", s.bosPrefix());
        st.put("crnPrefix", s.crnPrefix());
        st.put("irpKeyPem", s.irpKeyPem());
        st.put("complete", book.settingsComplete());
        m.put("settings", st);
        Params p = book.params;
        Map<String, Object> pm = new LinkedHashMap<>();
        pm.put("eInvoiceThreshold", Money.decimal(p.eInvoiceThreshold()).toPlainString());
        pm.put("thresholdFrom", p.thresholdFrom().toString());
        pm.put("reportingAato", Money.decimal(p.reportingAato()).toPlainString());
        pm.put("reportingDays", p.reportingDays());
        pm.put("cancelHours", p.cancelHours());
        pm.put("schema12From", p.schema12From().toString());
        m.put("params", pm);
        m.put("units", Model.UNITS);
        List<Object> states = new ArrayList<>();
        Gstin.STATES.forEach((k, v) -> states.add(Map.of("code", k, "name", v)));
        m.put("states", states);
        List<Object> rates = new ArrayList<>();
        for (RateRow r : book.rates) {
            Map<String, Object> rm = Codec.rate(r);
            rm.put("rate", Money.rate(r.rateBp()));
            rm.put("packLabel", r.pack().label);
            rm.put("cite", r.cite());
            rm.put("oldSlab", RateTable.oldSlabAfterRationalisation(r));
            rates.add(rm);
        }
        m.put("rates", rates);
        List<Object> buyers = new ArrayList<>();
        for (Buyer b : book.buyers) {
            Map<String, Object> bm = Codec.buyer(b);
            bm.put("stateName", Gstin.STATES.getOrDefault(b.party().state(), "?"));
            buyers.add(bm);
        }
        m.put("buyers", buyers);
        List<Object> lots = new ArrayList<>();
        for (Lot l : book.lots) {
            Map<String, Object> lm = Codec.lot(l);
            lm.put("qty", Money.qty(l.qtyMilli()));
            lm.put("balance", Money.qty(book.balance(l.id())));
            String w = Book.packWarning(l);
            lm.put("warning", w == null ? "" : w);
            lots.add(lm);
        }
        m.put("lots", lots);
        List<Object> docs = new ArrayList<>();
        for (int i = book.docs.size() - 1; i >= 0; i--) {
            docs.add(docSummary(book, book.docs.get(i)));
        }
        m.put("docs", docs);
        List<Object> reasons = new ArrayList<>();
        new java.util.TreeMap<>(Book.CANCEL_REASONS).forEach((k, v) -> reasons.add(Map.of("code", k, "label", v)));
        m.put("cancelReasons", reasons);
        return m;
    }

    private Map<String, Object> docSummary(Book book, Document d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", d.id());
        m.put("number", d.number());
        m.put("docType", d.docType());
        m.put("kind", d.kindLabel());
        m.put("date", d.date().toString());
        m.put("buyer", d.buyer().legalName());
        m.put("buyerGstin", d.buyer().gstin());
        m.put("total", Money.inr(d.total()));
        m.put("status", book.status(d));
        m.put("refNumber", d.refNumber());
        return m;
    }

    private Map<String, Object> docView(Book book, Document d) {
        Map<String, Object> m = docSummary(book, d);
        Applicability app = book.applicability(d);
        m.put("applicability", Map.of("status", app.status(), "reason", app.reason()));
        m.put("recordedAt", d.recordedAt());
        m.put("taxable", d.taxable());
        m.put("pos", Gstin.STATES.getOrDefault(d.pos(), "?") + " (" + String.format("%02d", d.pos()) + ")");
        m.put("lines", lines(d.lines(), d.pos() == d.supplier().state()));
        m.put("totals", totals(d.lines()));
        Issue w = d.irn() == null && !d.dead() && app.status().equals("REQUIRED") ? book.reportingWindow(d.date(), today()) : null;
        m.put("window", w == null ? Map.of() : Map.of("level", w.level(), "text", w.text()));
        Event irn = d.irn();
        m.put("irn", irn == null ? Map.of() : Map.of("irn", irn.irn(), "ackNo", irn.ackNo(), "ackDt", irn.ackDt(),
                "signatureVerified", irn.signatureVerified(), "recordedAt", irn.at()));
        List<Object> events = new ArrayList<>();
        for (Event e : d.events()) {
            events.add(Map.of("type", e.type(), "at", e.at(), "reason", e.reason(), "remark", e.remark()));
        }
        m.put("events", events);
        m.put("irpFile", d.taxable() && d.buyer().registered() && !d.dead() && irn == null);
        // what is left to credit on each line, for the credit-note form
        List<Object> credit = new ArrayList<>();
        if (!d.docType().equals("CRN")) {
            for (int i = 0; i < d.lines().size(); i++) {
                Line o = d.lines().get(i);
                long q = o.qtyMilli();
                long v = o.taxable();
                for (Document c : book.docs) {
                    if (c.docType().equals("CRN") && c.refId() == d.id() && !c.dead()) {
                        for (Line l : c.lines()) {
                            if (l.origLine() == i) {
                                q -= l.qtyMilli();
                                v -= l.taxable();
                            }
                        }
                    }
                }
                credit.add(Map.of("origLine", i, "description", o.description(), "unit", o.unit(),
                        "qtyLeft", Money.qty(q), "valueLeft", Money.decimal(v).toPlainString()));
            }
        }
        m.put("creditable", credit);
        return m;
    }

    private static List<Object> lines(List<Line> lines, boolean intra) {
        List<Object> out = new ArrayList<>();
        for (Line l : lines) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("description", l.description());
            m.put("lotId", l.lotId());
            m.put("hsn", l.hsn());
            m.put("qty", Money.qty(l.qtyMilli()));
            m.put("unit", l.unit());
            m.put("price", Money.inr(l.pricePaise()));
            m.put("taxable", Money.inr(l.taxable()));
            m.put("rate", Money.rate(l.rateBp()));
            m.put("rateRowId", l.rateRowId());
            m.put("rateCite", l.rateCite());
            m.put("cgst", Money.inr(l.cgst()));
            m.put("sgst", Money.inr(l.sgst()));
            m.put("igst", Money.inr(l.igst()));
            m.put("total", Money.inr(l.total()));
            m.put("intra", intra);
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> totals(List<Line> lines) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("taxable", Money.inr(lines.stream().mapToLong(Line::taxable).sum()));
        m.put("cgst", Money.inr(lines.stream().mapToLong(Line::cgst).sum()));
        m.put("sgst", Money.inr(lines.stream().mapToLong(Line::sgst).sum()));
        m.put("igst", Money.inr(lines.stream().mapToLong(Line::igst).sum()));
        m.put("total", Money.inr(lines.stream().mapToLong(Line::total).sum()));
        return m;
    }

    private static Map<String, Object> computed(Book book, Book.Computed c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("docType", c.docType());
        m.put("kind", c.docType().equals("INV") ? "Tax invoice" : c.docType().equals("BOS") ? "Bill of supply"
                : c.taxable() ? "Credit note" : "Credit note (exempt supply)");
        m.put("ok", c.ok());
        m.put("pos", c.pos());
        boolean intra = c.pos() == book.settings.supplier().state();
        m.put("intra", intra);
        m.put("lines", lines(c.lines(), intra));
        m.put("totals", totals(c.lines()));
        m.put("applicability", Map.of("status", c.applicability().status(), "reason", c.applicability().reason()));
        List<Object> issues = new ArrayList<>();
        for (Issue i : c.issues()) {
            issues.add(Map.of("level", i.level(), "text", i.text()));
        }
        m.put("issues", issues);
        return m;
    }

    // ---------- plumbing

    // A page on another site could otherwise POST to this loopback port from the owner's browser.
    private static boolean sameOrigin(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        String host = ex.getRequestHeaders().getFirst("Host");
        if (origin == null) {
            return true;
        }
        return host != null && (origin.equals("http://" + host) || origin.equals("https://" + host));
    }

    private static Map<String, Object> body(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY) {
                    throw new IllegalArgumentException("request body too large");
                }
            }
            String s = out.toString(StandardCharsets.UTF_8);
            return s.isBlank() ? new HashMap<>() : Json.parseObject(s);
        }
    }

    static Map<String, String> query(String raw) {
        Map<String, String> q = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return q;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            String v = eq < 0 ? "" : part.substring(eq + 1);
            q.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return q;
    }

    private static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", Json.write(body));
    }

    private static void sendError(HttpExchange ex, int status, String message) throws IOException {
        sendJson(ex, status, Map.of("error", message == null ? "error" : message));
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        send(ex, status, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        var h = ex.getResponseHeaders();
        h.set("Content-Type", type);
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Cache-Control", "no-store");
        h.set("X-Frame-Options", "DENY");
        boolean head = "HEAD".equals(ex.getRequestMethod());
        ex.sendResponseHeaders(status, head ? -1 : body.length);
        if (!head) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
