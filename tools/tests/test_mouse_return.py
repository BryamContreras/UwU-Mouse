import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from analyze_mouse_return import balanced_reports, contact_balance, verify_probe


def contact(seq, x, y, end_x, end_y):
    return [dict(sequence=seq + 2 * action, action=action, pointerCount=1, downTimeUptimeMs=seq,
                 eventTimeUptimeMs=seq + action, contacts=[dict(id=9, x=a, y=b)])
            for action, (a, b) in enumerate(((x, y), (end_x, end_y)))]


class ReturnTests(unittest.TestCase):
    def test_only_a_confirmed_terminal_up_may_follow_the_probe_deadline(self):
        rows = contact(1, 10, 10, 10, 10)
        rows[-1]["receiptUptimeMs"] = 15
        samples = [dict(kind="touch", touchSequence=i, action=action)
                   for i, action in enumerate((0, 2), 1)]
        live = dict(totalTouchEvents=3, transitions=rows, touchTransitions=2,
                    lastReceivedEvent=rows[-1], lastReceivedTransition=rows[-1],
                    latencyProbe=dict(samplesIncluded=True, sampleLimitReached=False,
                                      samples=samples, deadlineMonotonicNanos=14_000_000))
        self.assertTrue(verify_probe(live))
        for edit in (dict(lastReceivedEvent={}), dict(totalTouchEvents=4),
                     dict(latencyProbe=dict(live["latencyProbe"], deadlineMonotonicNanos=16_000_000))):
            with self.assertRaises(ValueError):
                verify_probe(dict(live, **edit))
        samples.append(dict(kind="touch", touchSequence=3, action=1))
        self.assertFalse(verify_probe(live))

    def test_edge_reanchoring_is_not_counted_as_reverse_motion(self):
        result = contact_balance(contact(1, 100, 40, 450, 50) + contact(5, 100, 40, -250, 29))
        self.assertEqual((0, -1), (result["x"], result["y"]))
        self.assertEqual([350, -350], [c["dx"] for c in result["contacts"]])

    def test_equal_opposite_contact_errors_remain_visible(self):
        result = contact_balance(contact(1, 100, 20, 98, 20) + contact(7, 100, 20, 102, 20))
        self.assertEqual(0, result["x"])
        self.assertEqual([-2, 2], [c["dx"] for c in result["contacts"]])

    def test_missing_up_cancel_and_mismatched_stream_are_rejected(self):
        rows = contact(1, 0, 0, 10, 0)
        for edit in (dict(action=3), dict(sequence=1), dict(downTimeUptimeMs=2), dict(pointerCount=2),
                     dict(contacts=[dict(id=0, x=1, y=1)]), dict(contacts=[dict(id=9, x=float("nan"), y=1)])):
            with self.assertRaises(ValueError):
                contact_balance([rows[0], {**rows[1], **edit}])
        with self.assertRaises(ValueError):
            contact_balance(rows[:1])

    def test_counts_must_balance_on_each_trial(self):
        trial = dict(command="pair x -48 4 2000 150000", phases=[{}, {}],
                     end="END forwardSent=4 reverseSent=4 forwardSum=-48 reverseSum=48")
        source = dict(intervalUs=2000, commandCount=1, sourceCleaned=True, trials=[trial])
        self.assertEqual(8, balanced_reports(source))
        for label in ("forwardSent", "reverseSent", "forwardSum", "reverseSum"):
            damaged = dict(trial, end=trial["end"].replace(label + "=", label + "=0"))
            with self.assertRaises(ValueError):
                balanced_reports(dict(source, trials=[damaged]))
