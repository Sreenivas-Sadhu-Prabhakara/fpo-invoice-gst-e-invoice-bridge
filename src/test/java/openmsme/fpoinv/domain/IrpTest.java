package openmsme.fpoinv.domain;

import static openmsme.fpoinv.domain.Fixtures.NOW;
import static openmsme.fpoinv.domain.Fixtures.TODAY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Lot;

/** The IRP file: its sums agree with the document, and documents that do not go to the IRP have no file. */
class IrpTest {

    @SuppressWarnings("unchecked")
    @Test
    void payloadSumsAgreeWithTheDocument() {
        Book b = Fixtures.book(6_00_00_000L);
        Fixtures.riceRates(b);
        Lot l = b.saveLot("", Fixtures.lot("10063020", "400", "BAG", "10", true));
        Document d = b.issue(b.computeSale("B2", TODAY, null,
                List.of(Fixtures.line(l.id(), "37", "523.35"), Fixtures.line(l.id(), "2.5", "10")), TODAY), "", NOW);
        Map<String, Object> p = Irp.payload(d, b.params);
        assertEquals("1.1", p.get("Version"));
        Map<String, Object> doc = (Map<String, Object>) p.get("DocDtls");
        assertEquals("INV", doc.get("Typ"));
        assertEquals("TI/1", doc.get("No"));
        assertEquals("28/12/2026", doc.get("Dt"));
        Map<String, Object> buyer = (Map<String, Object>) p.get("BuyerDtls");
        assertEquals("33", buyer.get("Pos"));
        assertEquals(571401, buyer.get("Pin"));
        List<Object> items = (List<Object>) p.get("ItemList");
        BigDecimal sum = BigDecimal.ZERO;
        for (Object o : items) {
            Map<String, Object> it = (Map<String, Object>) o;
            assertEquals("N", it.get("IsServc"));
            BigDecimal tot = ((BigDecimal) it.get("AssAmt")).add((BigDecimal) it.get("IgstAmt"))
                    .add((BigDecimal) it.get("CgstAmt")).add((BigDecimal) it.get("SgstAmt"));
            assertEquals(0, tot.compareTo((BigDecimal) it.get("TotItemVal")));
            sum = sum.add((BigDecimal) it.get("TotItemVal"));
        }
        Map<String, Object> val = (Map<String, Object>) p.get("ValDtls");
        assertEquals(0, sum.compareTo((BigDecimal) val.get("TotInvVal")));
        assertEquals(Money.decimal(d.total()), val.get("TotInvVal"));
        assertEquals(new BigDecimal("5.00"), ((Map<String, Object>) items.get(0)).get("GstRt"));
        assertEquals(new BigDecimal("2.500"), ((Map<String, Object>) items.get(1)).get("Qty"));
        // written as plain decimals, never in exponent form
        String json = Json.write(p);
        assertEquals(-1, json.indexOf("E+"));
    }

    @Test
    void schemaVersionFollowsTheDocumentDate() {
        assertEquals("1.1", Irp.version(LocalDate.of(2026, 12, 31), Model.Params.defaults()));
        assertEquals("1.2", Irp.version(LocalDate.of(2027, 1, 1), Model.Params.defaults()));
    }

    @Test
    void aBillOfSupplyHasNoIrpFileAndACreditNoteCarriesItsOriginal() {
        Book b = Fixtures.book(6_00_00_000L);
        Fixtures.riceRates(b);
        Lot loose = b.saveLot("", Fixtures.lot("10063020", "100", "QTL", "50", false));
        Lot packed = b.saveLot("", Fixtures.lot("10063020", "400", "BAG", "10", true));
        Document bos = b.issue(b.computeSale("B1", TODAY, null, List.of(Fixtures.line(loose.id(), "10", "3200")), TODAY), "", NOW);
        assertThrows(IllegalStateException.class, () -> Irp.payload(bos, b.params));
        Document inv = b.issue(b.computeSale("B1", TODAY, null, List.of(Fixtures.line(packed.id(), "10", "520")), TODAY), "", NOW);
        Document cn = b.issue(b.computeCredit(inv.id(), TODAY, List.of(new Book.CreditLine(0, 0, 10000)), TODAY), "", NOW);
        @SuppressWarnings("unchecked")
        Map<String, Object> ref = (Map<String, Object>) Irp.payload(cn, b.params).get("RefDtls");
        assertEquals("[{InvNo=TI/1, InvDt=28/12/2026}]", ref.get("PrecDocDtls").toString());
        Document bosCredit = b.issue(b.computeCredit(bos.id(), TODAY, List.of(new Book.CreditLine(0, 1000, 320000)), TODAY), "", NOW);
        assertEquals("NOT_REQUIRED", b.applicability(bosCredit).status());
        assertThrows(IllegalStateException.class, () -> Irp.payload(bosCredit, b.params));
    }
}
