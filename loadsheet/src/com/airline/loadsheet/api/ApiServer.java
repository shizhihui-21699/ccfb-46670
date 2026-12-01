package com.airline.loadsheet.api;

import com.airline.loadsheet.data.Fleet;
import com.airline.loadsheet.flight.FlightService;
import com.airline.loadsheet.json.Json;
import com.airline.loadsheet.model.AircraftType;
import com.airline.loadsheet.model.LoadInput;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** HTTP 接口层。 */
public final class ApiServer {
    private final FlightService flights = new FlightService();

    public void start(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/api", this::handle);
        server.setExecutor(null);
        server.start();
        System.out.println("载重平衡服务已启动: http://localhost:" + port + "/api/aircraft-types");
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String[] seg = path.split("/");

            // /api/aircraft-types 或 /api/aircraft-types/{code}
            if (path.equals("/api/aircraft-types") && method.equals("GET")) {
                List<Object> list = new ArrayList<>();
                for (AircraftType t : Fleet.all().values()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("code", t.code());
                    m.put("name", t.name());
                    m.put("mtowKg", t.mtowKg());
                    m.put("mzfwKg", t.mzfwKg());
                    list.add(m);
                }
                respond(ex, 200, list);
                return;
            }
            if (seg.length == 4 && seg[2].equals("aircraft-types") && method.equals("GET")) {
                respond(ex, 200, describe(Fleet.get(seg[3])));
                return;
            }
            // POST /api/loadsheet  计算并签发舱单
            if (path.equals("/api/loadsheet") && method.equals("POST")) {
                Map<String, Object> body = Json.parseObject(readBody(ex));
                LoadInput input = parseLoadInput(body);
                String flightNo = body.get("flightNo") == null ? null : String.valueOf(body.get("flightNo"));
                respond(ex, 200, flights.issueManifest(flightNo, input));
                return;
            }
            // GET /api/flights/{id}
            if (seg.length == 4 && seg[2].equals("flights") && method.equals("GET")) {
                respond(ex, 200, flights.getFlight(seg[3]));
                return;
            }
            // POST /api/flights/{id}/lmc  临时改动
            if (seg.length == 5 && seg[2].equals("flights") && seg[4].equals("lmc") && method.equals("POST")) {
                Map<String, Object> body = Json.parseObject(readBody(ex));
                Object raw = body.get("changes");
                if (!(raw instanceof List)) throw new IllegalArgumentException("changes 必须是数组");
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> changes = (List<Map<String, Object>>) (List<?>) raw;
                respond(ex, 200, flights.applyLastMinuteChanges(seg[3], changes));
                return;
            }
            respond(ex, 404, Map.of("error", "not found: " + method + " " + path));
        } catch (IllegalArgumentException e) {
            respond(ex, 400, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            respond(ex, 500, Map.of("error", e.getClass().getSimpleName() + ": " + e.getMessage()));
        }
    }

    private static Map<String, Object> describe(AircraftType t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", t.code());
        m.put("name", t.name());
        m.put("dowKg", t.dowKg());
        m.put("mzfwKg", t.mzfwKg());
        m.put("mtowKg", t.mtowKg());
        m.put("mlwKg", t.mlwKg());
        m.put("maxFuelKg", t.maxFuelKg());
        m.put("lemacM", t.lemac());
        m.put("macM", t.mac());
        m.put("seatZones", t.zones());
        m.put("compartments", t.compartments());
        m.put("combinedLimits", t.combinedLimits());
        m.put("fuelTanks", t.fuelTanks());
        m.put("envelope", t.envelope());
        return m;
    }

    static LoadInput parseLoadInput(Map<String, Object> body) {
        LoadInput in = new LoadInput();
        Object type = body.get("aircraftType");
        if (type == null) throw new IllegalArgumentException("缺少 aircraftType");
        in.aircraftType = String.valueOf(type);
        Fleet.get(in.aircraftType); // 提前校验机型

        Object pax = body.get("pax");
        if (pax instanceof Map<?, ?> pm) {
            for (Map.Entry<?, ?> e : pm.entrySet()) {
                Map<?, ?> v = (Map<?, ?>) e.getValue();
                LoadInput.Pax p = new LoadInput.Pax();
                p.adults = intOf(v.get("adults"));
                p.children = intOf(v.get("children"));
                p.infants = intOf(v.get("infants"));
                in.paxByZone.put(String.valueOf(e.getKey()), p);
            }
        }
        Object holds = body.get("holds");
        if (holds instanceof Map<?, ?> hm) {
            for (Map.Entry<?, ?> e : hm.entrySet()) {
                Map<?, ?> v = (Map<?, ?>) e.getValue();
                LoadInput.HoldLoad h = new LoadInput.HoldLoad();
                h.baggageKg = dblOf(v.get("baggageKg"));
                h.cargoKg = dblOf(v.get("cargoKg"));
                h.mailKg = dblOf(v.get("mailKg"));
                in.holds.put(String.valueOf(e.getKey()), h);
            }
        }
        in.fuelLiters = dblOf(body.get("fuelLiters"));
        if (body.get("fuelDensity") != null) in.fuelDensity = dblOf(body.get("fuelDensity"));
        if (body.get("taxiFuelKg") != null) in.taxiFuelKg = dblOf(body.get("taxiFuelKg"));
        in.tripFuelKg = dblOf(body.get("tripFuelKg"));
        return in;
    }

    private static int intOf(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
    private static double dblOf(Object o) { return o == null ? 0.0 : ((Number) o).doubleValue(); }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void respond(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.write(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
