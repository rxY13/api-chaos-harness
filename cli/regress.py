"""Sequential regression for the bundled approval fixture."""
import argparse
import http.client
import json
import math
import os
from pathlib import Path


def loopback(host):
    if host not in ("localhost", "127.0.0.1", "::1"):
        raise ValueError("仅限本机回环")
    return "127.0.0.1" if host == "localhost" else host


def number(value):
    return type(value) in (int, float) and math.isfinite(value)



RESOURCES = Path(__file__).resolve().parents[1] / "src/main/resources"
BVA = json.loads((RESOURCES / "suite-bva.json").read_text(encoding="utf8"))
SUITE = json.loads((RESOURCES / "suite.json").read_text(encoding="utf8"))


def quantities(low, high):
    if type(low) is not int or type(high) is not int or not 1 <= low <= high <= 10:
        raise ValueError("数量范围应在 1 到 10 之间")
    return sorted({low, (low + high) // 2, high})


def validate(report, units):
    try:
        return _validate(report, units)
    except (KeyError, TypeError, IndexError, AttributeError, ValueError, OverflowError):
        return False


def _validate(report, units):
    c = report["concurrency"]
    calls = c["calls"]
    winners = [r["order"] for r in calls if r["status"] == 200]
    ledger = c["summary"]["response"]
    boundaries = report["boundaries"]
    expected = [case["status"] for case in BVA]
    repeats = c["sameOrder"]["calls"]
    steps = report["steps"]
    return (
        report["ok"] is True
        and type(report["units"]) is int and report["units"] == units
        and type(units) is int
        and all(type(ledger[k]) is int for k in ("stock", "sold", "pending", "approved"))
        and all(number(c[k]) for k in ("p50ms", "p95ms", "p99ms", "ops"))
        and sorted(r["status"] for r in repeats) == [200, 409, 409, 409]
        and c["isolation"]["status"] == 403
        and c["ok"] is True and len(calls) == 8 and len(winners) == len(set(winners)) == 3
        and sum(r["status"] == 409 for r in calls) == 5
        and all(sum(x["order"] == r["order"] for x in calls) == 2
                and r["response"]["id"] == r["order"]
                and r["response"]["state"] == ("APPROVED" if r["order"] in winners else "PENDING")
                for r in calls)
        and [ledger[k] for k in ("stock", "sold", "pending", "approved")] == [1, 9, 1, 3]
        and 0 < c["p50ms"] <= c["p95ms"] <= c["p99ms"] and c["ops"] > 0
        and [x["status"] for x in boundaries] == expected
        and all(x["ok"] is True for x in boundaries)
        and [s["status"] for s in steps] == [s["status"] for s in SUITE]
        and all(s["ok"] is True and number(s["ms"]) and number(s["sla"]) and 0 <= s["ms"] <= s["sla"] for s in steps)
        and all(s["header"] == "v1" for s in steps[1:])
        and all(type(s["response"]["stock"]) is int and type(s["response"]["approved"]) is int and s["response"]["stock"] == 10 - units for s in steps[-2:])
        and steps[-1]["response"]["approved"] == 1
        and steps[-1]["response"]["state"] == "APPROVED"
    )


def run(units):
    port = int(os.getenv("FIXTURE_PORT", "18621"))
    if not 1024 <= port <= 65535:
        raise ValueError("端口不在测试范围")
    conn = http.client.HTTPConnection(loopback("127.0.0.1"), port, timeout=25)
    try:
        conn.request("POST", "/runs", json.dumps({"units": units}),
                     {"Content-Type": "application/json"})
        response = conn.getresponse()
        if response.status != 200:
            raise RuntimeError(f"运行服务返回 HTTP {response.status}")
        raw = response.read(262145)
        if len(raw) > 262144:
            raise ValueError("报告超过大小上限")
        return json.loads(raw)
    finally:
        conn.close()


def summary(report):
    result = {}
    if isinstance(report, dict):
        for key in ("steps", "boundaries", "concurrency"):
            rows = report.get(key)
            if isinstance(rows, dict):
                rows = rows.get("calls")
            if isinstance(rows, list):
                result[key] = [
                    {k: v for k, v in row.items()
                     if k in ("status", "expectedStatus", "ms", "ok") and type(v) in (bool, int, float)}
                    for row in rows[:20] if isinstance(row, dict)]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--low", type=int, default=1)
    parser.add_argument("--high", type=int, default=10)
    args = parser.parse_args()
    failed = False
    for units in quantities(args.low, args.high):
        try:
            report = run(units)
        except (ValueError, OSError, RuntimeError, http.client.HTTPException) as err:
            print(f"{units} 件 请求失败", type(err).__name__)
            failed = True
            continue
        ok = validate(report, units)
        print(f"{units} 件", "通过" if ok else "失败")
        if not ok:
            failed = True
            Path("snapshots").mkdir(exist_ok=True)
            Path(f"snapshots/{units}.json").write_text(
                json.dumps(summary(report), ensure_ascii=False, indent=2), encoding="utf-8")
    return int(failed)


if __name__ == "__main__":
    raise SystemExit(main())
