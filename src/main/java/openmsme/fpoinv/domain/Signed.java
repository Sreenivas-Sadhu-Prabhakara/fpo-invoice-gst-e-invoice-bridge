package openmsme.fpoinv.domain;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.spec.X509EncodedKeySpec;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Line;

/**
 * Reads the IRP's reply that the owner pastes back, decodes the signed QR code, checks every field the IRP
 * certified against the document, and (when the IRP's public key is on file) checks the RS256 signature.
 * The tool cannot make an IRN or a signed QR: both come only from the IRP.
 */
public final class Signed {

    private Signed() {
    }

    public record Response(String irn, String ackNo, String ackDt, String signedQr) {
    }

    public record QrData(String sellerGstin, String buyerGstin, String docNo, String docTyp, String docDt,
            String totInvVal, String itemCnt, String mainHsnCode, String irn, String irnDt) {
    }

    /** Accepts the bare reply or one wrapped by a GSP in Data / data / result (object or JSON string); keys in any case. */
    public static Response parseResponse(String raw) {
        Map<String, Object> obj;
        try {
            obj = Json.parseObject(raw == null ? "" : raw.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("the IRP reply is not JSON: " + e.getMessage());
        }
        for (int depth = 0; depth < 3 && field(obj, "Irn").isEmpty(); depth++) {
            Map<String, Object> inner = null;
            for (Map.Entry<String, Object> e : obj.entrySet()) {
                String k = e.getKey().toLowerCase();
                if (k.equals("data") || k.equals("result")) {
                    inner = asObject(e.getValue());
                }
            }
            if (inner == null) {
                break;
            }
            obj = inner;
        }
        Response r = new Response(field(obj, "Irn").toLowerCase(), field(obj, "AckNo"), field(obj, "AckDt"),
                field(obj, "SignedQRCode"));
        if (r.irn().isEmpty()) {
            throw new IllegalArgumentException("no Irn in the reply: paste the whole reply the IRP gave for this document");
        }
        if (!r.irn().matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("the Irn '" + r.irn() + "' is not the 64-character hash the IRP issues");
        }
        if (!r.ackNo().matches("[0-9]{6,20}")) {
            throw new IllegalArgumentException("the AckNo '" + r.ackNo() + "' is not an acknowledgement number");
        }
        try {
            LocalDateTime.parse(r.ackDt(), Book.STAMP);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("the AckDt '" + r.ackDt() + "' is not in the IRP's YYYY-MM-DD hh:mm:ss form");
        }
        if (r.signedQr().isEmpty()) {
            throw new IllegalArgumentException("no SignedQRCode in the reply: it is the text the invoice's QR code must carry");
        }
        return r;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object v) {
        if (v instanceof Map) {
            return (Map<String, Object>) v;
        }
        if (v instanceof String s) {
            try {
                return Json.parseObject(s);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        return null;
    }

    private static String field(Map<String, Object> obj, String name) {
        for (Map.Entry<String, Object> e : obj.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                Object v = e.getValue();
                if (v instanceof String s) {
                    return s.trim();
                }
                if (v instanceof BigDecimal b) {
                    return b.toPlainString();
                }
            }
        }
        return "";
    }

    /** The payload of the signed QR token (a JWT), read without checking the signature. */
    public static QrData decodeQr(String token) {
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("the signed QR is not a signed token (three parts separated by dots)");
        }
        Map<String, Object> outer;
        try {
            outer = Json.parseObject(new String(b64(parts[1]), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("the signed QR's payload is not readable: " + e.getMessage());
        }
        Object d = outer.get("data");
        Map<String, Object> q = d == null ? outer : asObject(d);
        if (q == null) {
            throw new IllegalArgumentException("the signed QR's data member is not the IRP's QR fields");
        }
        return new QrData(field(q, "SellerGstin"), field(q, "BuyerGstin"), field(q, "DocNo"), field(q, "DocTyp"),
                field(q, "DocDt"), field(q, "TotInvVal"), field(q, "ItemCnt"), field(q, "MainHsnCode"),
                field(q, "Irn"), field(q, "IrnDt"));
    }

    private static byte[] b64(String s) {
        try {
            return Base64.getUrlDecoder().decode(s.replace("=", ""));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("a part of the signed token is not base64url");
        }
    }

    /** The HSN of the line with the highest taxable value: the QR's MainHsnCode. */
    public static String mainHsn(Document d) {
        return d.lines().stream().max(Comparator.comparingLong(Line::taxable)).map(Line::hsn).orElse("");
    }

    /**
     * Compares what the IRP certified with the document. Any difference means the reply is for another
     * document, or the document was changed after it was reported. Returns the differences, empty when none.
     */
    public static List<String> crossCheck(Document d, Response r, QrData q) {
        List<String> out = new ArrayList<>();
        eq(out, "SellerGstin", q.sellerGstin(), d.supplier().gstin());
        eq(out, "BuyerGstin", q.buyerGstin(), d.buyer().gstin());
        eq(out, "DocNo", q.docNo(), d.number());
        eq(out, "DocTyp", q.docTyp(), d.docType());
        eq(out, "DocDt", q.docDt(), Irp.date(d.date()));
        eq(out, "Irn", q.irn(), r.irn());
        BigDecimal total;
        try {
            total = new BigDecimal(q.totInvVal());
        } catch (NumberFormatException e) {
            total = null;
        }
        if (total == null || total.compareTo(Money.decimal(d.total())) != 0) {
            out.add("TotInvVal in the signed QR is '" + q.totInvVal() + "' but the document total is " + Money.decimal(d.total()) + ".");
        }
        if (!q.itemCnt().equals(String.valueOf(d.lines().size()))) {
            out.add("ItemCnt in the signed QR is '" + q.itemCnt() + "' but the document has " + d.lines().size() + " lines.");
        }
        if (!q.mainHsnCode().isEmpty() && !q.mainHsnCode().equals(mainHsn(d))) {
            out.add("MainHsnCode in the signed QR is " + q.mainHsnCode() + " but the document's largest line is HSN " + mainHsn(d) + ".");
        }
        return out;
    }

    private static void eq(List<String> out, String name, String got, String want) {
        if (!got.trim().equalsIgnoreCase(want.trim())) {
            out.add(name + " in the signed QR is '" + got + "' but the document has '" + want + "'.");
        }
    }

    /** Reads the IRP's public key, as a PEM public key or a PEM / DER certificate. */
    public static PublicKey publicKey(String pem) {
        String t = pem.trim();
        try {
            if (t.contains("BEGIN CERTIFICATE")) {
                return CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(t.getBytes(StandardCharsets.US_ASCII))).getPublicKey();
            }
            String body = t.replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(body)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalArgumentException("the IRP public key could not be read (paste the PEM text from the e-invoice portal): " + e.getMessage());
        }
    }

    /** Checks the token's RS256 signature; throws when it does not match. */
    public static void verify(String token, PublicKey key) {
        String[] parts = token.trim().split("\\.", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("not a signed token");
        }
        String alg = field(Json.parseObject(new String(b64(parts[0]), StandardCharsets.UTF_8)), "alg");
        if (!alg.equals("RS256")) {
            throw new IllegalStateException("the signed QR is signed with '" + alg + "', not RS256");
        }
        boolean ok;
        try {
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(key);
            s.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            ok = s.verify(b64(parts[2]));
        } catch (GeneralSecurityException e) {
            ok = false;
        }
        if (!ok) {
            throw new IllegalStateException("the signature on the signed QR does not match the IRP key on file: it was not signed by that key, or it was altered");
        }
    }
}
