package openmsme.fpoinv.domain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;

/** The printed QR must scan: the encoder is compared module for module with a reference encoder. */
class QrTest {

    /**
     * golden.txt holds symbols drawn by the segno encoder (see gen.py beside it) for the same data, level
     * and mask. It was generated for the Open MSME freight e-invoice tool and copied here unchanged.
     */
    @Test
    void matchesTheReferenceEncoder() throws IOException {
        String raw;
        try (InputStream in = QrTest.class.getResourceAsStream("/golden.txt")) {
            assertNotNull(in);
            raw = new String(in.readAllBytes(), StandardCharsets.US_ASCII);
        }
        Qr.segnoPadQuirk = true;
        try {
            String[] cases = raw.trim().split("\n\n");
            assertTrue(cases.length >= 10);
            for (String block : cases) {
                String[] lines = block.split("\n");
                String[] head = lines[0].split(" ");
                int lvl = head[0].equals("L") ? Qr.L : Qr.M;
                int ver = Integer.parseInt(head[1]);
                int mask = Integer.parseInt(head[2]);
                Qr c = Qr.encode(HexFormat.of().parseHex(head[4]), lvl, mask);
                assertNotNull(c);
                assertEquals(ver, c.version, lines[0].substring(0, 8));
                assertEquals(lines.length - 1, c.size);
                for (int y = 0; y < c.size; y++) {
                    for (int x = 0; x < c.size; x++) {
                        assertEquals(lines[y + 1].charAt(x) == '1', c.dark(x, y),
                                head[0] + " v" + ver + " mask " + mask + " module (" + x + "," + y + ")");
                    }
                }
            }
        } finally {
            Qr.segnoPadQuirk = false;
        }
    }

    /** "AB" at 1-M worked by hand: mode 0100, count 00000010, 'A', 'B', terminator, then alternating pad bytes. */
    @Test
    void bitStreamByHand() {
        byte[] want = {0x40, 0x24, 0x14, 0x20, (byte) 0xEC, 0x11, (byte) 0xEC, 0x11, (byte) 0xEC, 0x11, (byte) 0xEC, 0x11,
            (byte) 0xEC, 0x11, (byte) 0xEC, 0x11};
        assertArrayEquals(want, Qr.dataCodewordsOf("AB".getBytes(StandardCharsets.US_ASCII), Qr.M));
    }

    @Test
    void picksTheSmallestAndFallsBackToL() {
        Qr c = Qr.encode("hello".getBytes(StandardCharsets.US_ASCII));
        assertEquals(1, c.version);
        assertEquals(Qr.M, c.level);
        // a signed QR from the IRP is about a thousand characters
        Qr big = Qr.encode("eyJhbGciOiJSUzI1NiJ9.".repeat(50).getBytes(StandardCharsets.US_ASCII));
        assertEquals(Qr.M, big.level);
        assertTrue(big.version >= 20);
        Qr l = Qr.encode("x".repeat(2400).getBytes(StandardCharsets.US_ASCII));
        assertEquals(Qr.L, l.level);
        assertThrows(IllegalArgumentException.class, () -> Qr.encode("x".repeat(3000).getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void svgHasAQuietZone() {
        String s = Qr.encode("IRN".getBytes(StandardCharsets.US_ASCII)).svg();
        assertTrue(s.startsWith("<svg"));
        assertTrue(s.contains("viewBox=\"0 0 29 29\""));
        assertTrue(s.contains("M4 4h1v1h-1z"));
    }
}
