package openmsme.fpoinv.domain;

import static openmsme.fpoinv.domain.Fixtures.NOW;
import static openmsme.fpoinv.domain.Fixtures.TODAY;
import static openmsme.fpoinv.domain.Fixtures.book;
import static openmsme.fpoinv.domain.Fixtures.line;
import static openmsme.fpoinv.domain.Fixtures.lot;
import static openmsme.fpoinv.domain.Fixtures.riceRates;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Lot;
import openmsme.fpoinv.domain.Model.Pack;
import openmsme.fpoinv.domain.Model.RateRow;
import openmsme.fpoinv.domain.Model.Settings;

class BookTest {

    private static final long SIX_CRORE = 6_00_00_000L;

    private static boolean has(Book.Computed c, String level, String text) {
        return c.issues().stream().anyMatch(i -> i.level().equals(level) && i.text().contains(text));
    }

    private static Document sell(Book b, String buyer, String lotId, String qty, String price, LocalDate date) {
        return b.issue(b.computeSale(buyer, date, null, List.of(line(lotId, qty, price)), TODAY), "", NOW);
    }

    // ---------------------------------------------------------------- risk 1: missing or unchecked rate

    @Test
    void aLotWithNoRateRowCannotBeIssuedAndIsNotTreatedAsExempt() {
        Book b = book(SIX_CRORE);
        Lot l = b.saveLot("", lot("07131000", "50", "QTL", "50", false));
        Book.Computed c = b.computeSale("B1", TODAY, null, List.of(line(l.id(), "10", "6500")), TODAY);
        assertFalse(c.ok());
        assertTrue(has(c, "error", "Not in this tool's rate table"));
        assertTrue(c.lines().isEmpty(), "no line is priced at a made-up nil rate");
        assertThrows(IllegalStateException.class, () -> b.issue(c, "", NOW));
        assertTrue(b.docs.isEmpty());
    }

    @Test
    void anUnconfirmedRateKeepsTheDocumentADraft() {
        Book b = book(SIX_CRORE);
        b.saveRate("", Fixtures.row("1006", Pack.PPL, 500));
        Lot l = b.saveLot("", lot("10063020", "100", "BAG", "25", true));
        Book.Computed c = b.computeSale("B1", TODAY, null, List.of(line(l.id(), "10", "1450")), TODAY);
        assertTrue(has(c, "error", "DRAFT: rate row R1"));
        assertThrows(IllegalStateException.class, () -> b.issue(c, "", NOW));
        b.confirmRate("R1", TODAY);
        assertTrue(b.computeSale("B1", TODAY, null, List.of(line(l.id(), "10", "1450")), TODAY).ok());
    }

    @Test
    void aRateWithoutItsNotificationCannotBeConfirmed() {
        Book b = book(SIX_CRORE);
        b.saveRate("", new RateRow("", "1006", "Rice", Pack.PPL, 500, RateTable.RATIONALISATION, null, "", "", "", null));
        assertThrows(IllegalStateException.class, () -> b.confirmRate("R1", TODAY));
    }

    @Test
    void editingARateClearsItsConfirmation() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        b.saveRate("R2", Fixtures.row("1006", Pack.PPL, 1800));
        assertFalse(b.rates.get(1).confirmed());
    }

    // ---------------------------------------------------------------- risk 2: the exemption test

    @Test
    void looseRiceGoesOnABillOfSupplyAndPackedRiceIsTaxed() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot loose = b.saveLot("", lot("10063020", "200", "QTL", "50", false));
        Lot packed = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Book.Computed c1 = b.computeSale("B1", TODAY, null, List.of(line(loose.id(), "10", "3200")), TODAY);
        assertEquals("BOS", c1.docType());
        assertEquals(0, c1.lines().get(0).cgst());
        Book.Computed c2 = b.computeSale("B1", TODAY, null, List.of(line(packed.id(), "10", "520")), TODAY);
        assertEquals("INV", c2.docType());
        assertEquals(500, c2.lines().get(0).rateBp());
    }

    @Test
    void aPackOver25KgCannotBeCalledPrePackagedAndLabelled() {
        Book b = book(SIX_CRORE);
        assertThrows(IllegalArgumentException.class, () -> b.saveLot("", lot("10063020", "10", "BAG", "26", true)));
        assertThrows(IllegalArgumentException.class, () -> b.saveLot("", lot("10063020", "10", "BAG", "0", true)));
    }

    @Test
    void aSmallLabelledPackAnsweredNoIsFlaggedBesideTheResult() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "100", "BAG", "10", false));
        assertNotNull(Book.packWarning(l));
        Book.Computed c = b.computeSale("B1", TODAY, null, List.of(line(l.id(), "1", "520")), TODAY);
        assertTrue(has(c, "warn", "whether or not it carries a brand"));
    }

    @Test
    void mixingTaxableAndExemptLinesIsRefused() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot loose = b.saveLot("", lot("10063020", "200", "QTL", "50", false));
        Lot packed = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Book.Computed c = b.computeSale("B1", TODAY, null,
                List.of(line(loose.id(), "1", "3200"), line(packed.id(), "1", "520")), TODAY);
        assertTrue(has(c, "error", "mixes taxable and nil-rated"));
    }

    // ---------------------------------------------------------------- risk 3: "no IRN needed" when one is

    @Test
    void applicabilityAlwaysCarriesItsRuleAndUnknownIsNotNo() {
        Book unknown = book(null);
        riceRates(unknown);
        Lot l = unknown.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Book.Computed c = unknown.computeSale("B1", TODAY, null, List.of(line(l.id(), "10", "520")), TODAY);
        assertEquals("UNKNOWN", c.applicability().status());
        assertTrue(c.applicability().reason().contains("highest aggregate turnover"));

        Book big = book(SIX_CRORE);
        riceRates(big);
        Lot l2 = big.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Book.Computed c2 = big.computeSale("B1", TODAY, null, List.of(line(l2.id(), "10", "520")), TODAY);
        assertEquals("REQUIRED", c2.applicability().status());
        assertTrue(c2.applicability().reason().contains("Notification 10/2023"));

        Book exact = book(5_00_00_000L);
        riceRates(exact);
        Lot l3 = exact.saveLot("", lot("10063020", "400", "BAG", "10", true));
        assertEquals("NOT_REQUIRED", exact.computeSale("B1", TODAY, null, List.of(line(l3.id(), "10", "520")), TODAY).applicability().status(),
                "exactly Rs 5 crore does not exceed Rs 5 crore");
    }

    @Test
    void billsOfSupplyAndUnregisteredBuyersNeedNoIrnAndSayWhy() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot loose = b.saveLot("", lot("10063020", "200", "QTL", "50", false));
        Book.Computed bos = b.computeSale("B1", TODAY, null, List.of(line(loose.id(), "1", "3200")), TODAY);
        assertEquals("NOT_REQUIRED", bos.applicability().status());
        assertTrue(bos.applicability().reason().contains("FAQ"));
        b.saveBuyer("", new Model.Party("", "Hostel mess", "", "1 Main Road", "", "Mandya", "571401", 29));
        Lot packed = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Book.Computed urp = b.computeSale("B3", TODAY, null, List.of(line(packed.id(), "1", "520")), TODAY);
        assertEquals("NOT_REQUIRED", urp.applicability().status());
        assertTrue(urp.applicability().reason().contains("no GSTIN"));
    }

    @Test
    void anIrnDocumentPrintsAsNotValidUntilTheIrnIsRecorded() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Document d = sell(b, "B1", l.id(), "10", "520", TODAY);
        assertEquals("IRN_NEEDED", b.status(d));
        assertTrue(Printer.html(d, b.status(d), b.applicability(d)).contains("NOT VALID FOR ISSUE"));
    }

    @Test
    void fourDigitHsnIsRefusedWhenLastYearsTurnoverWasAboveFiveCrore() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("1006", "400", "BAG", "10", true));
        assertTrue(has(b.computeSale("B1", TODAY, null, List.of(line(l.id(), "1", "520")), TODAY), "warn", "Enter your AATO"));
        b.saveSettings(new Settings(b.settings.supplier(), b.settings.highestTurnover(), 5_20_00_000_00L, "TI/", "BS/", "CN/", ""));
        assertTrue(has(b.computeSale("B1", TODAY, null, List.of(line(l.id(), "1", "520")), TODAY), "error", "Notification 78/2020"));
        b.saveSettings(new Settings(b.settings.supplier(), b.settings.highestTurnover(), 4_00_00_000_00L, "TI/", "BS/", "CN/", ""));
        assertTrue(b.computeSale("B1", TODAY, null, List.of(line(l.id(), "1", "520")), TODAY).ok());
    }

    @Test
    void theThirtyDayWindowBlocksALateDocumentWhenAatoIsTenCroreOrMore() {
        Book b = book(60_00_00_000L);
        b.saveSettings(new Settings(b.settings.supplier(), b.settings.highestTurnover(), 12_00_00_000_00L, "TI/", "BS/", "CN/", ""));
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Book.Computed late = b.computeSale("B1", TODAY.minusDays(31), null, List.of(line(l.id(), "1", "520")), TODAY);
        assertTrue(has(late, "error", "accepts a document only within 30 days"));
        assertTrue(b.computeSale("B1", TODAY.minusDays(29), null, List.of(line(l.id(), "1", "520")), TODAY).ok());
    }

    @Test
    void aCreditNoteAfterTheSection34DeadlineIsWarnedAbout() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Document inv = sell(b, "B1", l.id(), "40", "350", LocalDate.of(2026, 3, 20));
        // FY 2025-26 supply: the deadline was 30 November 2026
        Book.Computed ok = b.computeCredit(inv.id(), LocalDate.of(2026, 11, 30), List.of(new Book.CreditLine(0, 10_000, 350_000)), TODAY);
        assertFalse(has(ok, "warn", "Section 34(2)"));
        Book.Computed late = b.computeCredit(inv.id(), TODAY, List.of(new Book.CreditLine(0, 10_000, 350_000)), TODAY);
        assertTrue(has(late, "warn", "Section 34(2)"), late.issues().toString());
        assertTrue(has(late, "warn", "2026-11-30"));
    }

    @Test
    void aRenamedPrefixCannotReuseANumberAlreadyGivenOut() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        sell(b, "B1", l.id(), "1", "520", TODAY);
        sell(b, "B1", l.id(), "1", "520", TODAY);
        // the tax invoice series moves to a new prefix and the old one goes to bills of supply
        b.saveSettings(new Settings(b.settings.supplier(), b.settings.highestTurnover(), null, "INV/", "TI/", "CN/", ""));
        Lot loose = b.saveLot("", lot("10063020", "40", "QTL", "50", false));
        Book.Computed bos = b.computeSale("B1", TODAY, null, List.of(line(loose.id(), "1", "3200")), TODAY);
        assertEquals("BOS", bos.docType());
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> b.issue(bos, "", NOW));
        assertTrue(e.getMessage().contains("TI/1 was already used"), e.getMessage());
    }

    @Test
    void theThirtyDayWindowCountsTheDocumentDateAsDayOneAsTheAdvisoryDoes() {
        // GSTN advisory of 5 Nov 2024: an invoice dated 1 April 2025 cannot be reported after 30 April 2025.
        Book b = book(60_00_00_000L);
        b.saveSettings(new Settings(b.settings.supplier(), b.settings.highestTurnover(), 12_00_00_000_00L, "TI/", "BS/", "CN/", ""));
        LocalDate dated = LocalDate.of(2025, 4, 1);
        assertNull(b.reportingWindow(dated, LocalDate.of(2025, 4, 30)));
        Model.Issue may1 = b.reportingWindow(dated, LocalDate.of(2025, 5, 1));
        assertNotNull(may1);
        assertEquals("error", may1.level());
        assertTrue(may1.text().contains("until 2025-04-30"), may1.text());
    }

    // ---------------------------------------------------------------- risk 5: arithmetic on the document

    @Test
    void intraStateSplitsInterStateIsIgst() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        // 37 bags at Rs 523.35 = 19,363.95; 5% = 968.1975 -> CGST 484.10 + SGST 484.10; IGST 968.20
        Book.Computed ka = b.computeSale("B1", TODAY, null, List.of(line(l.id(), "37", "523.35")), TODAY);
        assertEquals(1936395, ka.lines().get(0).taxable());
        assertEquals(48410, ka.lines().get(0).cgst());
        assertEquals(48410, ka.lines().get(0).sgst());
        assertEquals(1936395 + 96820, ka.total());
        Book.Computed tn = b.computeSale("B2", TODAY, null, List.of(line(l.id(), "37", "523.35")), TODAY);
        assertEquals(96820, tn.lines().get(0).igst());
        assertEquals(0, tn.lines().get(0).cgst());
    }

    // ---------------------------------------------------------------- risk 6: history rewritten

    @Test
    void anIssuedDocumentKeepsItsRateWhenTheTableChangesAndTheOwnerIsTold() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Document d = sell(b, "B1", l.id(), "10", "520", TODAY);
        List<String> notes = b.saveRate("R2", Fixtures.row("1006", Pack.PPL, 1800));
        assertEquals(500, b.doc(d.id()).lines().get(0).rateBp());
        assertEquals(1, notes.size());
        assertTrue(notes.get(0).contains("TI/1"));
    }

    @Test
    void aLotCannotBeOversoldAndItsBalanceIsDerived() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "40", "QTL", "50", false));
        sell(b, "B1", l.id(), "30", "3200", TODAY);
        assertEquals(10_000, b.balance(l.id()));
        Book.Computed over = b.computeSale("B1", TODAY, null, List.of(line(l.id(), "6", "3200"), line(l.id(), "5", "3200")), TODAY);
        assertTrue(has(over, "error", "has 10 QTL left; this document takes 11"));
    }

    @Test
    void aSoldLotKeepsItsHsnAndPackAndCannotShrinkBelowSales() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "40", "QTL", "50", false));
        sell(b, "B1", l.id(), "30", "3200", TODAY);
        assertThrows(IllegalStateException.class, () -> b.saveLot(l.id(), lot("10063010", "40", "QTL", "50", false)));
        assertThrows(IllegalStateException.class, () -> b.saveLot(l.id(), lot("10063020", "29", "QTL", "50", false)));
        b.saveLot(l.id(), lot("10063020", "45", "QTL", "50", false));
        assertEquals(15_000, b.balance(l.id()));
    }

    @Test
    void creditNotesUseTheOriginalRateAndReturnStockInAnyOrder() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Document inv = sell(b, "B1", l.id(), "100", "520", TODAY.minusDays(3));
        b.saveRate("R2", Fixtures.row("1006", Pack.PPL, 1800));
        Book.Computed cr = b.computeCredit(inv.id(), TODAY, List.of(new Book.CreditLine(0, 10_000, 520_000)), TODAY);
        assertTrue(cr.ok(), cr.issues().toString());
        assertEquals(500, cr.lines().get(0).rateBp());
        assertEquals(13000, cr.lines().get(0).cgst());
        Document cn = b.issue(cr, "", NOW);
        assertEquals("CN/1", cn.number());
        assertEquals("REQUIRED", b.applicability(cn).status());
        assertEquals(310_000, b.balance(l.id()));
        // a second sale recorded after the credit gives the same balance as the other order would
        b.saveRate("R2", Fixtures.row("1006", Pack.PPL, 500));
        b.confirmRate("R2", TODAY);
        sell(b, "B1", l.id(), "50", "520", TODAY);
        assertEquals(260_000, b.balance(l.id()));
        Book.Computed tooMuch = b.computeCredit(inv.id(), TODAY, List.of(new Book.CreditLine(0, 91_000, 100)), TODAY);
        assertTrue(has(tooMuch, "error", "only 90 BAG can still be taken back"));
    }

    @Test
    void numbersRunPerSeriesAndYearAndAreNeverReused() {
        Book b = book(1_00_00_000L);
        riceRates(b);
        Lot loose = b.saveLot("", lot("10063020", "200", "QTL", "50", false));
        Lot packed = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        assertEquals("BS/1", sell(b, "B1", loose.id(), "1", "3200", TODAY).number());
        assertEquals("TI/1", sell(b, "B1", packed.id(), "1", "520", TODAY).number());
        assertEquals("TI/2", sell(b, "B1", packed.id(), "1", "520", TODAY).number());
        assertEquals("BS/2", sell(b, "B1", loose.id(), "1", "3200", TODAY).number());
        assertEquals("2026-27", b.docs.get(0).fy());
        assertEquals("2025-26", Book.fy(LocalDate.of(2026, 3, 31)));
    }

    @Test
    void aNewNumberCannotCarryAnEarlierDateOrAFutureOne() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        sell(b, "B1", l.id(), "1", "520", TODAY);
        assertTrue(has(b.computeSale("B1", TODAY.minusDays(1), null, List.of(line(l.id(), "1", "520")), TODAY), "error", "cannot carry an earlier date"));
        assertTrue(has(b.computeSale("B1", TODAY.plusDays(1), null, List.of(line(l.id(), "1", "520")), TODAY), "error", "after today"));
    }

    @Test
    void voidKeepsTheNumberUsedAndReturnsTheStock() {
        Book b = book(SIX_CRORE);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Document d = sell(b, "B1", l.id(), "100", "520", TODAY);
        b.recordVoid(d.id(), "wrong buyer", NOW);
        assertEquals("VOID", b.status(d));
        assertEquals(400_000, b.balance(l.id()));
        assertEquals("TI/2", sell(b, "B1", l.id(), "100", "520", TODAY).number());
        assertThrows(IllegalStateException.class, () -> b.recordVoid(d.id(), "again", NOW));
    }

    @Test
    void aDocumentThatNeedsNoIrnCannotBeVoided() {
        Book b = book(1_00_00_000L);
        riceRates(b);
        Lot l = b.saveLot("", lot("10063020", "400", "BAG", "10", true));
        Document d = sell(b, "B1", l.id(), "1", "520", TODAY);
        assertThrows(IllegalStateException.class, () -> b.recordVoid(d.id(), "mistake", NOW));
    }

    @Test
    void duplicateBuyerGstinAndSamePrefixesAreRefused() {
        Book b = book(SIX_CRORE);
        assertThrows(IllegalArgumentException.class, () -> b.saveBuyer("", Fixtures.party(Fixtures.MILL.toLowerCase(), "Mysore Food Mills")));
        assertThrows(IllegalArgumentException.class, () -> b.saveSettings(new Settings(b.settings.supplier(), null, null, "A/", "A/", "C/", "")));
    }
}
