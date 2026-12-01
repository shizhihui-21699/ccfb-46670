# 航班载重平衡服务（Loadsheet）

航空公司地面配载演示系统：根据值机旅客、托运行李、货邮和加油量计算起飞重量与重心，
生成载重平衡舱单，并处理舱单发出后的临时改动（LMC）。

纯 JDK 21 实现，无任何外部依赖（HTTP 用 `com.sun.net.httpserver`，JSON 为内置迷你解析器）。

## 运行

```bash
./run.sh          # 编译并启动，默认端口 8080（PORT 环境变量可改）
./demo.sh         # 完整演示：正常配载 / 超限挪货 / 临时改动容差判定
```

## 计算口径

- **旅客标准重量**：成人 75 kg、儿童 38 kg、婴儿 10 kg（含手提行李）
- **燃油换算**：重量(kg) = 加油量(L) × 实测密度(kg/L)；先加满左右主油箱、剩余进中央油箱；
  耗油先烧中央油箱。滑行油在地面消耗，不计入起飞重量
- **重量链**：ZFW = DOW + 旅客 + 行李 + 货邮；TOW = ZFW + 起飞油；LAW = TOW − 航程油
- **重心**：力矩 = 重量 × 力臂（基准点机头），CG%MAC = (arm − LEMAC) / MAC × 100
- **校验**：MZFW / MTOW / MLW、各货舱限重、相邻舱联合限重、ZFW/TOW/LAW 三点重心包线
  （包线随重量分段线性插值）

## 容差口径（自定义）

舱单签发后发生临时改动（减客 / 拉货 / 换座）时，与**当前生效舱单**比较（改动累计）：

| 条件 | 判定 |
|---|---|
| \|ΔTOW\| ≤ 500 kg 且 \|ΔCG\| ≤ 0.5 %MAC 且全部校验通过 | `CORRECTION` 只发更正 |
| 任一不满足 | `REISSUE` 重出舱单 + `alertCaptain: true` 提醒机长，新舱单成为后续比较基准 |

## 挪货建议

货舱单舱限重或联合限重超限时，贪心生成挪货方案：从超限舱组中载货最多的舱挪出，
接收舱按"挪后重心最接近包线中点"选择，且接收后不得违反其自身限重与相关联合限重；
无足够富余容量时在 `unresolved` 中给出拉货建议。

## HTTP 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/aircraft-types` | 机型列表 |
| GET | `/api/aircraft-types/{code}` | 机型详情（区段/货舱/油箱/包线） |
| POST | `/api/loadsheet` | 计算并签发舱单，返回 `flightId` |
| GET | `/api/flights/{id}` | 当前生效舱单与改动历史 |
| POST | `/api/flights/{id}/lmc` | 临时改动，返回 CORRECTION / REISSUE 判定 |

### 签发舱单示例

```json
POST /api/loadsheet
{
  "flightNo": "FJ8801",
  "aircraftType": "FJ-200",
  "pax":   {"OA": {"adults": 42, "children": 2}, "OB": {"adults": 50}, "OC": {"adults": 45, "infants": 2}},
  "holds": {"FWD": {"baggageKg": 1600, "cargoKg": 2200, "mailKg": 150},
            "AFT": {"baggageKg": 1400, "cargoKg": 1500}},
  "fuelLiters": 14000, "fuelDensity": 0.798,
  "taxiFuelKg": 250, "tripFuelKg": 7800
}
```

### 临时改动示例

```json
POST /api/flights/{flightId}/lmc
{
  "changes": [
    {"type": "OFFLOAD_PAX",   "zone": "OC", "adults": 3},
    {"type": "SEAT_MOVE",     "from": "OC", "to": "OB", "count": 2},
    {"type": "OFFLOAD_CARGO", "compartment": "FWD", "cargoKg": 2000}
  ]
}
```

## 虚构机型

| 机型 | 座位 | MTOW | MZFW | 货舱 | 联合限重 |
|---|---|---|---|---|---|
| FJ-100 支线 | 90 (3 区) | 40400 | 33500 | FWD 2400 / AFT 1900 | FWD+AFT 3900 |
| FJ-200 窄体 | 180 (3 区) | 77500 | 61500 | FWD 6200 / AFT 5200 | FWD+AFT 9800 |
| FJ-300 宽体 | 300 (4 区) | 181000 | 130000 | FWD 15000 / MID 12000 / AFT 10000 | FWD+MID 24000, MID+AFT 19000 |

## 代码结构

```
src/com/airline/loadsheet/
├── Main.java                  入口
├── json/Json.java             迷你 JSON 解析/序列化
├── model/AircraftType.java    机型模型（区段/货舱/联合限重/油箱/包线）
├── model/LoadInput.java       配载输入（可变，供 LMC 修改）
├── data/Fleet.java            三种虚构机型数据
├── calc/LoadsheetCalculator.java  重量/重心/包线/限重计算
├── calc/LoadPlanner.java      超限挪货建议（贪心）
├── flight/FlightService.java  舱单签发、LMC、容差判定
└── api/ApiServer.java         HTTP 路由
```
