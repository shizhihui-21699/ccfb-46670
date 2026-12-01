package com.airline.loadsheet.calc;

import com.airline.loadsheet.model.AircraftType;
import com.airline.loadsheet.model.AircraftType.Compartment;
import com.airline.loadsheet.model.AircraftType.CombinedLimit;
import com.airline.loadsheet.model.AircraftType.FuelTank;
import com.airline.loadsheet.model.AircraftType.SeatZone;
import com.airline.loadsheet.model.LoadInput;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 载重平衡计算：
 *  - 重量：ZFW（无油重量）/ TOW（起飞重量）/ LAW（着陆重量）
 *  - 力矩：重量 × 力臂，重心换算为 %MAC
 *  - 燃油：升 × 实测密度 = 公斤；先加满左右主油箱，剩余进中央油箱；耗油先烧中央油箱
 *  - 校验：结构限重（MZFW/MTOW/MLW）、货舱限重、联合限重、重心包线（ZFW/TOW/LAW 三点）
 */
public final class LoadsheetCalculator {

    /** 标准旅客重量（含手提行李），行业常用假设 */
    public static final double ADULT_KG = 75.0;
    public static final double CHILD_KG = 38.0;
    public static final double INFANT_KG = 10.0;

    /** 计算结果：json 为可直接输出的舱单数据，另带比较用的关键值。 */
    public record Result(Map<String, Object> json, double towKg, double towCgPctMac, boolean ok) {}

    public Result calculate(AircraftType t, LoadInput in) {
        List<String> messages = new ArrayList<>();

        // ---- 旅客 ----
        double paxKg = 0, paxMoment = 0;
        List<Map<String, Object>> paxDetail = new ArrayList<>();
        for (SeatZone z : t.zones()) {
            LoadInput.Pax p = in.paxByZone.getOrDefault(z.id(), new LoadInput.Pax());
            if (p.total() > z.seats()) {
                messages.add("警告: " + z.name() + " 旅客 " + p.total() + " 人超过座位数 " + z.seats());
            }
            double kg = p.adults * ADULT_KG + p.children * CHILD_KG + p.infants * INFANT_KG;
            paxKg += kg;
            paxMoment += kg * z.arm();
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("zone", z.id());
            d.put("name", z.name());
            d.put("adults", p.adults);
            d.put("children", p.children);
            d.put("infants", p.infants);
            d.put("weightKg", r1(kg));
            paxDetail.add(d);
        }

        // ---- 货舱（行李 + 货邮） ----
        double holdKg = 0, holdMoment = 0, baggageKg = 0, cargoKg = 0, mailKg = 0;
        Map<String, Double> holdLoads = new LinkedHashMap<>();
        List<Map<String, Object>> compDetail = new ArrayList<>();
        for (Compartment c : t.compartments()) {
            LoadInput.HoldLoad h = in.holds.getOrDefault(c.id(), new LoadInput.HoldLoad());
            double kg = h.total();
            holdLoads.put(c.id(), kg);
            holdKg += kg;
            holdMoment += kg * c.arm();
            baggageKg += h.baggageKg;
            cargoKg += h.cargoKg;
            mailKg += h.mailKg;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("compartment", c.id());
            d.put("name", c.name());
            d.put("baggageKg", r1(h.baggageKg));
            d.put("cargoKg", r1(h.cargoKg));
            d.put("mailKg", r1(h.mailKg));
            d.put("totalKg", r1(kg));
            d.put("maxKg", c.maxKg());
            d.put("ok", kg <= c.maxKg() + 1e-6);
            compDetail.add(d);
        }

        // ---- 燃油：升 × 密度 ----
        double fuelKg = in.fuelLiters * in.fuelDensity;
        if (fuelKg > t.maxFuelKg() + 1e-6) {
            messages.add("警告: 燃油 " + r1(fuelKg) + " kg 超过油箱总容量 " + r1(t.maxFuelKg()) + " kg");
        }
        double takeoffFuelKg = Math.max(0, fuelKg - in.taxiFuelKg);
        Map<String, Double> fuelAtTakeoff = distributeFuel(t, takeoffFuelKg);
        Map<String, Double> fuelAtLanding = burnFuel(t, fuelAtTakeoff, in.tripFuelKg);

        // ---- 重量汇总 ----
        double zfw = t.dowKg() + paxKg + holdKg;
        double tow = zfw + takeoffFuelKg;
        double law = tow - in.tripFuelKg;

        // ---- 力矩与重心 ----
        double zfwMoment = t.dowKg() * t.dowArm() + paxMoment + holdMoment;
        double towMoment = zfwMoment + fuelMoment(t, fuelAtTakeoff);
        double lawMoment = zfwMoment + fuelMoment(t, fuelAtLanding);

        double zfwCg = pctMac(t, zfwMoment / zfw);
        double towCg = pctMac(t, towMoment / tow);
        double lawCg = law > 0 ? pctMac(t, lawMoment / law) : Double.NaN;

        // ---- 校验 ----
        List<Map<String, Object>> checks = new ArrayList<>();
        check(checks, "MZFW 最大无油重量", t.mzfwKg(), zfw);
        check(checks, "MTOW 最大起飞重量", t.mtowKg(), tow);
        check(checks, "MLW 最大着陆重量", t.mlwKg(), law);
        for (Compartment c : t.compartments()) {
            check(checks, "货舱限重 " + c.name(), c.maxKg(), holdLoads.get(c.id()));
        }
        for (CombinedLimit cl : t.combinedLimits()) {
            double sum = cl.compartmentIds().stream().mapToDouble(holdLoads::get).sum();
            check(checks, "联合限重 " + cl.label(), cl.maxKg(), sum);
        }
        envelopeCheck(checks, t, "ZFW", zfw, zfwCg);
        envelopeCheck(checks, t, "TOW", tow, towCg);
        if (!Double.isNaN(lawCg)) envelopeCheck(checks, t, "LAW", law, lawCg);

        boolean ok = checks.stream().allMatch(c -> Boolean.TRUE.equals(c.get("ok")))
                && messages.stream().noneMatch(m -> m.startsWith("警告"));

        // ---- 超限时的挪货建议 ----
        List<Map<String, Object>> moveSuggestions = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        boolean holdViolation = checks.stream()
                .filter(c -> {
                    String n = (String) c.get("check");
                    return n.startsWith("货舱限重") || n.startsWith("联合限重");
                })
                .anyMatch(c -> !Boolean.TRUE.equals(c.get("ok")));
        if (holdViolation) {
            double[] env = t.envelopeAt(zfw);
            LoadPlanner.Plan plan = LoadPlanner.suggest(t, holdLoads, zfw, zfwMoment, (env[0] + env[1]) / 2);
            moveSuggestions.addAll(plan.moves());
            unresolved.addAll(plan.unresolved());
        }

        // ---- 输出 ----
        Map<String, Object> weights = new LinkedHashMap<>();
        weights.put("dowKg", r1(t.dowKg()));
        weights.put("paxKg", r1(paxKg));
        weights.put("baggageKg", r1(baggageKg));
        weights.put("cargoKg", r1(cargoKg));
        weights.put("mailKg", r1(mailKg));
        weights.put("zfwKg", r1(zfw));
        weights.put("fuelLiters", r1(in.fuelLiters));
        weights.put("fuelDensityKgPerL", in.fuelDensity);
        weights.put("fuelKg", r1(fuelKg));
        weights.put("taxiFuelKg", r1(in.taxiFuelKg));
        weights.put("takeoffFuelKg", r1(takeoffFuelKg));
        weights.put("towKg", r1(tow));
        weights.put("tripFuelKg", r1(in.tripFuelKg));
        weights.put("lawKg", r1(law));

        Map<String, Object> cg = new LinkedHashMap<>();
        cg.put("zfwPctMac", r2(zfwCg));
        cg.put("towPctMac", r2(towCg));
        cg.put("lawPctMac", Double.isNaN(lawCg) ? null : r2(lawCg));
        cg.put("towArmM", r2(towMoment / tow));

        Map<String, Object> fuelByTank = new LinkedHashMap<>();
        for (FuelTank tk : t.fuelTanks()) {
            Map<String, Object> fd = new LinkedHashMap<>();
            fd.put("name", tk.name());
            fd.put("takeoffKg", r1(fuelAtTakeoff.getOrDefault(tk.id(), 0.0)));
            fd.put("landingKg", r1(fuelAtLanding.getOrDefault(tk.id(), 0.0)));
            fuelByTank.put(tk.id(), fd);
        }

        Map<String, Object> json = new LinkedHashMap<>();
        json.put("aircraftType", t.code());
        json.put("aircraftName", t.name());
        json.put("paxAssumptionKg", Map.of("adult", ADULT_KG, "child", CHILD_KG, "infant", INFANT_KG));
        json.put("weights", weights);
        json.put("cg", cg);
        json.put("paxByZone", paxDetail);
        json.put("compartments", compDetail);
        json.put("fuelByTank", fuelByTank);
        json.put("checks", checks);
        json.put("ok", ok);
        json.put("moveSuggestions", moveSuggestions);
        json.put("unresolved", unresolved);
        json.put("messages", messages);

        return new Result(json, tow, towCg, ok);
    }

    /** 加油顺序：先左右主油箱（均分），再中央油箱。 */
    static Map<String, Double> distributeFuel(AircraftType t, double kg) {
        Map<String, Double> m = new LinkedHashMap<>();
        double wingCap = t.fuelTanks().stream()
                .filter(f -> !f.id().equals("CENTER")).mapToDouble(FuelTank::maxKg).sum();
        double wing = Math.min(kg, wingCap);
        for (FuelTank f : t.fuelTanks()) {
            if (!f.id().equals("CENTER")) m.put(f.id(), wing * f.maxKg() / wingCap);
        }
        double center = kg - wing;
        for (FuelTank f : t.fuelTanks()) {
            if (f.id().equals("CENTER")) m.put(f.id(), Math.min(center, f.maxKg()));
        }
        return m;
    }

    /** 耗油顺序：先中央油箱，再左右主油箱（均分）。 */
    static Map<String, Double> burnFuel(AircraftType t, Map<String, Double> loaded, double burnKg) {
        Map<String, Double> m = new LinkedHashMap<>(loaded);
        double remaining = burnKg;
        double center = m.getOrDefault("CENTER", 0.0);
        double burnCenter = Math.min(center, remaining);
        m.put("CENTER", center - burnCenter);
        remaining -= burnCenter;
        List<String> wings = t.fuelTanks().stream()
                .filter(f -> !f.id().equals("CENTER")).map(FuelTank::id).toList();
        double wingTotal = wings.stream().mapToDouble(w -> m.getOrDefault(w, 0.0)).sum();
        if (remaining > 0 && wingTotal > 0) {
            double burnWing = Math.min(wingTotal, remaining);
            for (String w : wings) {
                m.put(w, m.getOrDefault(w, 0.0) - burnWing * m.getOrDefault(w, 0.0) / wingTotal);
            }
        }
        return m;
    }

    private static double fuelMoment(AircraftType t, Map<String, Double> fuel) {
        double moment = 0;
        for (FuelTank f : t.fuelTanks()) {
            moment += fuel.getOrDefault(f.id(), 0.0) * f.arm();
        }
        return moment;
    }

    private static double pctMac(AircraftType t, double arm) {
        return (arm - t.lemac()) / t.mac() * 100.0;
    }

    private static void check(List<Map<String, Object>> checks, String name, double limit, double actual) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("check", name);
        c.put("limitKg", r1(limit));
        c.put("actualKg", r1(actual));
        c.put("marginKg", r1(limit - actual));
        c.put("ok", actual <= limit + 1e-6);
        checks.add(c);
    }

    private static void envelopeCheck(List<Map<String, Object>> checks, AircraftType t,
                                     String phase, double weightKg, double cgPct) {
        double[] env = t.envelopeAt(weightKg);
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("check", "重心包线 " + phase);
        c.put("weightKg", r1(weightKg));
        c.put("cgPctMac", r2(cgPct));
        c.put("envelopeMin", r2(env[0]));
        c.put("envelopeMax", r2(env[1]));
        c.put("ok", cgPct >= env[0] - 1e-9 && cgPct <= env[1] + 1e-9);
        checks.add(c);
    }

    public static double r1(double v) { return Math.round(v * 10) / 10.0; }
    public static double r2(double v) { return Math.round(v * 100) / 100.0; }
}
