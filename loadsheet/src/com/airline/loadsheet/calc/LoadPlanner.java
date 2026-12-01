package com.airline.loadsheet.calc;

import com.airline.loadsheet.model.AircraftType;
import com.airline.loadsheet.model.AircraftType.Compartment;
import com.airline.loadsheet.model.AircraftType.CombinedLimit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 货舱超限时的挪货建议。
 * 贪心策略：每轮找出超限最严重的约束（单舱限重或联合限重），
 * 从超限舱组中载货最多的舱挪出，接收舱选择能使重心最接近包线中点者，
 * 直至所有约束满足或无可挪空间（此时建议拉货）。
 */
public final class LoadPlanner {

    public record Plan(List<Map<String, Object>> moves, List<String> unresolved) {}

    public static Plan suggest(AircraftType t, Map<String, Double> loadsKg,
                               double zfwKg, double zfwMoment, double targetCgPctMac) {
        Map<String, Double> loads = new LinkedHashMap<>(loadsKg);
        List<Map<String, Object>> moves = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();

        for (int iter = 0; iter < 100; iter++) {
            Violation v = worstViolation(t, loads);
            if (v == null) break;

            //  donor：超限舱组内载货最多的舱
            String donor = null;
            double donorLoad = 0;
            for (String id : v.group()) {
                double l = loads.getOrDefault(id, 0.0);
                if (l > donorLoad) { donorLoad = l; donor = id; }
            }
            if (donor == null || donorLoad <= 0) {
                unresolved.add(v.label() + " 超限 " + LoadsheetCalculator.r1(v.excess())
                        + " kg，但舱组内已无货可挪，需拉货");
                break;
            }

            // 接收舱：不在超限舱组内、且计入自身限重与相关联合限重后仍有富余
            String bestTo = null;
            double bestMove = 0;
            double bestCgDev = Double.MAX_VALUE;
            final String donorId = donor;
            for (Compartment c : t.compartments()) {
                if (c.id().equals(donorId) || v.group().contains(c.id())) continue;
                double spare = spareCapacity(t, loads, c.id());
                if (spare <= 0.01) continue;
                double move = Math.min(Math.min(v.excess(), donorLoad), spare);
                // 挪货后重心偏离目标的程度
                double newMoment = zfwMoment + move * (c.arm() - arm(t, donorId));
                double cgDev = Math.abs((newMoment / zfwKg - t.lemac()) / t.mac() * 100 - targetCgPctMac);
                if (cgDev < bestCgDev - 1e-9) {
                    bestCgDev = cgDev;
                    bestTo = c.id();
                    bestMove = move;
                }
            }

            if (bestTo == null) {
                unresolved.add(v.label() + " 超限 " + LoadsheetCalculator.r1(v.excess())
                        + " kg，其他货舱已无足够富余容量，建议拉货 " + LoadsheetCalculator.r1(v.excess()) + " kg");
                break;
            }

            loads.merge(donor, -bestMove, Double::sum);
            loads.merge(bestTo, bestMove, Double::sum);
            Map<String, Object> mv = new LinkedHashMap<>();
            mv.put("from", donor);
            mv.put("to", bestTo);
            mv.put("kg", LoadsheetCalculator.r1(bestMove));
            mv.put("reason", v.label() + " 超限 " + LoadsheetCalculator.r1(v.excess()) + " kg");
            moves.add(mv);
        }

        Violation rest = worstViolation(t, loads);
        if (rest != null && unresolved.isEmpty()) {
            unresolved.add(rest.label() + " 仍超限 " + LoadsheetCalculator.r1(rest.excess()) + " kg，需拉货");
        }
        return new Plan(moves, unresolved);
    }

    private record Violation(String label, List<String> group, double excess) {}

    /** 找出超限最严重的约束；全部满足时返回 null。 */
    private static Violation worstViolation(AircraftType t, Map<String, Double> loads) {
        Violation worst = null;
        for (Compartment c : t.compartments()) {
            double excess = loads.getOrDefault(c.id(), 0.0) - c.maxKg();
            if (excess > 0.01 && (worst == null || excess > worst.excess())) {
                worst = new Violation("货舱限重 " + c.name(), List.of(c.id()), excess);
            }
        }
        for (CombinedLimit cl : t.combinedLimits()) {
            double sum = cl.compartmentIds().stream().mapToDouble(id -> loads.getOrDefault(id, 0.0)).sum();
            double excess = sum - cl.maxKg();
            if (excess > 0.01 && (worst == null || excess > worst.excess())) {
                worst = new Violation("联合限重 " + cl.label(), cl.compartmentIds(), excess);
            }
        }
        return worst;
    }

    /** 接收舱富余容量：自身限重与所有涉及它的联合限重的最小剩余。 */
    private static double spareCapacity(AircraftType t, Map<String, Double> loads, String compId) {
        double spare = t.compartment(compId).maxKg() - loads.getOrDefault(compId, 0.0);
        for (CombinedLimit cl : t.combinedLimits()) {
            if (!cl.compartmentIds().contains(compId)) continue;
            double sum = cl.compartmentIds().stream().mapToDouble(id -> loads.getOrDefault(id, 0.0)).sum();
            spare = Math.min(spare, cl.maxKg() - sum);
        }
        return spare;
    }

    private static double arm(AircraftType t, String compId) {
        return t.compartment(compId).arm();
    }
}
