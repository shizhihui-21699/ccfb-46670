package com.airline.loadsheet.data;

import com.airline.loadsheet.model.AircraftType;
import com.airline.loadsheet.model.AircraftType.CombinedLimit;
import com.airline.loadsheet.model.AircraftType.Compartment;
import com.airline.loadsheet.model.AircraftType.EnvelopePoint;
import com.airline.loadsheet.model.AircraftType.FuelTank;
import com.airline.loadsheet.model.AircraftType.SeatZone;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 虚构机型库。 */
public final class Fleet {
    private static final Map<String, AircraftType> TYPES = new LinkedHashMap<>();

    static {
        // FJ-100：90 座支线机
        register(new AircraftType(
                "FJ-100", "风骏100 支线客机",
                24800, 14.60,
                14.0, 3.5,
                33500, 40400, 36500,
                List.of(
                        new SeatZone("OA", "前舱 OA 区", 11.2, 30),
                        new SeatZone("OB", "中舱 OB 区", 14.6, 30),
                        new SeatZone("OC", "后舱 OC 区", 17.9, 30)),
                List.of(
                        new Compartment("FWD", "前货舱", 8.9, 2400),
                        new Compartment("AFT", "后货舱", 19.8, 1900)),
                List.of(
                        new CombinedLimit(List.of("FWD", "AFT"), 3900, "前后货舱联合限重")),
                List.of(
                        new FuelTank("LEFT", "左主油箱", 14.9, 2900),
                        new FuelTank("RIGHT", "右主油箱", 14.9, 2900),
                        new FuelTank("CENTER", "中央油箱", 15.4, 4200)),
                List.of(
                        new EnvelopePoint(24000, 12, 36),
                        new EnvelopePoint(33500, 13, 34),
                        new EnvelopePoint(40400, 15, 32))));

        // FJ-200：180 座窄体机
        register(new AircraftType(
                "FJ-200", "风骏200 单通道客机",
                42500, 17.90,
                17.0, 4.2,
                61500, 77500, 66500,
                List.of(
                        new SeatZone("OA", "前舱 OA 区", 13.5, 60),
                        new SeatZone("OB", "中舱 OB 区", 17.2, 60),
                        new SeatZone("OC", "后舱 OC 区", 21.0, 60)),
                List.of(
                        new Compartment("FWD", "前货舱", 12.0, 6200),
                        new Compartment("AFT", "后货舱", 22.8, 5200)),
                List.of(
                        new CombinedLimit(List.of("FWD", "AFT"), 9800, "前后货舱联合限重")),
                List.of(
                        new FuelTank("LEFT", "左主油箱", 17.6, 6800),
                        new FuelTank("RIGHT", "右主油箱", 17.6, 6800),
                        new FuelTank("CENTER", "中央油箱", 18.2, 12000)),
                List.of(
                        new EnvelopePoint(42000, 12, 35),
                        new EnvelopePoint(61500, 13, 33),
                        new EnvelopePoint(77500, 15, 31))));

        // FJ-300：300 座宽体机
        register(new AircraftType(
                "FJ-300", "风骏300 宽体客机",
                91800, 27.60,
                26.0, 6.5,
                130000, 181000, 146000,
                List.of(
                        new SeatZone("OA", "前舱 OA 区", 19.5, 80),
                        new SeatZone("OB", "中前 OB 区", 26.0, 80),
                        new SeatZone("OC", "中后 OC 区", 32.5, 80),
                        new SeatZone("OD", "后舱 OD 区", 38.5, 60)),
                List.of(
                        new Compartment("FWD", "前货舱", 16.5, 15000),
                        new Compartment("MID", "中货舱", 26.5, 12000),
                        new Compartment("AFT", "后货舱", 36.5, 10000)),
                List.of(
                        new CombinedLimit(List.of("FWD", "MID"), 24000, "前+中货舱联合限重"),
                        new CombinedLimit(List.of("MID", "AFT"), 19000, "中+后货舱联合限重")),
                List.of(
                        new FuelTank("LEFT", "左主油箱", 27.0, 30000),
                        new FuelTank("RIGHT", "右主油箱", 27.0, 30000),
                        new FuelTank("CENTER", "中央油箱", 27.5, 40000)),
                List.of(
                        new EnvelopePoint(90000, 12, 36),
                        new EnvelopePoint(130000, 13, 34),
                        new EnvelopePoint(181000, 15, 32))));
    }

    private static void register(AircraftType t) {
        TYPES.put(t.code(), t);
    }

    public static AircraftType get(String code) {
        AircraftType t = TYPES.get(code);
        if (t == null) throw new IllegalArgumentException("未知机型: " + code + "，可用: " + TYPES.keySet());
        return t;
    }

    public static Map<String, AircraftType> all() {
        return TYPES;
    }
}
