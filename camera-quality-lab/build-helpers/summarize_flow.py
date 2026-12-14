#!/usr/bin/env python3
"""Aggregate only complete runs. Do not mix early pressure stops with steady throughput."""
import collections
import csv
import json
import statistics
import sys


def convert(lines):
    buckets=collections.defaultdict(list)
    for row in csv.DictReader(lines):
        key=(row["scheduler"],row["profile"],float(row["goodput_mbps"]),int(row["scene"]))
        buckets[key].append(row)
    samples={len(rows) for rows in buckets.values()}
    assert len(buckets)==7*3*11 and len(samples)==1
    n=samples.pop()
    result={"synthetic":True,"note":"Idealized event model; not RF, camera or Windows measurements.",
            "replicates_per_condition":n,"total_runs":n*len(buckets),"scenarios":[]}
    def quantiles(data):
        data=sorted(data)
        return {key:round(value,3) for key,value in
                (("min",min(data)),("median",statistics.median(data)),("max",max(data)))}
    for (scheduler,profile,rate,scene), rows in buckets.items():
        complete=[r for r in rows if r["status"]=="complete"]
        stops=[r for r in rows if r["status"]=="guard_stop"]
        assert len(complete)+len(stops)==n
        record={"scheduler":scheduler,"profile":profile,"input_mbps":rate,"scene":scene,
                "complete":len(complete),"guard_stops":len(stops)}
        if complete:
            assert all(float(r["simulated_seconds"])>119 for r in complete)
            for k in ("delivered_per_sec","p95_arrival_ms","p95_simulated_age_ms","skips"):
                record[k]=quantiles([float(r[k]) for r in complete])
        if stops:
            record["guard_stop_seconds"]=quantiles([float(r["simulated_seconds"]) for r in stops])
        result["scenarios"].append(record)
    return result


if __name__=="__main__":
    print(json.dumps(convert(sys.stdin),indent=2))
