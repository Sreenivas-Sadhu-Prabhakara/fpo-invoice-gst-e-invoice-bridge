package openmsme.fpoinv.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import openmsme.fpoinv.domain.Book;
import openmsme.fpoinv.domain.Fixtures;
import openmsme.fpoinv.domain.Model.Document;
import openmsme.fpoinv.domain.Model.Lot;

/** The data file: a round trip keeps everything, a damaged file is refused, a refused change is undone. */
class StoreTest {

    @TempDir
    Path dir;

    private static void fill(Book b) {
        Book src = Fixtures.book(6_00_00_000L);
        b.settings = src.settings;
        b.buyers.addAll(src.buyers);
        b.nextBuyer = src.nextBuyer;
        Fixtures.riceRates(b);
        Lot l = b.saveLot("", Fixtures.lot("10063020", "400", "BAG", "10", true));
        Document d = b.issue(b.computeSale("B1", Fixtures.TODAY, null, List.of(Fixtures.line(l.id(), "37", "523.35")), Fixtures.TODAY), "first", Fixtures.NOW);
        b.recordIrn(d.id(), Fixtures.reply(Fixtures.jwt(Fixtures.qrFields(d), Fixtures.KEY.getPrivate()), "2026-12-28 10:30:00"), Fixtures.NOW);
    }

    @Test
    void roundTripKeepsTheRegister() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        s.update(StoreTest::fill);
        Store again = Store.open(f);
        Book one = s.read(b -> b);
        Book two = again.read(b -> b);
        assertEquals(Codec.book(one).toString(), Codec.book(two).toString());
        assertEquals("IRN", again.read(b -> b.status(b.doc(1))));
        assertEquals(363_000L, (long) again.read(b -> b.balance("L1")));
    }

    @Test
    void anEmptyOrCutOffFileIsRefusedNotOpenedAsEmpty() throws IOException {
        Path f = dir.resolve("data.json");
        Files.writeString(f, "");
        assertTrue(assertThrows(IOException.class, () -> Store.open(f)).getMessage().contains("is empty"));
        Store s = Store.open(dir.resolve("ok.json"));
        s.update(StoreTest::fill);
        String full = Files.readString(dir.resolve("ok.json"));
        Files.writeString(f, full.substring(0, full.length() / 2));
        assertThrows(IOException.class, () -> Store.open(f));
        Files.writeString(f, "{\"format\":\"something-else/1\"}");
        assertThrows(IOException.class, () -> Store.open(f));
    }

    @Test
    void aRefusedChangeLeavesMemoryAndDiskAsTheyWere() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        s.update(StoreTest::fill);
        String before = Files.readString(f);
        assertThrows(IllegalStateException.class, () -> s.update(b -> {
            b.saveLot("", Fixtures.lot("07131000", "1", "QTL", "50", false));
            b.issue(b.computeSale("B1", Fixtures.TODAY, null, List.of(Fixtures.line("L2", "1", "6000")), Fixtures.TODAY), "", Fixtures.NOW);
        }));
        assertEquals(before, Files.readString(f));
        assertEquals(1, (int) s.read(b -> b.lots.size()));
    }
}
