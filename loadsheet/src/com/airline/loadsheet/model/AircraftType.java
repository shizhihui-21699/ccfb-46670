package com.airline.loadsheet.model;

import java.util.List;

/**
 * 机型数据（虚构）。力臂单位：米，基准点在机头。
 * 重心以 %MAC 表示：cgPct = (arm - lemac) / mac * 100。
 */
public record AircraftType(
        String code,
        String name,
        double dowKg,          // 干使用重量 (Dry Operating Weight)
        double dowArm,         // 干使用重心力臂
        double lemac,          // 平均气动弦前缘位置
        double mac,            // 平均气动弦长
        double mzfwKg,         // 最大无油重量
        double mtowKg,         // 最大起飞重量
        double mlwKg,          // 最大着陆重量
        List<SeatZone> zones,
        List<Compartment> compartments,
        List<CombinedLimit> combinedLimits,
        List<FuelTank> fuelTanks,
        List<EnvelopePoint> envelope   // 按重量升序的起飞重心包线
) {
    /** 座位区段 */
    public record SeatZone(String id, String name, double arm, int seats) {}

    /** 货舱分区 */
    public record Compartment(String id, String name, double arm, double maxKg) {}

    /** 相邻舱位联合限重 */
    public record CombinedLimit(List<String> compartmentIds, double maxKg, String label) {}

    /** 油箱 */
    public record FuelTank(String id, String name, double arm, double maxKg) {}

    /** 包线点：某重量下允许的重心范围 (%MAC) */
    public record EnvelopePoint(double weightKg, double cgMinPct, double cgMaxPct) {}

    public double maxFuelKg() {
        return fuelTanks.stream().mapToDouble(FuelTank::maxKg).sum();
    }

    public SeatZone zone(String id) {
        return zones.stream().filter(z -> z.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知座位区段: " + id));
    }

    public Compartment compartment(String id) {
        return compartments.stream().filter(c -> c.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知货舱: " + id));
    }

    /** 包线插值：给定重量，返回允许的重心范围 [min, max] %MAC（端点外取端点值）。 */
    public double[] envelopeAt(double weightKg) {
        List<EnvelopePoint> pts = envelope;
        if (weightKg <= pts.get(0).weightKg())
            return new double[]{pts.get(0).cgMinPct(), pts.get(0).cgMaxPct()};
        EnvelopePoint last = pts.get(pts.size() - 1);
        if (weightKg >= last.weightKg())
            return new double[]{last.cgMinPct(), last.cgMaxPct()};
        for (int i = 1; i < pts.size(); i++) {
            EnvelopePoint hi = pts.get(i);
            if (weightKg <= hi.weightKg()) {
                EnvelopePoint lo = pts.get(i - 1);
                double f = (weightKg - lo.weightKg()) / (hi.weightKg() - lo.weightKg());
                return new double[]{
                        lo.cgMinPct() + f * (hi.cgMinPct() - lo.cgMinPct()),
                        lo.cgMaxPct() + f * (hi.cgMaxPct() - lo.cgMaxPct())
                };
            }
        }
        return new double[]{last.cgMinPct(), last.cgMaxPct()};
    }
}
