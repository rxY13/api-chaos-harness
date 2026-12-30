"""Measure only the concurrent multi-order window of each run."""
from regress import run, validate


def main():
    samples = []
    elapsed = 0
    for i in range(35):
        report = run(3)
        if not validate(report, 3):
            raise RuntimeError(f"回归失败，报告编号 {report.get('id')}")
        if i >= 5:
            c = report["concurrency"]
            samples.extend(row["ns"] for row in c["calls"])
            elapsed += c["elapsedNs"]
    samples.sort()
    print("samples", len(samples), "ops", round(len(samples)*1e9/elapsed, 2))
    for p in (50, 95, 99):
        print(f"P{p}", samples[(len(samples)*p+99)//100-1]/1e6, "ms")


if __name__ == "__main__":
    main()
