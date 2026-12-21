"""Measure the signed sum of UP minus DOWN for balanced, single-camera UHID replays.

Usage: python tools/analyze_mouse_return.py CAPTURE_DIR [...] --output return.json
The net movement of a contact is not its path length or the game's camera angle.
"""

import argparse
import json
import math
import re
from pathlib import Path

from analyze_mouse_onset import check, expected_reports


def balanced_reports(source):
    expected = expected_reports(source)
    check(expected and source["sourceCleaned"] and not source.get("captureError")
          and source["commandCount"] == len(source["trials"]), "Incomplete source")
    for trial in source["trials"]:
        _, _, total, count, _, _ = trial["command"].split()
        fields = re.findall(r"\b(forwardSent|reverseSent|forwardSum|reverseSum)=(-?\d+)\b", trial["end"])
        check(len(fields) == 4 and dict(fields) == {
            "forwardSent": count, "reverseSent": count,
            "forwardSum": total, "reverseSum": str(-int(total)),
        }, "Unbalanced source pair")
    return expected


def contact_balance(transitions):
    check(transitions and len(transitions) % 2 == 0, "Incomplete contact")
    previous_sequence = 0
    previous_time = -1
    contacts = []
    for index, row in enumerate(transitions):
        check(row["sequence"] > previous_sequence and row["action"] == index % 2
              and row["pointerCount"] == len(row["contacts"]) == 1,
              "Expected single DOWN/UP pairs in order")
        point = row["contacts"][0]
        check(point["id"] == 9 and all(math.isfinite(point[key]) for key in ("x", "y")),
              "Expected finite camera coordinates")
        event = row["eventTimeUptimeMs"]
        check(event >= previous_time, "Out-of-order event")
        if index % 2 == 0:
            down, start = point, row["downTimeUptimeMs"]
            check(0 <= start <= event, "Invalid contact start")
        else:
            check(start == row["downTimeUptimeMs"], "Mismatched contact")
            contacts.append({"dx": point["x"] - down["x"], "dy": point["y"] - down["y"]})
        previous_time, previous_sequence = event, row["sequence"]
    return {"x": math.fsum(c["dx"] for c in contacts), "y": math.fsum(c["dy"] for c in contacts),
            "contacts": contacts}


def verify_probe(live):
    probe, rows = live["latencyProbe"], live["transitions"]
    events = [s for s in probe["samples"] if s["kind"] == "touch"]
    check(probe["samplesIncluded"] and not probe["sampleLimitReached"] and rows and events
          and len(rows) == live["touchTransitions"]
          and all(s["touchSequence"] == i for i, s in enumerate(events, 1))
          and any(e["action"] == 2 for e in events), "Incomplete touch probe")
    # The latency probe has a deadline. The receiver continues recording transitions
    # after it, including a possible final release by the inactivity timer.
    late_up = len(events) + 1 == live["totalTouchEvents"]
    if late_up:
        last = rows[-1]
        check(last == live["lastReceivedTransition"] == live["lastReceivedEvent"]
              and last["action"] == 1 and last["sequence"] == len(events) + 1
              and last["receiptUptimeMs"] * 1_000_000 >= probe["deadlineMonotonicNanos"],
              "Unverified release outside probe")
    check(len(events) + int(late_up) == live["totalTouchEvents"]
          and [(e["touchSequence"], e["action"]) for e in events if e["action"] != 2]
          == [(row["sequence"], row["action"]) for row in (rows[:-1] if late_up else rows)],
          "Transition stream mismatch")
    return late_up


def analyze(directory):
    def read(name):
        return json.loads((directory / (name + ".json")).read_text(encoding="utf-8-sig"))

    expected = balanced_reports(read("source-report"))
    before, after = read("uwu-before"), read("uwu-after")
    native = after["nativeCapture"]
    check(before["active"] and after["active"] and native["active"] and not after["releaseUnverified"]
          and before["backendSessionId"] == after["backendSessionId"]
          and before["nativeCapture"]["nativeCaptureId"] == native["nativeCaptureId"] > 0
          and not native["discardedMotionSamples"] and not after["cameraMotionFreshness"]["expiredSamples"]
          and native["rawMotionSamples"] - before["nativeCapture"]["rawMotionSamples"] == expected
          and native["deliveredMotionSamples"] == native["rawMotionSamples"], "Incomplete mapper capture")
    initial, live, result = read("receiver-before"), read("receiver-live"), read("result")
    check(all(initial[k] == live[k] for k in ("observationId", "activityId", "package", "displayId", "width", "height"))
          and before["activePackage"] == after["activePackage"] == live["package"]
          and initial["windowFocused"] and live["windowFocused"] and not initial["totalTouchEvents"]
          and not live["pendingContactIds"] and not live["omittedTransitions"]
          and not result["receiverErrors"] and not result["sequenceErrorDelta"]
          and not result["missingOnsetWithin125msOrNextPhase"], "Incomplete receiver observation")
    return {"reports": expected, "lateSourcePhases": result["lateSourcePhaseCount"],
            "finalReleaseAfterProbe": verify_probe(live), **contact_balance(live["transitions"])}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("captures", type=Path, nargs="+")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    report = {"scope": "Net camera contact displacement in pixels. Includes late and on-time pairs.",
              "captures": {}}
    for directory in args.captures:
        try:
            report["captures"][str(directory)] = analyze(directory)
        except (OSError, KeyError, ValueError, TypeError) as exc:
            parser.error(f"{directory}: {exc}")
    args.output.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
