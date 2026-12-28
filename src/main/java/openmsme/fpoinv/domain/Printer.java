package openmsme.fpoinv.domain;

import java.nio.charset.StandardCharsets;

import openmsme.fpoinv.domain.Model.Applicability;
import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Event;
import openmsme.fpoinv.domain.Model.Line;
import openmsme.fpoinv.domain.Model.Party;

/**
 * The printable document. The page layout is this tool's own, not a prescribed form; it carries the
 * particulars the tool knows of (Rule 46 for a tax invoice, Rule 49 for a bill of supply) and the IRP's
 * signed QR code drawn from the text the IRP returned.
 */
public final class Printer {

    private Printer() {
    }

    public static String html(Document d, String status, Applicability app) {
        StringBuilder b = new StringBuilder();
        b.append("<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'self'; base-uri 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; form-action 'self'\">")
                .append("<title>").append(esc(d.kindLabel() + " " + d.number())).append("</title>")
                .append("<link rel=\"icon\" href=\"/assets/favicon.svg\" type=\"image/svg+xml\">")
                .append("<link rel=\"stylesheet\" href=\"/assets/style.css\"><link rel=\"stylesheet\" href=\"/assets/accent.css\">")
                .append("<link rel=\"stylesheet\" href=\"/assets/app.css\"></head><body class=\"sheet\"><main class=\"wrap\">");
        b.append("<p class=\"noprint\"><button class=\"btn primary\" type=\"button\" id=\"print\">Print</button></p>");
        switch (status) {
            case "IRN_NEEDED" -> banner(b, "bad", "NOT VALID FOR ISSUE: no IRN recorded yet. " + app.reason());
            case "IRN_UNKNOWN" -> banner(b, "bad", "CHECK BEFORE ISSUE: " + app.reason());
            case "CANCELLED" -> banner(b, "bad", "CANCELLED: the IRN was cancelled on the IRP (" + d.last("CANCEL").reason() + "). Not a valid document.");
            case "VOID" -> banner(b, "bad", "VOID: never reported to the IRP, so never a valid invoice. " + d.last("VOID").remark());
            default -> { }
        }
        b.append("<h1>").append(esc(d.kindLabel().toUpperCase())).append("</h1>");
        b.append("<table class=\"meta\"><tr><th>Number</th><td>").append(esc(d.number())).append("</td></tr>")
                .append("<tr><th>Date</th><td>").append(esc(Irp.date(d.date()))).append("</td></tr>")
                .append("<tr><th>Place of supply</th><td>").append(esc(state(d.pos()))).append("</td></tr>");
        if (d.taxable()) {
            b.append("<tr><th>Tax payable on reverse charge</th><td>No</td></tr>");
        }
        if (d.docType().equals("CRN")) {
            b.append("<tr><th>Against</th><td>").append(esc(d.refNumber() + " dated " + Irp.date(d.refDate()))).append("</td></tr>");
        }
        b.append("</table>");
        b.append("<div class=\"parties\">");
        party(b, "Supplier", d.supplier());
        party(b, d.docType().equals("CRN") ? "Recipient" : "Buyer (bill to)", d.buyer());
        b.append("</div>");

        b.append("<div class=\"tablewrap\" tabindex=\"0\"><table class=\"index\"><thead><tr><th>Sl</th><th>Description</th><th>HSN</th><th>Qty</th><th>Price per unit (Rs)</th><th>Value (Rs)</th>");
        boolean intra = d.pos() == d.supplier().state();
        if (d.taxable()) {
            b.append("<th>Rate</th>").append(intra ? "<th>CGST (Rs)</th><th>SGST (Rs)</th>" : "<th>IGST (Rs)</th>").append("<th>Total (Rs)</th>");
        }
        b.append("</tr></thead><tbody>");
        int n = 1;
        for (Line l : d.lines()) {
            b.append("<tr><td>").append(n++).append("</td><td>").append(esc(l.description())).append("</td><td>")
                    .append(esc(l.hsn())).append("</td><td class=\"num\">").append(esc(Money.qty(l.qtyMilli()) + " " + l.unit()))
                    .append("</td><td class=\"num\">").append(Money.inr(l.pricePaise())).append("</td><td class=\"num\">")
                    .append(Money.inr(l.taxable())).append("</td>");
            if (d.taxable()) {
                b.append("<td class=\"num\">").append(Money.rate(l.rateBp())).append("%</td>");
                if (intra) {
                    b.append("<td class=\"num\">").append(Money.inr(l.cgst())).append("</td><td class=\"num\">").append(Money.inr(l.sgst())).append("</td>");
                } else {
                    b.append("<td class=\"num\">").append(Money.inr(l.igst())).append("</td>");
                }
                b.append("<td class=\"num\">").append(Money.inr(l.total())).append("</td>");
            }
            b.append("</tr>");
        }
        b.append("</tbody></table></div>");
        b.append("<table class=\"meta totals\"><tr><th>Total value</th><td class=\"num\">Rs ").append(Money.inr(d.taxableTotal())).append("</td></tr>");
        if (d.taxable()) {
            if (intra) {
                b.append("<tr><th>CGST</th><td class=\"num\">Rs ").append(Money.inr(d.cgst())).append("</td></tr>")
                        .append("<tr><th>SGST</th><td class=\"num\">Rs ").append(Money.inr(d.sgst())).append("</td></tr>");
            } else {
                b.append("<tr><th>IGST</th><td class=\"num\">Rs ").append(Money.inr(d.igst())).append("</td></tr>");
            }
        }
        b.append("<tr><th>").append(d.docType().equals("CRN") ? "Total credited" : "Invoice total")
                .append("</th><td class=\"num\"><strong>Rs ").append(Money.inr(d.total())).append("</strong></td></tr></table>");

        b.append("<p class=\"legend\">Rate basis: ");
        n = 1;
        for (Line l : d.lines()) {
            b.append(n > 1 ? "; " : "").append("line ").append(n++).append(" ").append(Money.rate(l.rateBp())).append("% under ").append(esc(l.rateCite()));
        }
        b.append(".");
        if (!d.taxable()) {
            b.append(" Supply of goods exempt from GST: bill of supply, no tax charged.");
        }
        b.append("</p>");
        if (!d.note().isEmpty()) {
            b.append("<p>").append(esc(d.note())).append("</p>");
        }

        Event irn = d.irn();
        if (irn != null) {
            b.append("<div class=\"irn\"><div class=\"qr\">").append(Qr.encode(irn.signedQr().getBytes(StandardCharsets.UTF_8)).svg())
                    .append("</div><table class=\"meta\"><tr><th>IRN</th><td class=\"mono\">").append(esc(irn.irn())).append("</td></tr>")
                    .append("<tr><th>Ack No</th><td>").append(esc(irn.ackNo())).append("</td></tr>")
                    .append("<tr><th>Ack date</th><td>").append(esc(irn.ackDt())).append("</td></tr>")
                    .append("<tr><th>QR signature</th><td>").append(irn.signatureVerified()
                            ? "checked against the IRP public key on file"
                            : "not checked here (no IRP public key on file); the QR's contents were checked against this document")
                    .append("</td></tr></table></div>");
        }
        b.append("<p class=\"sign\">Signature of the supplier or authorised representative</p>");
        b.append("<p class=\"legend\">Prepared with the Open MSME FPO Invoice + GST E-Invoice Bridge. This page layout is the tool's own and not a prescribed form: check that it carries every particular Rule 46 (tax invoice) or Rule 49 (bill of supply) of the CGST Rules requires of you.</p>");
        b.append("</main><script src=\"/assets/print.js\"></script></body></html>");
        return b.toString();
    }

    private static void banner(StringBuilder b, String cls, String text) {
        b.append("<p class=\"verdict ").append(cls).append("\">").append(esc(text)).append("</p>");
    }

    private static void party(StringBuilder b, String title, Party p) {
        b.append("<div class=\"party\"><h2>").append(esc(title)).append("</h2><p><strong>").append(esc(p.legalName()))
                .append("</strong>");
        if (!p.tradeName().isEmpty()) {
            b.append("<br>").append(esc(p.tradeName()));
        }
        b.append("<br>").append(esc(p.addr1()));
        if (!p.addr2().isEmpty()) {
            b.append("<br>").append(esc(p.addr2()));
        }
        b.append("<br>").append(esc(p.loc() + " " + p.pin())).append("<br>").append(esc(state(p.state())))
                .append("<br>GSTIN: ").append(p.registered() ? esc(p.gstin()) : "unregistered").append("</p></div>");
    }

    static String state(int code) {
        return Gstin.STATES.getOrDefault(code, "?") + " (" + String.format("%02d", code) + ")";
    }

    public static String esc(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) {
            switch (c) {
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '&' -> b.append("&amp;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }
}
