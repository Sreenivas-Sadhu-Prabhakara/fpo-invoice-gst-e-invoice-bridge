package openmsme.fpoinv.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import openmsme.fpoinv.domain.Fixtures;
import openmsme.fpoinv.domain.Json;

/** The API end to end on a real loopback server, as the interface uses it. */
class ServerTest {

    @TempDir
    Path dir;
    Server server;
    String base;
    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws IOException {
        Clock clock = Clock.fixed(Fixtures.NOW.atZone(ZoneId.of("Asia/Kolkata")).toInstant(), ZoneId.of("UTC"));
        server = new Server(Store.open(dir.resolve("d.json")), clock, new InetSocketAddress("127.0.0.1", 0));
        server.start();
        base = "http://127.0.0.1:" + server.address().getPort();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private HttpResponse<String> call(String method, String path, String body, String origin) throws Exception {
        HttpRequest.Builder r = HttpRequest.newBuilder(URI.create(base + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (origin != null) {
            r.header("Origin", origin);
        }
        return http.send(r.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> ok(String method, String path, String body) throws Exception {
        HttpResponse<String> r = call(method, path, body, base);
        assertEquals(200, r.statusCode(), r.body());
        return Json.parseObject(r.body());
    }

    @Test
    void aWholeSaleFromSettingsToRecordedIrn() throws Exception {
        assertTrue(call("GET", "/", null, null).body().contains("FPO Invoice"));
        ok("PUT", "/api/settings", "{\"gstin\":\"" + Fixtures.FPO + "\",\"legalName\":\"Kaveri FPC Ltd\",\"addr1\":\"1 Road\",\"loc\":\"Mandya\",\"pin\":\"571401\","
                + "\"highestTurnover\":\"6,20,00,000\",\"aato\":\"\",\"invPrefix\":\"TI/\",\"bosPrefix\":\"BS/\",\"crnPrefix\":\"CN/\",\"irpKeyPem\":\"\"}");
        ok("POST", "/api/buyer", "{\"gstin\":\"" + Fixtures.MILL + "\",\"legalName\":\"Mysuru Mills\",\"addr1\":\"2 Road\",\"loc\":\"Mysuru\",\"pin\":\"570001\"}");
        ok("POST", "/api/rate/starters", "");
        Map<String, Object> st = ok("GET", "/api/state", null);
        assertEquals(14, ((java.util.List<?>) st.get("rates")).size());
        ok("POST", "/api/lot", "{\"name\":\"Rice 10 kg bags\",\"hsn\":\"10063020\",\"unit\":\"BAG\",\"qty\":\"400\",\"packSize\":\"10\",\"ppl\":\"yes\",\"date\":\"2026-12-01\"}");
        String sale = "{\"buyerId\":\"B1\",\"date\":\"2026-12-28\",\"lines\":[{\"lotId\":\"L1\",\"qty\":\"37\",\"price\":\"523.35\"}]}";
        Map<String, Object> pre = ok("POST", "/api/preview", sale);
        assertEquals(false, pre.get("ok"));
        assertTrue(pre.toString().contains("DRAFT: rate row R6"), pre.toString());
        assertEquals(409, call("POST", "/api/issue", sale, base).statusCode());
        ok("POST", "/api/rate/confirm?id=R6", "");
        Map<String, Object> doc = ok("POST", "/api/issue", sale);
        assertEquals("TI/1", doc.get("number"));
        assertEquals("IRN_NEEDED", doc.get("status"));
        HttpResponse<String> file = call("GET", "/api/irp.json?id=1", null, null);
        assertEquals(200, file.statusCode());
        assertTrue(file.body().contains("\"TotInvVal\": 20332.15"), file.body());
        assertTrue(call("GET", "/api/print?id=1", null, null).body().contains("NOT VALID FOR ISSUE"));
        // a reply for the document, built from what the API itself reports
        Map<String, Object> qr = new java.util.LinkedHashMap<>();
        qr.put("SellerGstin", Fixtures.FPO);
        qr.put("BuyerGstin", Fixtures.MILL);
        qr.put("DocNo", "TI/1");
        qr.put("DocTyp", "INV");
        qr.put("DocDt", "28/12/2026");
        qr.put("TotInvVal", new java.math.BigDecimal("20332.15"));
        qr.put("ItemCnt", 1);
        qr.put("MainHsnCode", "10063020");
        qr.put("Irn", Fixtures.IRN);
        String reply = Fixtures.reply(Fixtures.jwt(qr, Fixtures.KEY.getPrivate()), "2026-12-28 10:45:00");
        Map<String, Object> after = ok("POST", "/api/irn?id=1", Json.write(Map.of("reply", reply)));
        assertEquals("IRN", after.get("status"));
        assertTrue(call("GET", "/api/print?id=1", null, null).body().contains(Fixtures.IRN));
        assertEquals(409, call("GET", "/api/irp.json?id=1", null, null).statusCode());
    }

    @Test
    void junkNumbersAreRefusedWithAnAnswer() throws Exception {
        // 42949677.96% is 2^32 + 500 hundredths of a percent: it must not wrap round to 5%
        HttpResponse<String> rate = call("POST", "/api/rate", "{\"hsn\":\"0910\",\"pack\":\"ANY\",\"rate\":\"42949677.96\",\"from\":\"2025-09-22\",\"description\":\"Ginger\",\"notification\":\"x\"}", base);
        assertEquals(400, rate.statusCode(), rate.body());
        ok("PUT", "/api/settings", "{\"gstin\":\"" + Fixtures.FPO + "\",\"legalName\":\"Kaveri FPC Ltd\",\"addr1\":\"1 Road\",\"loc\":\"Mandya\",\"pin\":\"571401\","
                + "\"highestTurnover\":\"\",\"aato\":\"\",\"invPrefix\":\"TI/\",\"bosPrefix\":\"BS/\",\"crnPrefix\":\"CN/\",\"irpKeyPem\":\"\"}");
        ok("POST", "/api/buyer", "{\"gstin\":\"" + Fixtures.MILL + "\",\"legalName\":\"Mysuru Mills\",\"addr1\":\"2 Road\",\"loc\":\"Mysuru\",\"pin\":\"570001\"}");
        ok("POST", "/api/rate/starters", "");
        ok("POST", "/api/lot", "{\"name\":\"Rice\",\"hsn\":\"10063020\",\"unit\":\"KGS\",\"qty\":\"9999999999999\",\"packSize\":\"0\",\"ppl\":\"no\",\"date\":\"2026-12-01\"}");
        HttpResponse<String> huge = call("POST", "/api/preview", "{\"buyerId\":\"B1\",\"date\":\"2026-12-28\",\"lines\":[{\"lotId\":\"L1\",\"qty\":\"9999999999999\",\"price\":\"9999999999999\"}]}", base);
        assertEquals(400, huge.statusCode(), huge.body());
        assertTrue(huge.body().contains("too large"), huge.body());
    }

    @Test
    void crossOriginWritesAreRefused() throws Exception {
        assertEquals(403, call("POST", "/api/rate/starters", "", "http://evil.example").statusCode());
        assertEquals(400, call("GET", "/api/doc?id=x", null, null).statusCode());
        assertEquals(404, call("GET", "/../pom.xml", null, null).statusCode());
    }
}
