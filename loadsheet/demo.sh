#!/bin/bash
# 载重平衡服务演示脚本（服务需已在 localhost:8080 运行）
set -e
BASE="${BASE:-http://localhost:8080}"
JQ=$(command -v jq || echo cat)

step() { echo; echo "========== $1 =========="; }

step "1. 查看可用机型"
curl -s $BASE/api/aircraft-types | $JQ

step "2. 正常配载：FJ-200 计算并签发舱单"
RESP=$(curl -s -X POST $BASE/api/loadsheet -d '{
  "flightNo": "FJ8801",
  "aircraftType": "FJ-200",
  "pax": {"OA": {"adults": 42, "children": 2}, "OB": {"adults": 50, "children": 3}, "OC": {"adults": 45, "children": 1, "infants": 2}},
  "holds": {"FWD": {"baggageKg": 1600, "cargoKg": 2200, "mailKg": 150}, "AFT": {"baggageKg": 1400, "cargoKg": 1500}},
  "fuelLiters": 14000, "fuelDensity": 0.798, "taxiFuelKg": 250, "tripFuelKg": 7800
}')
echo "$RESP" | $JQ '{flightId, ok: .loadsheet.ok, weights: .loadsheet.weights, cg: .loadsheet.cg, checks: [.loadsheet.checks[] | {check, ok}]}'
FLIGHT=$(echo "$RESP" | python3 -c "import json,sys; print(json.load(sys.stdin)['flightId'])")
echo "flightId = $FLIGHT"

step "3. 前货舱超限：FWD 装 7000kg（限 6200kg），触发挪货建议"
curl -s -X POST $BASE/api/loadsheet -d '{
  "flightNo": "FJ8802",
  "aircraftType": "FJ-200",
  "pax": {"OA": {"adults": 40}, "OB": {"adults": 45}, "OC": {"adults": 40}},
  "holds": {"FWD": {"baggageKg": 1500, "cargoKg": 5500}, "AFT": {"baggageKg": 1200, "cargoKg": 800}},
  "fuelLiters": 12000, "fuelDensity": 0.80, "taxiFuelKg": 250, "tripFuelKg": 7000
}' | $JQ '{ok: .loadsheet.ok, checks: [.loadsheet.checks[] | select(.ok == false)], moveSuggestions: .loadsheet.moveSuggestions, unresolved: .loadsheet.unresolved}'

step "4. 联合限重超限：FJ-300 前+中舱合计 26000kg（联合限 24000kg）"
curl -s -X POST $BASE/api/loadsheet -d '{
  "flightNo": "FJ9901",
  "aircraftType": "FJ-300",
  "pax": {"OA": {"adults": 60}, "OB": {"adults": 60}, "OC": {"adults": 70}, "OD": {"adults": 45}},
  "holds": {"FWD": {"baggageKg": 3000, "cargoKg": 11000}, "MID": {"baggageKg": 2500, "cargoKg": 9500}, "AFT": {"baggageKg": 2000, "cargoKg": 1500}},
  "fuelLiters": 60000, "fuelDensity": 0.803, "taxiFuelKg": 400, "tripFuelKg": 42000
}' | $JQ '{ok: .loadsheet.ok, checks: [.loadsheet.checks[] | select(.ok == false)], moveSuggestions: .loadsheet.moveSuggestions}'

step "5. 临时减客 3 人（容差内 → 只发更正）"
curl -s -X POST $BASE/api/flights/$FLIGHT/lmc -d '{
  "changes": [{"type": "OFFLOAD_PAX", "zone": "OC", "adults": 3}]
}' | $JQ '{decision, alertCaptain, deltaTowKg, deltaTowCgPctMac, reason}'

step "6. 临时换座 2 人 OC→OB（与减客累计仍在容差内 → 只发更正）"
curl -s -X POST $BASE/api/flights/$FLIGHT/lmc -d '{
  "changes": [{"type": "SEAT_MOVE", "from": "OC", "to": "OB", "count": 2}]
}' | $JQ '{decision, alertCaptain, deltaTowKg, deltaTowCgPctMac, reason}'

step "7. 临时拉货 2000kg（超容差 → 重出舱单并提醒机长）"
curl -s -X POST $BASE/api/flights/$FLIGHT/lmc -d '{
  "changes": [{"type": "OFFLOAD_CARGO", "compartment": "FWD", "cargoKg": 2000}]
}' | $JQ '{decision, alertCaptain, deltaTowKg, deltaTowCgPctMac, reason}'

step "8. 查看航班舱单历史"
curl -s $BASE/api/flights/$FLIGHT | $JQ '.history'
