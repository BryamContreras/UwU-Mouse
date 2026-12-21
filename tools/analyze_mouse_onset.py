"""Correlate isolated UHID bursts, InputLatencyProbe and InputLab on CLOCK_MONOTONIC.

Usage: python tools/analyze_mouse_onset.py CAPTURE_DIR [...] --output onset.json
The unit is one burst, not an individual mouse report. Android may batch MOVE events.
"""

import argparse
import bisect
import json
import re
from pathlib import Path

from analyze_camera_latency import ACK, SUBMIT, TRANSITION_SUBMIT, pair_injection, valid_time


WINDOW_NS = 125_000_000
CAPTURE = "native_capture_binder_receipt"
WORKER = "mapper_mouse_worker_latest_sample"


def check(condition, message):
    if not condition:
        raise ValueError(message)


def stats(values):
    values = sorted(values)
    return {"n": len(values), **{
        key: values[(len(values) * p - 1) // 100] if values else None
        for key, p in (("p50", 50), ("p95", 95), ("p99", 99), ("max", 100))
    }}


def burst(start, events, touches):
    """Require an unambiguous first ordinary MOVE, including its serialized reply."""
    def observed(row):
        return row["observedTimeNanos"]

    def first(stage, action=None):
        return next((r for r in events if r["stage"] == stage
                     and (action is None or r["action"] == action)), None)

    capture, worker = first(CAPTURE), first(WORKER)
    submit, ack = first(SUBMIT, 2), first(ACK, 2)
    check(all((capture, worker, submit, ack)), f"Incomplete MOVE path at {start}")
    down, down_ack = first(SUBMIT, 0), first(ACK, 0)
    move = next((r for r in touches if r["action"] == 2), None)
    check(move is not None, f"Missing MOVE callback at {start}")
    received = move["receiptMonotonicNanos"]
    check(submit["sequence"] < ack["sequence"] and observed(submit) <= observed(ack)
          and submit["eventTimeMs"] == ack["eventTimeMs"], f"Unmatched first MOVE at {start}")
    check(start <= capture["sourceTimeNanos"] <= observed(capture) <= observed(worker)
          <= observed(submit) <= received, f"Overlapping or disordered burst at {start}")
    check(any(r["stage"] == CAPTURE and r["sourceTimeNanos"] == worker["sourceTimeNanos"]
              and observed(r) <= observed(worker) for r in events), "Unmatched worker sample")
    # ACK and receiver can race. Never clamp a negative signed offset to zero.
    times = {
        "sourceToCapture": observed(capture) - start,
        "captureToWorker": observed(worker) - observed(capture),
        "workerToSubmit": observed(submit) - observed(worker),
        "sourceToSubmit": observed(submit) - start,
        "submitToAck": observed(ack) - observed(submit),
        "receiptMinusAck": received - observed(ack),
        "sourceToReceipt": received - start,
    }
    downs = [r for r in touches if r["action"] == 0]
    check(len(downs) == int(bool(down)) and (not downs or
          observed(down) <= downs[0]["receiptMonotonicNanos"] <= received)
          and all(r["action"] in (0, 2) for r in touches if r["receiptMonotonicNanos"] <= received),
          f"Contact mismatch at {start}")
    if down:
        check(down_ack and observed(worker) <= observed(down) <= observed(down_ack) <= observed(submit),
              f"Invalid DOWN at {start}")
        times["downSubmitToAck"] = observed(down_ack) - observed(down)
        times["downAckToMoveSubmit"] = observed(submit) - observed(down_ack)
    return {"startNs": start, "newContact": bool(down), "historySize": move["historySize"],
            "ms": {key: ns / 1e6 for key, ns in times.items()}}


def windows(rows, field):
    rows = sorted(rows, key=lambda row: row[field])
    stamps = [row[field] for row in rows]
    return lambda start: rows[bisect.bisect_left(stamps, start):bisect.bisect_left(stamps, start + WINDOW_NS)]


def summarize(samples):
    keys = sorted({name for s in samples for name in s["ms"]})
    return {key: stats(s["ms"][key] for s in samples if key in s["ms"]) for key in keys}


def expected_reports(source):
    count = 0
    for trial in source["trials"]:
        command = re.fullmatch(r"pair [xy] -?[1-9]\d* ([1-9]\d*) (\d+) (\d+)", trial["command"])
        check(command and int(command[2]) == source["intervalUs"] and len(trial["phases"]) == 2,
              "Malformed pair or inconsistent source interval")
        count += 2 * int(command[1])
    return count


def down_stages(timing, records):
    """Check the available accepted DOWNs before interpreting any backend durations."""
    if timing is None:
        return None  # Older builds have no backend DOWN history.
    submitted = [r["eventTimeMs"] for r in records if r["stage"] == SUBMIT and r["action"] == 0]
    columns, rows = timing["columns"], timing["recent"]
    fields = ("focusNanos", "journalPrepareNanos", "submitToFrameworkNanos",
              "frameworkNanos", "frameworkToAckNanos", "journalAckNanos")
    check(len(set(columns)) == len(columns)
          and set(fields + ("sequence", "eventTimeUptimeMs", "totalNanos")).issubset(columns),
          "Invalid backend timing schema")
    count = timing["sampleCount"]
    check(count == len(submitted) and len(rows) == min(count, 64), "Unmatched DOWN history")

    def decode(row, sequence):
        check(len(row) == len(columns), "Invalid DOWN row")
        data = dict(zip(columns, row))
        check(data["sequence"] == sequence and data["eventTimeUptimeMs"] == submitted[sequence - 1],
              "Unmatched DOWN timestamp")
        check(all(type(data[k]) is int and data[k] >= 0 for k in fields)
              and sum(data[k] for k in fields) == data["totalNanos"], "Inconsistent DOWN durations")
        return {k.removesuffix("Nanos") + "Ms": data[k] / 1e6 for k in fields + ("totalNanos",)}

    first = decode(timing["first"], 1) if count else None
    recent = [decode(row, i) for i, row in enumerate(rows, count - len(rows) + 1)]
    if count and count == len(rows):
        check(rows[0] == timing["first"], "First DOWN changed")
    return {"accepted": count, "retained": len(rows), "first": first,
            "recent": {k: stats(row[k] for row in recent) for k in first or ()}}


def focus_overlaps(after, interval_start_ns, interval_end_ns, offsets):
    """Bound possible focus overlap after calibrating elapsedRealtime with CLOCK_MONOTONIC."""
    history = after["backendMoveTiming"]
    columns = history["columns"]
    retained = history["recentSlow"][:]
    if history["worst"] and history["worst"] not in retained:
        retained.append(history["worst"])
    timing = after["backendWindowDumpTiming"]
    check(len(timing) % 3 == 0, "Incomplete dump timestamps")
    dumps = list(zip(timing[::3], timing[1::3], timing[2::3]))
    low, high = offsets
    check(0 <= low <= high <= low + 500_000 and interval_start_ns < interval_end_ns, "Invalid clock bounds")
    overlaps = []
    for sample in retained:
        check(len(sample) == len(columns), "Malformed MOVE timing")
        row = dict(zip(columns, sample))
        start, duration = row["focusStartedElapsedNanos"], row["focusNanos"]
        check(start - low >= row["eventTimeUptimeMs"] * 1_000_000, "Clock offset inconsistent with event")
        end = start + duration
        # Require real overlap for every possible offset in the calibration range.
        overlap = min(end - high, interval_end_ns) - max(start - low, interval_start_ns)
        if duration < 10_000_000 or overlap <= 0:
            continue
        overlaps.append({
            "sequence": row["sequence"],
            "focusMs": duration / 1e6,
            "startRelativeMs": (start - low - interval_start_ns) / 1e6,
            "minOverlapMs": overlap / 1e6,
            "dumpKinds": [kind for a, b, kind in dumps if a < end and b > start],
        })
    return overlaps


def analyze(directory, clock_bounds=None):
    def read(name):
        return json.loads((directory / (name + ".json")).read_text(encoding="utf-8-sig"))

    source, result = read("source-report"), read("result")
    before, after = read("uwu-before"), read("uwu-after")
    receiver, live = read("receiver-before"), read("receiver-live")
    trace, meta = read("stages"), read("stages-start")
    probe, native = live["latencyProbe"], after["nativeCapture"]
    check(source["workload"] == "latency" and source["sourceCleaned"] and not source.get("captureError")
          and source["commandCount"] == len(source["trials"]), "Invalid source replay")
    check(before["active"] and after["active"] and native["active"] and not after["releaseUnverified"]
          and before["nativeCapture"]["nativeCaptureId"] == native["nativeCaptureId"] > 0
          and before["backendSessionId"] == after["backendSessionId"] == after["backendTimingSessionId"]
          and before["activePackage"] == after["activePackage"] == live["package"]
          and native["mouseRateHz"] * source["intervalUs"] == 1_000_000, "Mapper session changed or stopped")
    check(not native["discardedMotionSamples"] and not after["cameraMotionFreshness"]["expiredSamples"]
          and native["rawMotionSamples"] - before["nativeCapture"]["rawMotionSamples"] == expected_reports(source)
          and native["deliveredMotionSamples"] == native["rawMotionSamples"], "Incomplete input stream")
    identity = ("observationId", "activityId", "package", "displayId", "width", "height")
    check(all(receiver[key] == live[key] for key in identity) and receiver["windowFocused"]
          and live["windowFocused"] and live["activityResumed"] and not live["pendingContactIds"]
          and not result["receiverErrors"] and not result["sequenceErrorDelta"]
          and not result["missingOnsetWithin125msOrNextPhase"], "Incomplete receiver stream")
    check(probe["samplesIncluded"] and not probe["sampleLimitReached"] and trace["runId"] == meta["runId"]
          and all("CLOCK_MONOTONIC" in data["clock"] for data in (probe, meta)), "Invalid probes")
    rows = trace["records"]
    check(rows and len(rows) <= meta["capacity"] and not trace.get("overwrittenCount", 0) and all(
        row["sequence"] == rows[0]["sequence"] + i and row["stage"] != TRANSITION_SUBMIT
        and valid_time(row) for i, row in enumerate(rows)), "Invalid trace or compact operation")
    check(not pair_injection(rows)["pairing"], "Broken submit/ACK sequence")
    events = windows(rows, "observedTimeNanos")
    touches = windows([s for s in probe["samples"] if s["kind"] == "touch"], "receiptMonotonicNanos")
    phases = [p for trial in source["trials"] for p in trial["phases"]]
    check(phases and all(b["startNs"] - a["startNs"] >= WINDOW_NS for a, b in zip(phases, phases[1:]))
          and max(probe["startedMonotonicNanos"], meta["startedTimeNanos"]) <= phases[0]["startNs"]
          and phases[-1]["startNs"] + WINDOW_NS <= min(probe["deadlineMonotonicNanos"], meta["deadlineTimeNanos"]),
          "Overlapping or uncovered bursts")
    samples = [burst(p["startNs"], events(p["startNs"]), touches(p["startNs"]))
               for p in phases if not p["lateInvalid"]]
    check(samples and len(samples) == result["eligibleOnsetPhases"] == len(result["onsetSamples"])
          and all(s["startNs"] == r["startMonotonicNanos"]
                  and s["ms"]["sourceToReceipt"] == r["receiptLatencyNanos"] / 1e6
                  for s, r in zip(samples, result["onsetSamples"])), "Receiver result mismatch")
    if clock_bounds is not None:
        for sample, measured in zip(samples, result["onsetSamples"]):
            start = sample["startNs"]
            sample["retainedMoveFocusOverlaps"] = focus_overlaps(
                after, start, start + measured["receiptLatencyNanos"], clock_bounds)
    return {"rateHz": native["mouseRateHz"], "receiver": {key: live[key] for key in identity},
            "late": len(phases) - len(samples), "startsWithValidBurst": not phases[0]["lateInvalid"],
            "backendDown": down_stages(after.get("backendDownTiming"), rows),
            "all": summarize(samples), "newContact": summarize([s for s in samples if s["newContact"]]),
            "held": summarize([s for s in samples if not s["newContact"]]), "samples": samples}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captures", type=Path, nargs="+")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--clock-offset-ns", type=int, nargs=2, metavar=("LOW", "HIGH"),
                        help="Same awake session only. Bounds for elapsedRealtimeNanos minus nanoTime.")
    args = parser.parse_args()
    report = {"scope": "Virtual UHID to first MOVE receipt per isolated burst. No direction, physical "
                       "or presentation claim. Signed receiptMinusAck may be negative. Nearest-rank ms. "
                       "Backend DOWN timing includes accepted starts even for late source phases.",
              "clockOffsetBoundsNs": args.clock_offset_ns, "captures": {}}
    for directory in args.captures:
        try:
            report["captures"][str(directory)] = analyze(directory, args.clock_offset_ns)
        except (OSError, TypeError, ValueError, KeyError) as error:
            parser.error(f"{directory}: {error}")
    args.output.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
