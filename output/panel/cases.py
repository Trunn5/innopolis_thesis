"""Blocked, matched settings for five JVM adapters. Run from benchmark/."""
import csv, hashlib, itertools, json, random, shlex, statistics, subprocess, sys
from datetime import datetime, timezone
from pathlib import Path

models={'platform':'platform-threads','virtual':'virtual-threads','scala-future':'scala-future','zio':'zio','kotlin':'kotlin-coroutines'}
# clients, workers, permits, delay, CPU iterations, mode, calls, timeout
cases={
 'base':(32,8,64,20,100,'blocking',1,0),
 'async':(32,8,64,20,100,'nonblocking',1,0),
 'cap':(32,8,4,20,100,'blocking',1,0),
 'cap_async':(32,8,4,20,100,'nonblocking',1,0),
 'few':(4,8,64,20,100,'blocking',1,0),
 'wide':(32,32,64,20,100,'blocking',1,0),
 'short':(32,8,64,5,100,'blocking',1,0),
 'compute':(32,8,64,5,10000000,'blocking',1,0),
 'serial':(8,16,64,20,100,'blocking',4,0),
 'parallel':(8,16,64,20,100,'fanout',4,0),
 'tight':(8,16,64,20,100,'fanout',4,15),
 'near':(8,16,64,20,100,'fanout',4,23),
 'loose':(8,16,64,20,100,'fanout',4,50),
}
out=Path(sys.argv[1])
raw,manifest=out/'runs.csv',out/'design.json'
dist=Path('runner/build/install/benchmark')
exe=dist/'bin/benchmark'
rng=random.Random(31416)
pairs=list(itertools.product(cases,models))
order=[rng.sample(pairs,len(pairs)) for _ in range(5)]

def settings(m,case):
    c,p,n,d,cpu,mode,k,t=cases[case]
    return ['--scenario','custom','--model',m,'--pool-size',str(p),'--in-flight',str(c),'--external-limit',str(n),
            '--external-delay-ms',str(d),'--compute-iterations',str(cpu),'--wait-mode',mode,'--fan-out',str(mode=='fanout').lower(),
            '--external-calls',str(k),'--timeout-ms',str(t),'--warmup-sec','1','--duration-sec','2']

if len(sys.argv)==2:
    out.mkdir(parents=True,exist_ok=False)
    run=datetime.now(timezone.utc).strftime('cases-%Y%m%dT%H%M%SZ')
    commit=subprocess.check_output(['git','describe','--always','--dirty'],text=True).strip()
    inputs=[exe,*sorted((dist/'lib').glob('*.jar')),Path(__file__)]
    manifest.write_text(json.dumps(dict(run=run,git=commit,order=order,cases=cases,
        sha256={p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in inputs}),indent=2)+'\n')
    for b,seq in enumerate(order,1):
        for case,m in seq:
            args=[str(exe),*settings(m,case),'--run-id',run,'--repeat-id',str(b),'--manifest',manifest.name,'--git-commit',commit,'--csv',str(raw)]
            subprocess.run([*args,'--command',shlex.join(args)],check=True)
elif sys.argv[2:]!=['--verify']:
    sys.exit('Expected a new directory or --verify with existing data')
meta=json.loads(manifest.read_text())
assert meta['cases']==json.loads(json.dumps(cases)) and meta['order']==json.loads(json.dumps(order))
with raw.open() as f: rows=list(csv.DictReader(f))
assert len(rows)==len(pairs)*5 and len({(r['jdk_version'],r['host'],r['cpu_count']) for r in rows})==1
groups={key:[] for key in pairs}
for i,r in enumerate(rows):
    b,j=divmod(i,len(pairs))
    case,m=order[b][j]
    c,p,n,d,cpu,mode,k,t=cases[case]
    fixed=settings(m,case)
    assert r['run_id']==meta['run'] and shlex.split(r['command'])[1:1+len(fixed)]==fixed and int(r['repeat_id'])==b+1
    assert [r[key] for key in ('model','in_flight','pool_size','external_limit','external_delay_ms','external_calls','wait_mode','timeout_ms','fan_out')]==[models[m],str(c),str(0 if m=='virtual' else p),str(n),str(d),str(k),mode,str(t),str(mode=='fanout').lower()]
    assert float(r['duration_sec'])==2 and int(r['failed'])==0 and (t or int(r['timed_out'])==0)
    ok,late=int(r['completed']),int(r['timed_out'])
    r['timeout_pct']=100*late/(ok+late)
    groups[case,m].append(r)
keys=['throughput_rps','p99_ms','max_occupied_slots','avg_external_wait_ms','timeout_pct']
print('case,model,'+','.join(keys))
for (case,m),g in groups.items():
    assert len(g)==5
    def med(k):
        if k in ('p99_ms','avg_external_wait_ms') and any(int(r['completed'])==0 for r in g):return 'NA'
        return f'{statistics.median(float(r[k]) for r in g):.2f}'
    print(','.join([case,m,*map(med,keys)]))
