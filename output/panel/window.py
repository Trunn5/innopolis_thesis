"""From benchmark/ after :runner:installDist. Use JDK 21, python3 window.py NEW_DIR [--verify]."""
import csv, hashlib, json, os, shlex, statistics, subprocess, sys, tempfile
from pathlib import Path
from datetime import datetime, timezone

out=Path(sys.argv[1])
raw, counts, manifest=out/'runs.csv',out/'windows.csv',out/'design.json'
lib=Path('runner/build/install/benchmark/lib')
src=Path('harness/src/main/java/com/innopolis/thesis/benchmark/harness/BlockingWorkers.java')
jdk=Path(os.environ.get('JAVA_HOME',''))/'bin'
order=['platform','virtual','virtual','platform']*3
fixed='--scenario custom --in-flight 64 --external-delay-ms 50 --external-limit 128 --external-calls 1 --compute-iterations 100 --warmup-sec 3 --duration-sec 12'.split()

def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()

def instrument():
    # Keep the existing clock read. Record completions locally, merge once per client.
    text=src.read_text()
    for before,after in [
        ('private BlockingWorkers()', '''private static final java.util.concurrent.atomic.LongAdder middle =
            new java.util.concurrent.atomic.LongAdder();
    private BlockingWorkers()'''),
        ('CountDownLatch done =','middle.reset(); CountDownLatch done ='),
        ('Deadlines.await(done, deadlineNanos);','''Deadlines.await(done, deadlineNanos);
        System.out.println("INTERIOR=" + middle.sum());'''),
        ('WorkerBuffer buffer =','long local = 0; WorkerBuffer buffer ='),
        ('buffer.recordSuccess(System.nanoTime() - arrivalNanos, externalWait);','''long end = System.nanoTime();
                    buffer.recordSuccess(end - arrivalNanos, externalWait);
                    long left = deadlineNanos - end;
                    if (left > 1_000_000_000L && left <= 11_000_000_000L) local++;'''),
        ('buffer.flushTo(sink);','middle.add(local); buffer.flushTo(sink);')]:
        assert text.count(before)==1
        text=text.replace(before,after)
    return text

def measure():
    out.mkdir(parents=True,exist_ok=False)
    run=datetime.now(timezone.utc).strftime('window-%Y%m%dT%H%M%SZ')
    commit=subprocess.check_output(['git','describe','--always','--dirty'],text=True).strip()
    with tempfile.TemporaryDirectory() as tmp,counts.open('w') as f:
        dest=Path(tmp)/src.name
        dest.write_text(instrument())
        subprocess.run([jdk/'javac','-cp',str(lib/'*'),'-d',tmp,dest],check=True)
        inputs=[src,Path(__file__),*sorted(lib.glob('*.jar'))]
        meta=dict(run=run,git=commit,order=order,fixed=fixed,window='[1,11) seconds from measuredStart',
                  sha256={p.name:digest(p) for p in inputs},instrumented_sha256=digest(dest))
        manifest.write_text(json.dumps(meta,indent=2)+'\n')
        writer=csv.writer(f)
        writer.writerow(['block','model','completed_1_to_11'])
        for i,m in enumerate(order):
            block=i//2+1
            args=[*fixed,'--model',m,'--pool-size','64','--run-id',run,'--repeat-id',str(block),
                  '--manifest',manifest.name,'--git-commit',commit,'--csv',str(raw)]
            cmd=[jdk/'java','-cp',tmp+os.pathsep+str(lib/'*'),'com.innopolis.thesis.benchmark.Main',*args]
            cmd_as_logged=["java","-cp","<temporary-classes>:"+str(lib/"*"),*cmd[3:]]
            log=subprocess.check_output([*cmd,'--command',shlex.join(cmd_as_logged)],text=True)
            warm,main=[int(x.split('=')[1]) for x in log.splitlines() if x.startswith('INTERIOR=')]
            writer.writerow([block,m,main])
            f.flush()

if len(sys.argv)==2:
    measure()
elif sys.argv[2:]!=['--verify']:
    sys.exit('Expected a new directory or --verify with existing data')
meta=json.loads(manifest.read_text())
assert meta['order']==order and meta['fixed']==fixed
with raw.open() as f, counts.open() as g:
    rows=list(csv.DictReader(f))
    windows=list(csv.DictReader(g))
assert len(rows)==len(windows)==12 and len({(r['jdk_version'],r['host'],r['cpu_count']) for r in rows})==1
for i,(r,w) in enumerate(zip(rows,windows)):
    assert r['model']==order[i]+'-threads' and w['model']==order[i]
    assert int(r['pool_size'])==(64 if order[i]=='platform' else 0)
    assert r['run_id']==meta['run'] and r['repeat_id']==w['block']==str(i//2+1)
    assert shlex.split(r["command"])[4:4+len(fixed)]==fixed
    assert [r[k] for k in ('in_flight','external_limit','external_delay_ms','external_calls','wait_mode','failed','timed_out')]==['64','128','50','1','blocking','0','0']
    assert 0<int(w['completed_1_to_11'])<int(r['completed']) and float(r['duration_sec'])==12
for i in range(0,12,2):
    d={windows[j]['model']:(float(rows[j]['throughput_rps']),int(windows[j]['completed_1_to_11'])/10) for j in (i,i+1)}
    a,b=d['platform'],d['virtual']
    print(i//2+1,*a,*b,*(round(100*(y/x-1),3) for x,y in zip(a,b)))
