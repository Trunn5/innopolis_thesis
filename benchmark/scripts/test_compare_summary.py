import csv
import json
from pathlib import Path
import tempfile
import unittest

from compare import FLAGS, SEED, trials
from compare_summary import MEASURES, aggregate, validate


class ComparisonSummaryTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        plan = list(trials(False))
        manifest = dict(order=plan, seed=SEED, pilot=False, command=['java', *FLAGS, '2', '5'])
        (self.root / 'manifest.json').write_text(json.dumps(manifest))
        self.rows = []
        for block, model, api, slots in plan:
            row = dict.fromkeys(MEASURES, 1)
            row.update(block=block, model=model, api=api, slots=slots, elapsed_s=5, successes=100,
                       rps=20, inner_n=60, hold_ms=20, mean_calls=0.4,
                       service_thread='worker' if api == 'sync' else 'service-timer',
                       publish_thread='publisher', completion_thread='worker', cpu_thread='worker')
            self.rows.append(row)

    def load(self):
        with (self.root / 'runs.csv').open('w', newline='') as f:
            writer = csv.DictWriter(f, fieldnames=self.rows[0])
            writer.writeheader()
            writer.writerows(self.rows)
        return validate(self.root)

    def test_incomplete_block(self):
        self.rows.pop()
        with self.assertRaisesRegex(ValueError, 'incomplete'):
            self.load()

    def test_duplicate(self):
        self.rows[0] = self.rows[1]
        with self.assertRaisesRegex(ValueError, 'order'):
            self.load()

    def test_miscount(self):
        self.rows[0]['successes'] = 101
        with self.assertRaisesRegex(ValueError, 'rate'):
            self.load()

    def test_timer_isolation(self):
        self.rows[0]['completion_thread'] = 'service-timer'
        with self.assertRaisesRegex(ValueError, 'continuation'):
            self.load()

    def test_pair_before_aggregation_and_control_direction(self):
        data = self.load()
        for i, java, zio in zip(range(1, 6), [10, 10, 100, 100, 100], [10, 10, 100, 10, 10]):
            data[i, 'java', 'sync', 64]['rps'] = java
            data[i, 'zio', 'sync', 64]['rps'] = zio
        summary, pairs = aggregate(data)
        self.assertEqual(len(summary), 22)
        self.assertEqual(len(pairs), 36)
        sync = [p for p in pairs if p['slots'] == 64 and p['api'] == 'sync' and p['metric'] == 'rps']
        zio = next(p for p in sync if p['numerator'] == 'zio')
        self.assertEqual(zio['median'], 1)
        self.assertEqual(zio['blocks_pass'], 3)
        control = next(p for p in sync if p['denominator'] == 'small')
        self.assertEqual(control['median'], 5)
        self.assertEqual(control['median_pass'], 1)


if __name__ == '__main__':
    unittest.main()
