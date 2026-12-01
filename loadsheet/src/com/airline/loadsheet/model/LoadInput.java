package com.airline.loadsheet.model;

import java.util.LinkedHashMap;
import java.util.Map;

/** 配载输入（可被临时改动 LMC 修改，故为可变结构）。 */
public class LoadInput {
    public String aircraftType;
    /** 各区段旅客人数 */
    public Map<String, Pax> paxByZone = new LinkedHashMap<>();
    /** 各货舱装载：托运行李 / 货邮 */
    public Map<String, HoldLoad> holds = new LinkedHashMap<>();
    /** 加油量（升）与实测密度（kg/L），重量 = 升数 × 密度 */
    public double fuelLiters;
    public double fuelDensity = 0.785;
    /** 地面滑行油（起飞前烧掉，不计入起飞重量） */
    public double taxiFuelKg = 200;
    /** 航程用油（用于算着陆重量） */
    public double tripFuelKg;

    public static class Pax {
        public int adults;
        public int children;
        public int infants;

        public int total() { return adults + children + infants; }

        public Pax copy() {
            Pax p = new Pax();
            p.adults = adults; p.children = children; p.infants = infants;
            return p;
        }
    }

    public static class HoldLoad {
        public double baggageKg;
        public double cargoKg;
        public double mailKg;

        public double total() { return baggageKg + cargoKg + mailKg; }

        public HoldLoad copy() {
            HoldLoad h = new HoldLoad();
            h.baggageKg = baggageKg; h.cargoKg = cargoKg; h.mailKg = mailKg;
            return h;
        }
    }

    public LoadInput copy() {
        LoadInput c = new LoadInput();
        c.aircraftType = aircraftType;
        paxByZone.forEach((k, v) -> c.paxByZone.put(k, v.copy()));
        holds.forEach((k, v) -> c.holds.put(k, v.copy()));
        c.fuelLiters = fuelLiters;
        c.fuelDensity = fuelDensity;
        c.taxiFuelKg = taxiFuelKg;
        c.tripFuelKg = tripFuelKg;
        return c;
    }
}
