"""From benchmark/: python3 ../output/panel/adapters.py NEW_DIR [--verify]."""
import csv, hashlib, json, random, shlex, statistics, subprocess, sys
from datetime import datetime, timezone
from pathlib import Path

out = Path(sys.argv[1])
raw, manifest = out / 'runs.csv', out / 'design.json'
dist = Path('runner/build/install/benchmark')
exe = dist / 'bin/benchmark'
cells = [(m,n,p) for m in ['scala-future','zio','kotlin'] for n,p in [(8,8),(8,16),(128,4),(128,64)]]
rng = random.Random(2315)
order = [rng.sample(cells,len(cells)) for _ in range(5)]
fixed = '--scenario custom --in-flight 64 --external-delay-ms 50 --external-calls 1 --compute-iterations 100 --warmup-sec 1 --duration-sec 2'.split()
if len(sys.argv)==2:
    out.mkdir(parents=True,exist_ok=False)
    run = datetime.now(timezone.utc).strftime('adapters-%Y%m%dT%H%M%SZ')
    commit = subprocess.check_output(['git','describe','--always','--dirty'],text=True).strip()
    inputs = [exe, *sorted((dist/'lib').glob('*.jar')), Path(__file__)]
    manifest.write_text(json.dumps(dict(run=run,git=commit,order=order,fixed=fixed,
        sha256={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in inputs}),indent=2)+'\n')
    for block, seq in enumerate(order,1):
        for model,cap,pool in seq:
            args=[str(exe),*fixed,'--model',model,'--external-limit',str(cap),'--pool-size',str(pool),'--run-id',run,
                  '--repeat-id',str(block),'--manifest',manifest.name,'--git-commit',commit,'--csv',str(raw)]
            subprocess.run([*args,'--command',shlex.join(args)],check=True)
elif sys.argv[2:]!=['--verify']:
    sys.exit('Expected a new directory or --verify with existing data')
meta=json.loads(manifest.read_text())
assert meta['fixed']==fixed and meta['order']==json.loads(json.dumps(order))
with raw.open() as f:
    rows=list(csv.DictReader(f))
assert len(rows)==60 and len({(r['jdk_version'],r['host'],r['cpu_count']) for r in rows})==1
names={'scala-future':'scala-future','zio':'zio','kotlin':'kotlin-coroutines'}
for i,r in enumerate(rows):
    m,n,p=order[i//12][i%12]
    assert (int(r['external_limit']),int(r['pool_size']),int(r['repeat_id']))==(n,p,i//12+1)
    assert r['run_id']==meta['run'] and shlex.split(r['command'])[1:1+len(fixed)]==fixed
    assert [r[k] for k in ('model','in_flight','external_delay_ms','external_calls','wait_mode','failed','timed_out')]==[names[m],'64','50','1','blocking','0','0']
    assert int(r['completed'])>0 and float(r['duration_sec'])==2
for m,n,p in cells:
    group=[r for r in rows if r['model']==names[m] and int(r['external_limit'])==n and int(r['pool_size'])==p]
    def vals(key): return [float(r[key]) for r in group]
    x=vals('throughput_rps')
    print(m,n,p,round(min(x),2),round(statistics.median(x),2),round(max(x),2),
          *(statistics.median(vals(k)) for k in ('max_occupied_slots','avg_occupied_slots','avg_external_wait_ms','p99_ms','avg_platform_threads')))
