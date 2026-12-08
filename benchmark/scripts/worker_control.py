"""Run from benchmark/ after :runner:installDist. Pass a new output directory."""
import csv
import hashlib
import itertools
import json
from datetime import datetime, timezone
from pathlib import Path
import shlex
import statistics
import subprocess
import sys

dist = Path('runner/build/install/benchmark')
exe = dist / 'bin/benchmark'
out = Path(sys.argv[1])
raw = out / 'control.csv'
manifest = out / 'control.json'
cells = [('platform', 4), ('platform', 64), ('virtual', 0)]
order = list(itertools.permutations(cells))
metrics = ['throughput_rps', 'p99_ms', 'max_occupied_slots', 'avg_platform_threads']
fixed = ['--scenario', 'custom', '--in-flight', '64', '--external-limit', '128',
         '--external-delay-ms', '50', '--external-calls', '1', '--compute-iterations', '100',
         '--warmup-sec', '1', '--duration-sec', '2']

if len(sys.argv) == 2:
    out.mkdir(parents=True, exist_ok=False)
    run = datetime.now(timezone.utc).strftime('control-%Y%m%dT%H%M%SZ')
    inputs = [exe, *sorted((dist / 'lib').glob('*.jar')), Path('scripts/worker_control.py')]
    hashes = {str(f): hashlib.sha256(f.read_bytes()).hexdigest() for f in inputs}
    commit = subprocess.check_output(['git', 'describe', '--always', '--dirty'], text=True).strip()
    manifest.write_text(json.dumps(dict(run=run, order=order, fixed=fixed, sha256=hashes,
                                         git=commit), indent=2)+'\n')
    for block, sequence in enumerate(order, 1):
        for model, pool in sequence:
            args = [str(exe), *fixed, '--model', model]
            if pool:
                args += ['--pool-size', str(pool)]
            args += ['--run-id', run, '--repeat-id', str(block), '--manifest', manifest.name,
                     '--git-commit', commit, '--csv', str(raw)]
            subprocess.run([*args, '--command', shlex.join(args)], check=True)
elif sys.argv[2:] != ['--verify']:
    sys.exit('Expected a new output directory or an existing directory and --verify')

meta = json.loads(manifest.read_text())
with raw.open() as f:
    rows = list(csv.DictReader(f))
assert len(rows) == 18 and len({(r['jdk_version'], r['host'], r['cpu_count']) for r in rows}) == 1
for i, row in enumerate(rows):
    model, pool = order[i // 3][i % 3]
    assert row['model'] == model+'-threads' and int(row['pool_size']) == pool
    assert row['run_id'] == meta['run'] and int(row['repeat_id']) == i // 3 + 1
    assert shlex.split(row['command'])[1:1+len(fixed)] == fixed
    assert [row[k] for k in ('in_flight','external_limit','external_delay_ms','external_calls',
           'wait_mode','failed','timed_out')] == ['64','128','50','1','blocking','0','0']
    assert int(row['completed']) > 0
summary = []
for model, pool in cells:
    group = [r for r in rows if r['model'] == model+'-threads' and int(r['pool_size']) == pool]
    for metric in metrics:
        v = [float(r[metric]) for r in group]
        summary.append([model,pool,metric,len(v),min(v),statistics.median(v),max(v)])
if len(sys.argv) == 2:
    with (out / 'summary.csv').open('w', newline='') as f:
        writer = csv.writer(f)
        writer.writerow(['model','pool_size','metric','n','min','median','max'])
        writer.writerows(summary)
else:
    with (out / 'summary.csv').open() as f:
        assert list(csv.reader(f))[1:] == [list(map(str, r)) for r in summary]
    print('Verified 18 runs and 12 summary rows')
