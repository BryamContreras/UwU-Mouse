import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from analyze_mouse_onset import ACK, CAPTURE, SUBMIT, WORKER, analyze, down_stages, focus_overlaps, stats, windows


MS = 1_000_000


class FocusOverlapTests(unittest.TestCase):
    def fixture(self):
        # Uptime 93–152 ms spans a receiver interval starting at 100 ms.
        slow = [7, 92, 1093 * MS, 59 * MS]
        return dict(backendWindowDumpTiming=[1091 * MS, 1142 * MS, 2, 1152 * MS, 1182 * MS, 1],
                    backendMoveTiming=dict(columns=["sequence", "eventTimeUptimeMs",
                                                   "focusStartedElapsedNanos", "focusNanos"],
                                           recentSlow=[slow], worst=slow))

    def test_operation_started_before_gap_and_worst_is_not_counted_twice(self):
        result = focus_overlaps(self.fixture(), 100 * MS, 157 * MS, (1000 * MS, 1000 * MS + 500))
        self.assertEqual(len(result), 1)
        self.assertEqual(result[0]["dumpKinds"], [2])
        self.assertEqual(result[0]["startRelativeMs"], -7)
        self.assertAlmostEqual(result[0]["minOverlapMs"], 51.9995)

    def test_ambiguous_or_incompatible_clocks_are_not_matched(self):
        self.assertEqual(focus_overlaps(self.fixture(), 152 * MS - 10, 157 * MS, (1000 * MS, 1000 * MS + 500)), [])
        for bounds in ((1000 * MS, 1001 * MS), (1002 * MS, 1002 * MS), (42, 41)):
            with self.assertRaises(ValueError):
                focus_overlaps(self.fixture(), 100 * MS, 157 * MS, bounds)


def fixture():
    events, touches, phases, results = [], [], [], []

    def stage(name, source, at, action=-1):
        events.append(dict(stage=name, sequence=len(events) + 1, sourceTimeNanos=source * MS,
                           observedTimeNanos=at * MS, action=action, eventTimeMs=source if action >= 0 else -1))

    def callback(at, action):
        touches.append(dict(kind="touch", action=action, receiptMonotonicNanos=at * MS, historySize=0))

    for start in (1000, 1160):
        phases.append(dict(startNs=start * MS, lateInvalid=False))
        results.append(dict(startMonotonicNanos=start * MS, receiptLatencyNanos=12 * MS))
        stage(CAPTURE, start, start + 1)
        stage(CAPTURE, start + 2, start + 3)
        stage(WORKER, start + 2, start + 4)
        if start == 1000:
            stage(SUBMIT, start + 4, start + 4, 0)
            stage(ACK, start + 4, start + 7, 0)
            callback(start + 10, 0)
        stage(SUBMIT, start + 8, start + 8, 2)
        stage(ACK, start + 8, start + 13, 2)
        callback(start + 12, 2)

    mapper = dict(active=True, releaseUnverified=False, activePackage="receiver",
                  backendSessionId=4, backendTimingSessionId=4, cameraMotionFreshness=dict(expiredSamples=0))
    receiver = dict(observationId="observation", activityId="activity", displayId=0, windowFocused=True,
                    package="receiver", width=3088, height=1440)
    trace = dict(clock="CLOCK_MONOTONIC", startedMonotonicNanos=900 * MS, deadlineMonotonicNanos=1500 * MS)
    return {
        "source-report": dict(workload="latency", sourceCleaned=True, commandCount=1, intervalUs=2000,
                              trials=[dict(command="pair x 24 2 2000 150000", phases=phases)]),
        "result": dict(receiverErrors=[], sequenceErrorDelta=0, missingOnsetWithin125msOrNextPhase=0,
                       eligibleOnsetPhases=2, onsetSamples=results),
        "uwu-before": dict(mapper, nativeCapture=dict(nativeCaptureId=1, rawMotionSamples=0)),
        "uwu-after": dict(mapper, nativeCapture=dict(active=True, nativeCaptureId=1, mouseRateHz=500,
                           rawMotionSamples=4, deliveredMotionSamples=4, discardedMotionSamples=0)),
        "receiver-before": receiver,
        "receiver-live": dict(receiver, activityResumed=True, pendingContactIds=[],
                              latencyProbe=dict(trace, samples=touches, samplesIncluded=True, sampleLimitReached=False)),
        "stages-start": dict(clock="CLOCK_MONOTONIC", runId="run", capacity=4096,
                             startedTimeNanos=900 * MS, deadlineTimeNanos=1500 * MS),
        "stages": dict(runId="run", records=events),
    }


class MouseOnsetTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name)
        self.data = fixture()

    def analyze(self):
        for name, record in self.data.items():
            (self.path / f"{name}.json").write_text(json.dumps(record), encoding="utf-8")
        return analyze(self.path)

    def test_coalesced_worker_new_contact_and_receipt_before_ack(self):
        result = self.analyze()
        self.assertEqual(result["newContact"]["downSubmitToAck"]["p50"], 3)
        self.assertEqual(result["newContact"]["downAckToMoveSubmit"]["p50"], 1)
        self.assertNotIn("downSubmitToAck", result["held"])
        self.assertEqual(result["held"]["captureToWorker"]["p50"], 3)
        self.assertEqual(result["all"]["receiptMinusAck"]["p99"], -1)
        self.assertEqual(result["all"]["sourceToReceipt"]["n"], 2)

    def test_late_source_excluded(self):
        self.data["source-report"]["trials"][0]["phases"][0]["lateInvalid"] = True
        self.data["result"]["onsetSamples"].pop(0)
        self.data["result"]["eligibleOnsetPhases"] = 1
        result = self.analyze()
        self.assertEqual(result["newContact"], {})
        self.assertEqual(result["late"], 1)
        self.assertFalse(result["startsWithValidBurst"])

    def test_rejects_mismatched_or_incomplete_captures(self):
        for name, key, value in [
            ("stages", "runId", "previous"), ("stages", "overwrittenCount", 1),
            ("uwu-after", "active", False), ("uwu-after", "releaseUnverified", True),
            ("uwu-before", "backendSessionId", 3), ("receiver-before", "observationId", "older"),
            ("receiver-live", "width", 1440), ("receiver-live", "activityId", "replacement"),
            ("receiver-live", "windowFocused", False), ("receiver-live", "pendingContactIds", [9]),
            ("result", "sequenceErrorDelta", 1), ("result", "missingOnsetWithin125msOrNextPhase", 1),
            ("source-report", "sourceCleaned", False), ("source-report", "intervalUs", 4000),
        ]:
            with self.subTest(field=key), self.assertRaises(ValueError):
                self.data = fixture()
                self.data[name][key] = value
                self.analyze()

    def test_equal_native_counters_cannot_hide_missing_input(self):
        self.data["uwu-after"]["nativeCapture"].update(rawMotionSamples=3, deliveredMotionSamples=3)
        with self.assertRaisesRegex(ValueError, "Incomplete input"):
            self.analyze()

    def test_missing_ack_or_nonmatching_sample(self):
        self.data["stages"]["records"].pop()
        with self.assertRaisesRegex(ValueError, "submit/ACK"):
            self.analyze()
        self.data = fixture()
        self.data["stages"]["records"][2]["sourceTimeNanos"] += 1
        with self.assertRaisesRegex(ValueError, "Unmatched worker"):
            self.analyze()

    def test_nearest_rank_and_exclusive_window(self):
        self.assertEqual(stats(range(1, 171))["p99"], 169)
        self.assertIsNone(stats([])["p50"])
        lookup = windows([{"t": 125 * MS}, {"t": 0}], "t")
        self.assertEqual(lookup(0), [{"t": 0}])

    def test_cross_check_receiver_and_contact(self):
        self.data["result"]["onsetSamples"][0]["receiptLatencyNanos"] += 1
        with self.assertRaisesRegex(ValueError, "Receiver result mismatch"):
            self.analyze()
        self.data = fixture()
        self.data["receiver-live"]["latencyProbe"]["samples"].pop(0)
        with self.assertRaisesRegex(ValueError, "Contact mismatch"):
            self.analyze()

    def test_rejects_overlapping_bursts(self):
        self.data["source-report"]["trials"][0]["phases"][1]["startNs"] = 1125 * MS - 1
        with self.assertRaisesRegex(ValueError, "Overlapping"):
            self.analyze()

    def test_down_history_is_optional_and_retains_first_beyond_ring(self):
        self.assertIsNone(self.analyze()["backendDown"])
        columns = ["sequence", "eventTimeUptimeMs", "totalNanos", "focusNanos", "journalPrepareNanos",
                   "submitToFrameworkNanos", "frameworkNanos", "frameworkToAckNanos", "journalAckNanos"]
        events = [dict(stage=SUBMIT, action=0, eventTimeMs=100+i) for i in range(70)]
        rows = [[i+1, 100+i, (6+i)*MS, (1+i)*MS, MS, MS, MS, MS, MS] for i in range(70)]
        timing = dict(columns=columns, sampleCount=70, first=rows[0], recent=rows[-64:])
        report = down_stages(timing, events)
        self.assertEqual(report["first"]["focusMs"], 1)
        self.assertEqual(report["recent"]["focusMs"]["p50"], 38)
        self.assertEqual(report["retained"], 64)
        rows[-1][2] += 1
        with self.assertRaisesRegex(ValueError, "Inconsistent DOWN durations"):
            down_stages(timing, events)
        rows[0][1] += 1
        with self.assertRaisesRegex(ValueError, "Unmatched DOWN timestamp"):
            down_stages(timing, events)


if __name__ == "__main__":
    unittest.main()
