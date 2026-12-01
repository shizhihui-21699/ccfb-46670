package com.airline.loadsheet.flight;

import com.airline.loadsheet.calc.LoadsheetCalculator;
import com.airline.loadsheet.calc.LoadsheetCalculator.Result;
import com.airline.loadsheet.data.Fleet;
import com.airline.loadsheet.model.AircraftType;
import com.airline.loadsheet.model.LoadInput;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 航班舱单生命周期：
 *  1. 计算并签发舱单（baseline）
 *  2. 舱单发出后的临时改动（减客 / 拉货 / 换座）
 *  3. 容差判定：
 *     - |起飞重量变化| ≤ 500 kg 且 |起飞重心变化| ≤ 0.5 %MAC 且所有校验仍通过 → 只发更正（CORRECTION）
 *     - 否则 → 重出舱单（REISSUE）并提醒机长，新舱单成为后续比较的基准
 */
public final class FlightService {

    /** 容差口径（自定义）：重量 ±500 kg，重心 ±0.5 %MAC */
    public static final double WEIGHT_TOLERANCE_KG = 500.0;
    public static final double CG_TOLERANCE_PCT_MAC = 0.5;

    private final LoadsheetCalculator calculator = new LoadsheetCalculator();
    private final Map<String, Flight> flights = new ConcurrentHashMap<>();

    private static final class Flight {
        final String id;
        final String flightNo;
        LoadInput currentInput;
        Result baseline;   // 当前生效舱单（比较基准）
        Result current;    // 含全部临时改动后的最新状态
        final List<Map<String, Object>> history = new ArrayList<>();

        Flight(String id, String flightNo, LoadInput input, Result baseline) {
            this.id = id;
            this.flightNo = flightNo;
            this.currentInput = input;
            this.baseline = baseline;
            this.current = baseline;
        }
    }

    /** 计算并签发舱单，返回 flightId 与舱单。 */
    public synchronized Map<String, Object> issueManifest(String flightNo, LoadInput input) {
        AircraftType t = Fleet.get(input.aircraftType);
        Result r = calculator.calculate(t, input);
        String id = UUID.randomUUID().toString().substring(0, 8);
        Flight f = new Flight(id, flightNo == null ? "UNKNOWN" : flightNo, input, r);
        flights.put(id, f);
        log(f, "ISSUE", "舱单签发 TOW=" + LoadsheetCalculator.r1(r.towKg()) + " kg, CG="
                + LoadsheetCalculator.r2(r.towCgPctMac()) + " %MAC" + (r.ok() ? "" : "（存在未通过校验项）"));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flightId", id);
        out.put("flightNo", f.flightNo);
        out.put("loadsheet", r.json());
        return out;
    }

    /**
     * 临时改动（Last Minute Change）。
     * changes 元素：
     *   {"type":"OFFLOAD_PAX",   "zone":"OB", "adults":2, "children":0, "infants":0}   减客
     *   {"type":"OFFLOAD_CARGO", "compartment":"FWD", "cargoKg":300, "mailKg":0, "baggageKg":0}  拉货
     *   {"type":"SEAT_MOVE",     "from":"OC", "to":"OA", "count":5}                     换座
     */
    public synchronized Map<String, Object> applyLastMinuteChanges(String flightId, List<Map<String, Object>> changes) {
        Flight f = get(flightId);
        AircraftType t = Fleet.get(f.currentInput.aircraftType);
        LoadInput updated = f.currentInput.copy();
        List<String> applied = new ArrayList<>();
        for (Map<String, Object> ch : changes) {
            applied.add(applyOne(updated, ch));
        }

        Result r = calculator.calculate(t, updated);
        double dWeight = r.towKg() - f.baseline.towKg();
        double dCg = r.towCgPctMac() - f.baseline.towCgPctMac();

        boolean withinTolerance = Math.abs(dWeight) <= WEIGHT_TOLERANCE_KG
                && Math.abs(dCg) <= CG_TOLERANCE_PCT_MAC
                && r.ok();

        String decision;
        String reason;
        if (withinTolerance) {
            decision = "CORRECTION";
            reason = "变化在容差内（重量容差 ±" + (int) WEIGHT_TOLERANCE_KG
                    + " kg，重心容差 ±" + CG_TOLERANCE_PCT_MAC + " %MAC），只发更正，不重出舱单";
            f.currentInput = updated;
            f.current = r;
        } else {
            decision = "REISSUE";
            List<String> why = new ArrayList<>();
            if (Math.abs(dWeight) > WEIGHT_TOLERANCE_KG)
                why.add("起飞重量变化 " + LoadsheetCalculator.r1(dWeight) + " kg 超出容差");
            if (Math.abs(dCg) > CG_TOLERANCE_PCT_MAC)
                why.add("起飞重心变化 " + LoadsheetCalculator.r2(dCg) + " %MAC 超出容差");
            if (!r.ok()) why.add("变更后存在未通过的校验项");
            reason = String.join("；", why) + "，须重出舱单并提醒机长";
            f.currentInput = updated;
            f.current = r;
            f.baseline = r; // 重出后新舱单成为比较基准
        }
        log(f, decision, String.join("; ", applied) + " → ΔTOW=" + LoadsheetCalculator.r1(dWeight)
                + " kg, ΔCG=" + LoadsheetCalculator.r2(dCg) + " %MAC");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flightId", f.id);
        out.put("flightNo", f.flightNo);
        out.put("appliedChanges", applied);
        out.put("deltaTowKg", LoadsheetCalculator.r1(dWeight));
        out.put("deltaTowCgPctMac", LoadsheetCalculator.r2(dCg));
        out.put("tolerance", Map.of("weightKg", WEIGHT_TOLERANCE_KG, "cgPctMac", CG_TOLERANCE_PCT_MAC));
        out.put("decision", decision);
        out.put("alertCaptain", "REISSUE".equals(decision));
        out.put("reason", reason);
        out.put("loadsheet", r.json());
        return out;
    }

    private String applyOne(LoadInput in, Map<String, Object> ch) {
        String type = str(ch.get("type"));
        switch (type) {
            case "OFFLOAD_PAX" -> {
                String zone = str(ch.get("zone"));
                LoadInput.Pax p = in.paxByZone.computeIfAbsent(zone, k -> new LoadInput.Pax());
                int a = num(ch.get("adults")), c = num(ch.get("children")), i = num(ch.get("infants"));
                if (a > p.adults || c > p.children || i > p.infants)
                    throw new IllegalArgumentException("减客人数超过 " + zone + " 区实际人数");
                p.adults -= a; p.children -= c; p.infants -= i;
                return "减客 " + zone + " 区 成人" + a + " 儿童" + c + " 婴儿" + i;
            }
            case "OFFLOAD_CARGO" -> {
                String comp = str(ch.get("compartment"));
                LoadInput.HoldLoad h = in.holds.computeIfAbsent(comp, k -> new LoadInput.HoldLoad());
                double cargo = dbl(ch.get("cargoKg")), mail = dbl(ch.get("mailKg")), bag = dbl(ch.get("baggageKg"));
                if (cargo > h.cargoKg || mail > h.mailKg || bag > h.baggageKg)
                    throw new IllegalArgumentException("拉货重量超过 " + comp + " 舱实际装载");
                h.cargoKg -= cargo; h.mailKg -= mail; h.baggageKg -= bag;
                return "拉货 " + comp + " 舱 货物" + cargo + "kg 邮件" + mail + "kg 行李" + bag + "kg";
            }
            case "SEAT_MOVE" -> {
                String from = str(ch.get("from")), to = str(ch.get("to"));
                int n = num(ch.get("count"));
                LoadInput.Pax pf = in.paxByZone.computeIfAbsent(from, k -> new LoadInput.Pax());
                if (n > pf.adults) throw new IllegalArgumentException("换座人数超过 " + from + " 区成人数");
                LoadInput.Pax pt = in.paxByZone.computeIfAbsent(to, k -> new LoadInput.Pax());
                pf.adults -= n; pt.adults += n;
                return "换座 " + n + " 人 " + from + " → " + to;
            }
            default -> throw new IllegalArgumentException("未知改动类型: " + type
                    + "，支持 OFFLOAD_PAX / OFFLOAD_CARGO / SEAT_MOVE");
        }
    }

    public synchronized Map<String, Object> getFlight(String flightId) {
        Flight f = get(flightId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flightId", f.id);
        out.put("flightNo", f.flightNo);
        out.put("currentLoadsheet", f.current.json());
        out.put("history", f.history);
        return out;
    }

    private Flight get(String flightId) {
        Flight f = flights.get(flightId);
        if (f == null) throw new IllegalArgumentException("未知航班: " + flightId);
        return f;
    }

    private void log(Flight f, String event, String detail) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("time", Instant.now().toString());
        h.put("event", event);
        h.put("detail", detail);
        f.history.add(h);
    }

    private static String str(Object o) {
        if (o == null) throw new IllegalArgumentException("缺少必填字段");
        return String.valueOf(o);
    }

    private static int num(Object o) {
        return o == null ? 0 : ((Number) o).intValue();
    }

    private static double dbl(Object o) {
        return o == null ? 0.0 : ((Number) o).doubleValue();
    }
}
