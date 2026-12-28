package openmsme.fpoinv.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Line;
import openmsme.fpoinv.domain.Model.Params;
import openmsme.fpoinv.domain.Model.Party;

/**
 * The e-invoice JSON the owner uploads to the IRP (through a GSP, an ERP or the IRP's own offline tool).
 * This is the only file that knows the field layout. It uses the field names of the e-invoice schema
 * (FORM GST INV-01) for a domestic B2B supply of goods; the IRP validates the file on upload and refuses
 * one it does not accept, so a layout error shows up there and never as a silently wrong IRN.
 */
public final class Irp {

    private Irp() {
    }

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    public static String date(LocalDate d) {
        return d == null ? "" : d.format(DMY);
    }

    /** The schema version written, by document date: 1.2 from the date under Settings, 1.1 before. */
    public static String version(LocalDate d, Params p) {
        return d.isBefore(p.schema12From()) ? "1.1" : "1.2";
    }

    public static Map<String, Object> payload(Document d, Params p) {
        if (!d.taxable() || !d.buyer().registered()) {
            throw new IllegalStateException(d.number() + " is not reported to the IRP: " + (d.taxable() ? "the buyer has no GSTIN" : "e-invoicing does not cover exempt supplies"));
        }
        if (d.dead()) {
            throw new IllegalStateException(d.number() + " is cancelled or void");
        }
        if (d.irn() != null) {
            throw new IllegalStateException(d.number() + " already has an IRN; uploading it again would be refused as a duplicate");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Version", version(d.date(), p));
        m.put("TranDtls", obj("TaxSch", "GST", "SupTyp", "B2B", "RegRev", "N", "IgstOnIntra", "N"));
        m.put("DocDtls", obj("Typ", d.docType(), "No", d.number(), "Dt", date(d.date())));
        m.put("SellerDtls", party(d.supplier(), null));
        m.put("BuyerDtls", party(d.buyer(), String.format("%02d", d.pos())));
        List<Object> items = new ArrayList<>();
        BigDecimal zero = Money.decimal(0);
        int n = 1;
        for (Line l : d.lines()) {
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("SlNo", String.valueOf(n++));
            it.put("PrdDesc", clip(l.description(), 300));
            it.put("IsServc", "N");
            it.put("HsnCd", l.hsn());
            it.put("Qty", BigDecimal.valueOf(l.qtyMilli(), 3));
            it.put("Unit", l.unit());
            it.put("UnitPrice", Money.decimal(l.pricePaise()));
            it.put("TotAmt", Money.decimal(l.taxable()));
            it.put("Discount", zero);
            it.put("AssAmt", Money.decimal(l.taxable()));
            it.put("GstRt", BigDecimal.valueOf(l.rateBp(), 2));
            it.put("IgstAmt", Money.decimal(l.igst()));
            it.put("CgstAmt", Money.decimal(l.cgst()));
            it.put("SgstAmt", Money.decimal(l.sgst()));
            it.put("CesRt", zero);
            it.put("CesAmt", zero);
            it.put("OthChrg", zero);
            it.put("TotItemVal", Money.decimal(l.total()));
            items.add(it);
        }
        m.put("ItemList", items);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("AssVal", Money.decimal(d.taxableTotal()));
        v.put("CgstVal", Money.decimal(d.cgst()));
        v.put("SgstVal", Money.decimal(d.sgst()));
        v.put("IgstVal", Money.decimal(d.igst()));
        v.put("CesVal", zero);
        v.put("StCesVal", zero);
        v.put("Discount", zero);
        v.put("OthChrg", zero);
        v.put("RndOffAmt", zero);
        v.put("TotInvVal", Money.decimal(d.total()));
        m.put("ValDtls", v);
        if (d.docType().equals("CRN")) {
            m.put("RefDtls", obj("InvRm", clip("Credit note against " + d.refNumber(), 100),
                    "PrecDocDtls", List.of(obj("InvNo", d.refNumber(), "InvDt", date(d.refDate())))));
        }
        return m;
    }

    private static Map<String, Object> party(Party p, String pos) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("Gstin", p.gstin());
        m.put("LglNm", clip(p.legalName(), 100));
        if (!p.tradeName().isEmpty()) {
            m.put("TrdNm", clip(p.tradeName(), 100));
        }
        if (pos != null) {
            m.put("Pos", pos);
        }
        m.put("Addr1", clip(p.addr1(), 100));
        if (!p.addr2().isEmpty()) {
            m.put("Addr2", clip(p.addr2(), 100));
        }
        m.put("Loc", clip(p.loc(), 50));
        m.put("Pin", Integer.parseInt(p.pin()));
        m.put("Stcd", String.format("%02d", p.state()));
        return m;
    }

    private static Map<String, Object> obj(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String clip(String s, int n) {
        String t = String.join(" ", s.trim().split("\\s+"));
        return t.length() > n ? t.substring(0, n) : t;
    }
}
