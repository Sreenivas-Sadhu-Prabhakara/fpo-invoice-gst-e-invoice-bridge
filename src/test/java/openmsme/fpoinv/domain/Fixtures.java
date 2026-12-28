package openmsme.fpoinv.domain;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Lot;
import openmsme.fpoinv.domain.Model.Pack;
import openmsme.fpoinv.domain.Model.Party;
import openmsme.fpoinv.domain.Model.RateRow;
import openmsme.fpoinv.domain.Model.Settings;

/** Made-up test data: every name, GSTIN and figure here is invented. */
public final class Fixtures {

    private Fixtures() {
    }

    public static final LocalDate TODAY = LocalDate.of(2026, 12, 28);
    public static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 28, 11, 0, 0);

    /** Appends the correct check character to fourteen characters. */
    public static String gstin(String first14) {
        String chars = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (char c : chars.toCharArray()) {
            if (Gstin.checksumOk(first14 + c)) {
                return first14 + c;
            }
        }
        throw new AssertionError();
    }

    public static final String FPO = gstin("29AAFCK1234M1Z");
    public static final String MILL = gstin("29AABCM5678Q1Z");
    public static final String TN_BUYER = gstin("33AACCT9012R1Z");

    public static Party party(String gstin, String name) {
        return new Party(gstin, name, "", "12 Market Road", "", "Mandya", "571401", 0);
    }

    /** An FPO in Karnataka with the given highest turnover in rupees (null = not entered). */
    public static Book book(Long turnoverRupees) {
        Book b = new Book();
        b.saveSettings(new Settings(party(FPO, "Kaveri Farmer Producer Company Ltd"),
                turnoverRupees == null ? null : turnoverRupees * 100, null, "TI/", "BS/", "CN/", ""));
        b.saveBuyer("", party(MILL, "Mysuru Food Mills Pvt Ltd"));
        b.saveBuyer("", party(TN_BUYER, "Chennai Institutional Kitchens"));
        return b;
    }

    public static RateRow row(String hsn, Pack pack, int bp) {
        return new RateRow("", hsn, "test goods", pack, bp, RateTable.RATIONALISATION, null,
                bp == 0 ? "Notification 10/2025-Central Tax (Rate)" : "Notification 9/2025-Central Tax (Rate)", "1", "test", null);
    }

    /** Rice rows (nil loose, 5% pre-packaged and labelled), both confirmed. */
    public static void riceRates(Book b) {
        b.saveRate("", row("1006", Pack.NOT_PPL, 0));
        b.saveRate("", row("1006", Pack.PPL, 500));
        for (RateRow r : List.copyOf(b.rates)) {
            b.confirmRate(r.id(), TODAY);
        }
    }

    public static Lot lot(String hsn, String qty, String unit, String pack, boolean ppl) {
        return new Lot("", "Sona masuri rice", hsn, unit, Money.parseQty(qty, "q"), pack, ppl, LocalDate.of(2026, 12, 1), "");
    }

    public static Book.SaleLine line(String lotId, String qty, String price) {
        return new Book.SaleLine(lotId, Money.parseQty(qty, "q"), Money.parseRupees(price, "p"));
    }

    // ---------- a made-up IRP reply, signed with a test key

    public static final KeyPair KEY;

    static {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            KEY = g.generateKeyPair();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    public static String pem() {
        return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder().encodeToString(KEY.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----";
    }

    public static final String IRN = "a".repeat(32) + "0123456789abcdef0123456789abcdef";

    /** The QR fields the IRP would certify for this document; override entries to fake a mismatch. */
    public static Map<String, Object> qrFields(Document d) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("SellerGstin", d.supplier().gstin());
        q.put("BuyerGstin", d.buyer().gstin());
        q.put("DocNo", d.number());
        q.put("DocTyp", d.docType());
        q.put("DocDt", Irp.date(d.date()));
        q.put("TotInvVal", Money.decimal(d.total()));
        q.put("ItemCnt", d.lines().size());
        q.put("MainHsnCode", Signed.mainHsn(d));
        q.put("Irn", IRN);
        q.put("IrnDt", "2026-12-28 10:30:00");
        return q;
    }

    public static String jwt(Map<String, Object> qr, PrivateKey key) {
        try {
            Base64.Encoder e = Base64.getUrlEncoder().withoutPadding();
            String head = e.encodeToString("{\"alg\":\"RS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("data", Json.write(qr));
            body.put("iss", "NIC");
            String payload = e.encodeToString(Json.write(body).getBytes(StandardCharsets.UTF_8));
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initSign(key);
            s.update((head + "." + payload).getBytes(StandardCharsets.US_ASCII));
            return head + "." + payload + "." + e.encodeToString(s.sign());
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
    }

    /** A reply wrapped the way a GSP might wrap it. */
    public static String reply(String signedQr, String ackDt) {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("AckNo", new java.math.BigDecimal("112610012345678"));
        inner.put("AckDt", ackDt);
        inner.put("Irn", IRN);
        inner.put("SignedInvoice", "x.y.z");
        inner.put("SignedQRCode", signedQr);
        inner.put("Status", "ACT");
        return Json.write(Map.of("Status", "1", "Data", Json.write(inner)));
    }
}
