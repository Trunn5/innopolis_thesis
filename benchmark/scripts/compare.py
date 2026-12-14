"""Run one randomized JVM at a time in a fresh directory, keeping every trial."""
import argparse
import csv
import hashlib
import io
import json
import os
from pathlib import Path
import platform
import random
import resource
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
SEED = 20261216
MODELS = ['java', 'virtual', 'scala', 'zio', 'kotlin']
CELLS = [(m, a, n) for n in (4, 64) for a in ('sync', 'async')
         for m in MODELS + (['small'] if a == 'sync' else [])]
FLAGS = ['-Xms128m', '-Xmx512m', '-XX:ActiveProcessorCount=8']
LIB = 'runner/build/install/benchmark/lib'


def trials(pilot):
    rng = random.Random(SEED)
    for block in range(1, 2 if pilot else 6):
        for model, api, slots in rng.sample(CELLS, len(CELLS)):
            yield block, model, api, slots


def run_one(cmd):
    # This helper process starts only one child, so ru_maxrss belongs to this JVM.
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=60)
    if proc.stderr:
        print(proc.stderr, file=sys.stderr)
    proc.check_returncode()
    rows = list(csv.DictReader(io.StringIO(proc.stdout)))
    if len(rows) != 1:
        raise ValueError(proc.stdout)
    rss = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss
    print(json.dumps(dict(rows[0], rss_mib=round(rss / (2**20 if sys.platform == 'darwin' else 1024), 2))))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('directory', type=Path)
    parser.add_argument('--pilot', action='store_true')
    args = parser.parse_args()
    out = args.directory.resolve()
    out.mkdir(parents=True, exist_ok=False)
    os.chdir(ROOT)
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java')
    version = subprocess.run([java, '-version'], capture_output=True, text=True, check=True).stderr
    if 'version "21.' not in version:
        raise RuntimeError(version)
    if (ROOT.parent / '.git').exists():
        pending = subprocess.check_output(['git', 'status', '--porcelain', '--', '.']).decode()
        revision = subprocess.check_output(['git', 'rev-parse', 'HEAD']).decode().strip()
    else:
        # A reproduction ZIP has no repository metadata. Verify its benchmark sources.
        sums = ROOT.parent / 'SOURCES.sha256'
        if not sums.exists():
            raise RuntimeError('Use a Git checkout or the full reproduction archive')
        for line in sums.read_text().splitlines():
            digest, name = line.split('  ', 1)
            if name.startswith('benchmark/') and hashlib.sha256((ROOT.parent / name).read_bytes()).hexdigest() != digest:
                raise RuntimeError('Modified source: ' + name)
        revision = 'archive-' + hashlib.sha256(sums.read_bytes()).hexdigest()
        pending = ''
    base = [java, *FLAGS, '-cp', LIB + '/*', 'com.innopolis.thesis.benchmark.ComparisonMain']
    plan = list(trials(args.pilot))
    durations = ['1', '1'] if args.pilot else ['2', '5']
    meta = dict(commit=revision,
                jdk=version, system=[platform.system(), platform.release(), platform.machine()],
                python=platform.python_version(), seed=SEED, pilot=args.pilot, order=plan,
                command=['java', *base[1:], 'MODEL', 'API', 'SLOTS', *durations],
                jars={p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in Path(LIB).glob('*.jar')},
                dirty=pending.splitlines())
    (out / 'manifest.json').write_text(json.dumps(meta, indent=2) + '\n')
    if not args.pilot and any('__pycache__/' not in line for line in pending.splitlines()):
        raise RuntimeError('Commit benchmark changes before measuring')
    with (out / 'runs.csv').open('x', newline='') as f, (out / 'stderr.log').open('x') as log:
        for i, (block, model, api, slots) in enumerate(plan, 1):
            cmd = base + [model, api, str(slots), *durations]
            print(i, block, model, api, slots, file=log, flush=True)
            stamp = int(time.time())
            output = subprocess.check_output([sys.executable, __file__, '--one', *cmd], stderr=log)
            row = dict(block=block, model=model, api=api, slots=slots, epoch=stamp, **json.loads(output))
            if i == 1:
                writer = csv.DictWriter(f, fieldnames=row, lineterminator='\n')
                writer.writeheader()
            writer.writerow(row)
            f.flush()
            print(i, '/', len(plan), block, model, api, slots, row['rps'], flush=True)


if __name__ == '__main__':
    if sys.argv[1:2] == ['--one']:
        run_one(sys.argv[2:])
    else:
        main()
