"""Plan and run scaling cells in fresh JVMs. No simultaneous JVMs."""
import argparse
import ctypes
import hashlib
import itertools
import json
import os
from pathlib import Path
import platform
import random
import subprocess
import shutil
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
LIB = ROOT / 'runner/build/install/benchmark/lib'
SEED = 20261217
MODELS = ['java', 'virtual', 'scala', 'zio', 'kotlin']


def plan(pilot):
    rng = random.Random(SEED)
    levels = {'C': [8, 32, 64, 128], 'O': [400, 800, 1200, 1600, 2400, 3200, 4000]}
    if pilot:
        yield dict(block=0, mode='O', profile='io', api='async', load=8000,
                   model='probe', workers=8, cap=256, detail='full', purpose='driver')
        levels = {'C': [8, 64, 128], 'O': [400, 1600, 4000]}
    for block in range(1, 2 if pilot else 6):
        strata = list(itertools.product(levels, ['io', 'mixed'], ['sync', 'async']))
        rng.shuffle(strata)
        for mode, profile, api in strata:
            for load in rng.sample(levels[mode], len(levels[mode])):
                configs = [(m, 32 if api == 'sync' and m in ('java', 'scala') else 8) for m in MODELS]
                if api == 'sync' and (mode == 'O' or load >= 64):
                    configs += [('java', 64), ('scala', 64)]
                rng.shuffle(configs)
                for model, workers in configs:
                    yield dict(block=block, mode=mode, profile=profile, api=api, load=load,
                               model=model, workers=workers, cap=256, detail='full', purpose='grid')
    if pilot:
        for load, api in itertools.product([1600, 4000], ['sync','async']):
            for cap, detail in [(128,'full'), (512,'full'), (256,'light')]:
                yield dict(block=0, mode='O', profile='io', api=api, load=load,
                           model='java', workers=32 if api=='sync' else 8,
                           cap=cap, detail=detail, purpose='sensitivity')


def driver_checks():
    """Follow-up checks use the same driver threshold as the original pilot."""
    for rate in [8000,400,1600,4000]:
        for profile in (['io'] if rate==8000 else ['io','mixed']):
            yield dict(block=0,mode='O',profile=profile,api='async',load=rate,
                       model='probe' if rate==8000 else 'java',workers=8,cap=256,
                       detail='full',purpose='driver')
    for api in ('sync','async'):
        yield dict(block=0,mode='C',profile='io',api=api,load=64,
                   model='java',workers=32 if api=='sync' else 8,cap=256,
                   detail='full',purpose='driver')


def rss(pid):
    if sys.platform == 'darwin':
        data = (ctypes.c_uint64 * 32)()
        # PROC_PIDTASKINFO has virtual size and resident size as first two fields.
        if ctypes.CDLL('/usr/lib/libproc.dylib').proc_pidinfo(pid, 4, 0, data, 96) >= 16:
            return data[1]
    elif sys.platform.startswith('linux'):
        try:
            return int(Path(f'/proc/{pid}/statm').read_text().split()[1]) * os.sysconf('SC_PAGE_SIZE')
        except (OSError, IndexError):
            pass
    return None


def run(cmd, limit, log):
    start = time.monotonic()
    samples = []
    timeout = False
    with log.open('w') as stream:
        with subprocess.Popen(cmd, stdout=stream, stderr=subprocess.STDOUT) as proc:
            while True:
                samples.append((time.time_ns() // 1_000_000, rss(proc.pid)))
                if time.monotonic() - start > limit:
                    timeout = True
                    proc.kill()
                pid, status, usage = os.wait4(proc.pid, os.WNOHANG)
                if pid:
                    proc.returncode = os.waitstatus_to_exitcode(status)
                    break
                time.sleep(.1)
    return dict(exit=proc.returncode, watchdog=timeout, wall_s=time.monotonic()-start,
                rss_peak=usage.ru_maxrss * (1 if sys.platform=='darwin' else 1024), samples=samples)


def hashes(paths):
    return {p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('out', type=Path)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument('--pilot', action='store_true')
    modes.add_argument('--driver-check', action='store_true')
    modes.add_argument('--main', action='store_true')
    parser.add_argument('--iterations', type=int)
    parser.add_argument('--warmup', type=int)
    parser.add_argument('--seconds', type=int)
    args = parser.parse_args()
    if args.driver_check:
        args.pilot = True
    warm = args.warmup or (1 if args.pilot else 10)
    seconds = args.seconds or (1 if args.pilot else 30)
    if not args.pilot and not args.iterations:
        parser.error('freeze the mixed iteration count with --iterations before the main run')
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=False)
    java = str(Path(os.environ['JAVA_HOME']) / 'bin/java')
    version = subprocess.check_output([java, '-version'], stderr=subprocess.STDOUT, text=True)
    if 'version "21.' not in version:
        raise ValueError(version)
    base = [java, '-Xms128m', '-Xmx512m', '-XX:ActiveProcessorCount=8', '-cp', str(LIB/'*'),
            'com.innopolis.thesis.benchmark.ScaleMain']
    def invoke(*args):
        return subprocess.check_output(base + list(args), text=True, timeout=60)
    calibration = invoke('calibrate')
    (out/'calibration.csv').write_text(calibration)
    count, median = map(int, calibration.splitlines()[-1].split(','))
    if not args.iterations and not 3600000 <= median <= 4400000:
        raise RuntimeError(calibration)
    work = dict(io=100, mixed=args.iterations or count)
    if min(warm, seconds, work['mixed']) < 1:
        parser.error('durations and iteration count must be positive')
    for profile, n in work.items():
        (out/profile).write_text(invoke('reference', str(n)))
    cells = list(driver_checks() if args.driver_check else plan(args.pilot))
    sources = [*ROOT.glob('*/src/main/**/Comparison*.*'), *ROOT.glob('*/src/main/**/ScaleMain.java'),
               Path(__file__), ROOT/'scripts/scale_summary.py', ROOT/'docs/SCALING.md']
    (out/'source').mkdir()
    for path in sources:
        shutil.copyfile(path, out/'source'/path.name)
    meta = dict(pilot=args.pilot,driver_check=args.driver_check, warm=warm, seconds=seconds, seed=SEED, cells=cells,
                work=work, java=version, flags=base[1:4], os=platform.platform(), host_cpus=os.cpu_count(),
                python=platform.python_version(), jars=hashes(LIB.glob('*.jar')),
                sources=hashes(sources),
                revision=subprocess.check_output(['git','rev-parse','HEAD'],cwd=ROOT,text=True).strip())
    (out/'manifest.json').write_text(json.dumps(meta, indent=2))
    write_cells(out, cells, work, warm, seconds, base, meta['jars'])


def write_cells(out, cells, work, warm, seconds, base, meta_jars):
    for i, cell in enumerate(cells, 1):
        key = f'{i:04}'
        cmd = base + [str(cell[k]) for k in ('mode','model','api','load','workers','cap')]
        cmd += [str(work[cell['profile']]), str(warm), str(seconds), cell['detail'],
                str(out/cell['profile']), str(out/(key+'.csv.gz'))]
        print(key, len(cells), *cmd[len(base):len(base)+6], cell['profile'], flush=True)
        record = dict(start=time.time(), cell=cell, load_average=os.getloadavg())
        if hashes(LIB.glob('*.jar')) != meta_jars:
            raise RuntimeError('JVM classpath changed during series')
        try:
            record.update(run(cmd, warm+seconds+40, out/(key+'.log')))
        finally:
            (out/(key+'.json')).write_text(json.dumps(record))
        if record['exit']:
            print('nonzero exit', key, record['exit'], flush=True)


if __name__ == '__main__':
    main()
