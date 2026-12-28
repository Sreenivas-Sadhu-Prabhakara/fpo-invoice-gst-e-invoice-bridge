package openmsme.fpoinv.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import openmsme.fpoinv.domain.Model.Pack;
import openmsme.fpoinv.domain.Model.RateRow;

/** Risk 1 (a missing rate read as exempt) and risk 2 (the wrong exemption test), at the rate-table level. */
class RateTableTest {

    private static RateRow r(String id, String hsn, Pack pack, int bp, LocalDate from, LocalDate to) {
        return new RateRow(id, hsn, "goods", pack, bp, from, to, "Notification X", "1", "", null);
    }

    private static final LocalDate D = LocalDate.of(2026, 12, 1);
    private static final LocalDate R = RateTable.RATIONALISATION;

    @Test
    void aMissIsAMissNeverNil() {
        List<RateRow> rows = List.of(r("R1", "1006", Pack.NOT_PPL, 0, R, null));
        RateTable.Match m = RateTable.match(rows, "07131000", false, D);
        assertNull(m.row());
        assertTrue(m.error().startsWith("Not in this tool's rate table"));
        assertTrue(m.error().contains("will not assume it is exempt"));
    }

    @Test
    void thePackAnswerPicksTheRow() {
        List<RateRow> rows = List.of(r("R1", "1006", Pack.NOT_PPL, 0, R, null), r("R2", "1006", Pack.PPL, 500, R, null));
        assertEquals("R1", RateTable.match(rows, "10063020", false, D).row().id());
        assertEquals("R2", RateTable.match(rows, "10063020", true, D).row().id());
    }

    @Test
    void longestPrefixThenSpecificPackWins() {
        List<RateRow> rows = List.of(r("R1", "10", Pack.ANY, 500, R, null), r("R2", "1006", Pack.ANY, 0, R, null),
                r("R3", "1006", Pack.NOT_PPL, 1800, R, null));
        assertEquals("R3", RateTable.match(rows, "100630", false, D).row().id());
        assertEquals("R2", RateTable.match(rows, "100630", true, D).row().id());
        assertEquals("R1", RateTable.match(rows, "100110", true, D).row().id());
    }

    @Test
    void theDateOfSupplyPicksTheRowAndAGapIsNamed() {
        List<RateRow> rows = List.of(r("R1", "1006", Pack.PPL, 500, R, null));
        RateTable.Match before = RateTable.match(rows, "1006", true, R.minusDays(1));
        assertNull(before.row());
        assertTrue(before.error().contains("Rows R1 have this HSN but another pack test or dates"));
        assertEquals("R1", RateTable.match(rows, "1006", true, R).row().id());
    }

    @Test
    void twoRowsForTheSameGoodsAreRefusedNotGuessed() {
        List<RateRow> rows = new ArrayList<>(List.of(r("R1", "1006", Pack.PPL, 500, R, null), r("R2", "1006", Pack.PPL, 1800, R, null)));
        RateTable.Match m = RateTable.match(rows, "1006", true, D);
        assertNull(m.row());
        assertTrue(m.error().contains("R1 and R2"));
    }

    @Test
    void oldSlabsNeedANotificationAfterRationalisation() {
        RateRow twelve = new RateRow("", "6904", "Building bricks", Pack.ANY, 1200, R, null, "", "", "", null);
        assertThrows(IllegalArgumentException.class, () -> RateTable.validate(twelve));
        RateRow before = new RateRow("", "6904", "Building bricks", Pack.ANY, 1200, LocalDate.of(2017, 7, 1), R.minusDays(1), "", "", "", null);
        RateTable.validate(before);
        assertThrows(IllegalArgumentException.class, () -> RateTable.validate(r("", "1006", Pack.ANY, 700, R, null)));
    }

    @Test
    void startersAreUnconfirmedAndCited() {
        for (RateRow s : RateTable.starters()) {
            assertNull(s.confirmedOn());
            assertTrue(s.notification().startsWith("Notification"));
            assertTrue(!s.serial().isBlank());
            RateTable.validate(s);
            assertTrue(s.rateBp() == 0 ? s.pack() == Pack.NOT_PPL : s.pack() == Pack.PPL);
        }
    }
}
