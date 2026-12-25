"""Summarize the local Kotlin replay scenario with nearest-rank percentiles."""
import csv
import math
import sys
from collections import defaultdict

with open(sys.argv[1], newline="", encoding="utf-8") as timings:
    samples = defaultdict(list)
    for row in csv.DictReader(timings):
        samples[row["operation"]].append(int(row["microseconds"]) / 1000)

for operation, expected in (("dish_post", 100), ("crack_get", 30)):
    values = sorted(samples[operation])
    if len(values) != expected:
        raise SystemExit(f"Expected {expected} samples for {operation}, got {len(values)}")
    p50, p95 = (values[math.ceil(q * len(values)) - 1] for q in (0.50, 0.95))
    print(f"{operation}  n={len(values)}  p50={p50:.1f} ms  p95={p95:.1f} ms  max={values[-1]:.1f} ms")
