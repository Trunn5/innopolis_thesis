"""Validate the full paired experiment, then emit cell statistics and paired ratios."""
import argparse
import csv
import json
import math
from pathlib import Path
from statistics import median, quantiles

from compare import CELLS, FLAGS, SEED, trials

MEASURES = ('rps', 'p99_ms', 'inner_p99_ms', 'cpu_us', 'rss_mib', 'peak_threads',
            'peak_calls', 'mean_calls', 'dispatch_ms', 'setup_ms', 'admission_ms',
            'hold_ms', 'publish_ms', 'observe_ms')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def validate(directory):
    meta = json.loads((directory / 'manifest.json').read_text())
    plan = list(trials(False))
    require(not meta['pilot'] and meta['seed'] == SEED, 'wrong series')
    require(meta['order'] == list(map(list, plan)), 'unexpected block order')
    require(meta['command'][1:4] == FLAGS and meta['command'][-2:] == ['2', '5'], 'JVM or window mismatch')
    with (directory / 'runs.csv').open() as f:
        rows = list(csv.DictReader(f))
    require(len(rows) == len(plan), 'incomplete run set')
    data = {}
    for key, row in zip(plan, rows):
        block, model, api, slots = key
        require(key == (int(row['block']), row['model'], row['api'], int(row['slots'])), f'order {key}')
        values = {k: float(row[k]) for k in MEASURES}
        require(all(math.isfinite(x) and x >= 0 for x in values.values()), f'invalid measurement {key}')
        require(all(values[k] > 0 for k in MEASURES[:8]), f'empty metric {key}')
        elapsed, n = float(row['elapsed_s']), int(row['successes'])
        require(elapsed >= 5 and 0 < int(row['inner_n']) <= n, f'window {key}')
        require(abs(n / elapsed - values['rps']) < 0.0001, f'rate {key}')
        require(abs(values['hold_ms'] * n / elapsed / 1000 - values['mean_calls']) < 0.0001,
                f'occupancy {key}')
        require(values['mean_calls'] <= values['peak_calls'] <= min(slots, 32), f'capacity {key}')
        require((row['service_thread'] == 'service-timer') == (api == 'async'), f'service {key}')
        require(all(row[k] != 'service-timer' for k in ['cpu_thread', 'publish_thread', 'completion_thread']),
                f'continuation {key}')
        data[key] = values
    return data


def aggregate(data):
    summary, pairs = [], []
    for model, api, slots in CELLS:
        cell = dict(model=model, api=api, slots=slots)
        group = [data[i, model, api, slots] for i in range(1, 6)]
        stats = dict(cell)
        for k in MEASURES:
            xs = [r[k] for r in group]
            low, _, high = quantiles(xs, method='inclusive')
            stats[k] = round(median(xs), 5)
            stats[k + '_iqr'] = round(high - low, 5)
        summary.append(stats)
        if model == 'java':
            continue
        for metric, band in [('rps', 0.1), ('p99_ms', 0.2)]:
            # The constrained control tests the benefit of tuning, hence Java / small.
            numerator, denominator = ('java', 'small') if model == 'small' else (model, 'java')
            ratios = [data[i, numerator, api, slots][metric] / data[i, denominator, api, slots][metric]
                      for i in range(1, 6)]
            if model == 'small' and slots == 64:
                rule = '>2' if metric == 'rps' else 'descriptive'
                passes = [x > 2 for x in ratios] if metric == 'rps' else []
            else:
                rule = f'{1-band:.2f} to {1+band:.2f}'
                passes = [1-band <= x <= 1+band for x in ratios]
            pairs.append(dict(api=api, slots=slots, numerator=numerator, denominator=denominator,
                              metric=metric, **{f'b{i}': round(x, 6) for i, x in enumerate(ratios, 1)},
                              median=round(median(ratios), 6), rule=rule,
                              blocks_pass=sum(passes) if passes else '',
                              median_pass=int(sum(passes) >= 3) if rule == '>2' else
                              int(1-band <= median(ratios) <= 1+band) if passes else ''))
    return summary, pairs


def write(path, rows):
    with path.open('w', newline='') as f:
        writer = csv.DictWriter(f, fieldnames=rows[0], lineterminator='\n')
        writer.writeheader()
        writer.writerows(rows)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('directory', type=Path)
    directory = parser.parse_args().directory
    summary, pairs = aggregate(validate(directory))
    write(directory / 'summary.csv', summary)
    write(directory / 'pairs.csv', pairs)
