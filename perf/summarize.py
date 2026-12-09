#!/usr/bin/env python3
"""Summarize a JMeter CSV result file. Prints one line of real aggregates."""

import csv
import math
import sys
from collections import Counter


def percentile(sorted_values, pct):
    if not sorted_values:
        return None
    rank = max(1, math.ceil(pct / 100 * len(sorted_values)))
    return sorted_values[rank - 1]


def main(path, label_filter):
    elapsed = []
    stamps = []
    codes = Counter()
    failures = 0
    with open(path, newline="") as handle:
        reader = csv.DictReader(handle)
        for row in reader:
            if label_filter and row.get("label") != label_filter:
                continue
            elapsed.append(int(row["elapsed"]))
            stamps.append(int(row["timeStamp"]))
            codes[row.get("responseCode", "")] += 1
            if row.get("success") != "true":
                failures += 1
    elapsed.sort()
    count = len(elapsed)
    if count == 0:
        print(f"file={path} label={label_filter or '*'} samples=0")
        return
    span_ms = max(stamps) - min(stamps)
    span_s = span_ms / 1000 if span_ms > 0 else 0
    qps = count / span_s if span_s else 0
    avg = sum(elapsed) / count
    print(
        "file={file} label={label} samples={samples} span_s={span:.3f} "
        "qps={qps:.2f} avg_ms={avg:.2f} p50_ms={p50} p95_ms={p95} p99_ms={p99} "
        "min_ms={min_ms} max_ms={max_ms} jmeter_failures={failures} "
        "failure_rate={rate:.6f} codes={codes}".format(
            file=path,
            label=label_filter or "*",
            samples=count,
            span=span_s,
            qps=qps,
            avg=avg,
            p50=percentile(elapsed, 50),
            p95=percentile(elapsed, 95),
            p99=percentile(elapsed, 99),
            min_ms=elapsed[0],
            max_ms=elapsed[-1],
            failures=failures,
            rate=failures / count,
            codes=dict(codes),
        )
    )


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "")
