package openmsme.fpoinv.domain;

import static openmsme.fpoinv.domain.Fixtures.NOW;
import static openmsme.fpoinv.domain.Fixtures.TODAY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Lot;
import openmsme.fpoinv.domain.Model.Settings;

/** Risk 4: an IRN attached to the wrong invoice, or a reply that was altered. */
class SignedTest {

    private static Book bookWithInvoice() {
        Book b = Fixtures.book(6_00_00_000L);
        Fixtures.riceRates(b);
        Lot l = b.saveLot("", Fixtures.lot("10063020", "400", "BAG", "10", true));
        b.issue(b.computeSale("B1", TODAY, null, List.of(Fixtures.line(l.id(), "37", "523.35")), TODAY), "", NOW);
        return b;
    }

    @Test
    void aMatchingReplyIsRecordedAndTheDocumentShowsTheIrn() {
        Book b = bookWithInvoice();
        Document d = b.doc(1);
        String qr = Fixtures.jwt(Fixtures.qrFields(d), Fixtures.KEY.getPrivate());
        b.recordIrn(1, Fixtures.reply(qr, "2026-12-28 10:30:00"), NOW);
        assertEquals("IRN", b.status(d));
        assertFalse(d.irn().signatureVerified());
        String html = Printer.html(d, b.status(d), b.applicability(d));
        assertTrue(html.contains(Fixtures.IRN));
        assertTrue(html.contains("<svg"));
        assertTrue(html.contains("not checked here"));
        assertThrows(IllegalStateException.class, () -> b.recordIrn(1, Fixtures.reply(qr, "2026-12-28 10:30:00"), NOW));
    }

    @Test
    void aReplyForAnotherTotalOrNumberIsRefusedAndNamesTheField() {
        Book b = bookWithInvoice();
        Document d = b.doc(1);
        Map<String, Object> q = Fixtures.qrFields(d);
        q.put("TotInvVal", new BigDecimal("20332.16"));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> b.recordIrn(1, Fixtures.reply(Fixtures.jwt(q, Fixtures.KEY.getPrivate()), "2026-12-28 10:30:00"), NOW));
        assertTrue(e.getMessage().contains("TotInvVal"));
        Map<String, Object> q2 = Fixtures.qrFields(d);
        q2.put("DocNo", "TI/2");
        e = assertThrows(IllegalStateException.class,
                () -> b.recordIrn(1, Fixtures.reply(Fixtures.jwt(q2, Fixtures.KEY.getPrivate()), "2026-12-28 10:30:00"), NOW));
        assertTrue(e.getMessage().contains("DocNo"));
        assertTrue(d.irn() == null);
    }

    @Test
    void withTheKeyOnFileTheSignatureIsCheckedAndATamperedQrIsRefused() throws Exception {
        Book b = bookWithInvoice();
        b.saveSettings(new Settings(b.settings.supplier(), b.settings.highestTurnover(), null, "TI/", "BS/", "CN/", Fixtures.pem()));
        Document d = b.doc(1);
        String good = Fixtures.jwt(Fixtures.qrFields(d), Fixtures.KEY.getPrivate());
        // same fields, signed by some other key
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        String forged = Fixtures.jwt(Fixtures.qrFields(d), g.generateKeyPair().getPrivate());
        assertThrows(IllegalStateException.class, () -> b.recordIrn(1, Fixtures.reply(forged, "2026-12-28 10:30:00"), NOW));
        // the payload of a good token swapped for another: the signature no longer matches
        String[] p = good.split("\\.");
        String other = Base64.getUrlEncoder().withoutPadding().encodeToString(new String(Base64.getUrlDecoder().decode(p[1])).replace("NIC", "NIX").getBytes());
        assertThrows(IllegalStateException.class, () -> b.recordIrn(1, Fixtures.reply(p[0] + "." + other + "." + p[2], "2026-12-28 10:30:00"), NOW));
        b.recordIrn(1, Fixtures.reply(good, "2026-12-28 10:30:00"), NOW);
        assertTrue(d.irn().signatureVerified());
    }

    @Test
    void repliesThatAreNotRepliesAreRefusedLoudly() {
        assertThrows(IllegalArgumentException.class, () -> Signed.parseResponse("not json"));
        assertThrows(IllegalArgumentException.class, () -> Signed.parseResponse("{\"Status\":\"0\",\"ErrorDetails\":[{\"ErrorCode\":\"2150\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> Signed.parseResponse("{\"Irn\":\"abc\",\"AckNo\":\"1\"}"));
        assertThrows(IllegalArgumentException.class, () -> Signed.decodeQr("only.two"));
    }

    @Test
    void cancellationOnlyInsideTheWindowAndNeverOverACreditNote() {
        Book b = bookWithInvoice();
        Document d = b.doc(1);
        b.recordIrn(1, Fixtures.reply(Fixtures.jwt(Fixtures.qrFields(d), Fixtures.KEY.getPrivate()), "2026-12-27 10:30:00"), NOW);
        assertThrows(IllegalStateException.class, () -> b.recordCancel(1, "2", "typo in price", NOW),
                "24 hours 30 minutes after the acknowledgement");
        b.recordCancel(1, "2", "typo in price", Fixtures.NOW.minusHours(1));
        assertEquals("CANCELLED", b.status(d));
        assertThrows(IllegalStateException.class, () -> b.recordCancel(1, "2", "again", NOW));
        assertThrows(IllegalStateException.class, () -> Irp.payload(d, b.params));
    }

    @Test
    void aCreditNoteBlocksCancellingItsInvoice() {
        Book b = bookWithInvoice();
        Document d = b.doc(1);
        b.recordIrn(1, Fixtures.reply(Fixtures.jwt(Fixtures.qrFields(d), Fixtures.KEY.getPrivate()), "2026-12-28 10:30:00"), NOW);
        b.issue(b.computeCredit(1, TODAY, List.of(new Book.CreditLine(0, 1000, 52335)), TODAY), "", NOW);
        assertThrows(IllegalStateException.class, () -> b.recordCancel(1, "3", "order cancelled", NOW));
    }
}
