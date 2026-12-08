"""Audit successful parent latencies at a common cutoff. Run from benchmark/."""
import csv, hashlib, json, math, os, random, shlex, statistics, subprocess, sys, tempfile
from pathlib import Path
from datetime import datetime, timezone

out=Path(sys.argv[1])
raw=out/'runs.csv'
lib=Path('runner/build/install/benchmark/lib')
src=next(Path('harness/src/main').rglob('WorkerBuffer.java'))
models={'platform':'platform-threads','virtual':'virtual-threads','scala-future':'scala-future','zio':'zio','kotlin':'kotlin-coroutines'}
rng=random.Random(23000)
order=[rng.sample(list(models),5) for i in range(5)]
fixed='--scenario custom --in-flight 8 --pool-size 16 --external-delay-ms 20 --external-limit 64 --external-calls 4 --compute-iterations 100 --fan-out true --timeout-ms 23 --warmup-sec 1 --duration-sec 2'.split()
before='sink.addWorker(latencies, waits, failures, timedOut);'
assert src.read_text().count(before)==1
code=src.read_text().replace(before,'''if (sink instanceof MetricsCollector) {
            System.out.println("AUDIT " + latencies.toString());
        }
        '''+before)

def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()

def measure():
    jdk=Path(os.environ['JAVA_HOME'])/'bin'
    run=datetime.now(timezone.utc).strftime('deadline-%Y%m%dT%H%M%SZ')
    commit=subprocess.check_output(['git','describe','--always','--dirty'],text=True).strip()
    with tempfile.TemporaryDirectory() as tmp:
        dest=Path(tmp)/src.name
        dest.write_text(code)
        subprocess.run([jdk/'javac','-cp',str(lib/'*'),'-d',tmp,dest],check=True)
        out.mkdir(parents=True,exist_ok=False)
        inputs=[src,Path(__file__),*lib.glob('*.jar')]
        meta=dict(run=run,git=commit,order=order,fixed=fixed,sha256={p.name:digest(p) for p in inputs},instrumented_sha256=digest(dest))
        (out/'design.json').write_text(json.dumps(meta,indent=2)+'\n')
        with (out/'successes.csv').open('w') as f:
            writer=csv.writer(f)
            writer.writerow(['block','model','latency_ns'])
            for block,seq in enumerate(order,1):
                for model in seq:
                    args=[*fixed,'--model',model,'--run-id',run,'--repeat-id',str(block),'--manifest','design.json','--git-commit',commit,'--csv',str(raw)]
                    cmd=[jdk/'java','-cp',tmp+os.pathsep+str(lib/'*'),'com.innopolis.thesis.benchmark.Main',*args]
                    log=subprocess.check_output([*cmd,'--command',shlex.join(['java',*cmd[1:]]).replace(tmp,'<temporary-classes>')],text=True)
                    samples=[json.loads(line[6:]) for line in log.splitlines() if line.startswith('AUDIT ')]
                    assert len(samples)==8
                    writer.writerows((block,model,x) for group in samples for x in group)
                    f.flush()

if sys.argv[2:]==[]:
    measure()
assert sys.argv[2:] in ([],['--verify'])
meta=json.loads((out/'design.json').read_text())
assert meta['order']==order and meta['fixed']==fixed and hashlib.sha256(code.encode()).hexdigest()==meta['instrumented_sha256']
with raw.open() as f: rows=list(csv.DictReader(f))
with (out/'successes.csv').open() as f: samples=list(csv.DictReader(f))
assert len(rows)==25 and len({(r['jdk_version'],r['host'],r['cpu_count']) for r in rows})==1
assert len(samples)==sum(int(r['completed']) for r in rows)
print('block,model,successes,total,late_successes,success_pct,timely_pct')
for i,r in enumerate(rows):
    b,j=divmod(i,5)
    m=order[b][j]
    assert shlex.split(r['command'])[4:4+len(fixed)]==fixed
    assert r['run_id']==meta['run'] and r['repeat_id']==str(b+1)
    assert [r[k] for k in ('model','pool_size','in_flight','external_limit','external_delay_ms','external_calls','wait_mode','failed','timeout_ms')]==[models[m],'0' if m=='virtual' else '16','8','64','20','4','fanout','0','23']
    lat=sorted(int(t['latency_ns']) for t in samples if t['block']==str(b+1) and t['model']==m)
    assert len(lat)==int(r['completed'])
    if lat:
        for p in (50,95,99):
            assert abs(lat[math.ceil(len(lat)*p/100)-1]/1e6-float(r[f'p{p}_ms']))<.00501
    total=len(lat)+int(r['timed_out'])
    late=sum(x>=23000000 for x in lat)
    print(b+1,m,len(lat),total,late,100*len(lat)/total,100*(len(lat)-late)/total,sep=',')
