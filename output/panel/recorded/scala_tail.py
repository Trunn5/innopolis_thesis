"""From benchmark, after :runner:installDist. JDK 21, Scala 3.3.5 in Gradle cache."""
import csv, hashlib, itertools, json, math, os, shlex, statistics, subprocess, sys, tempfile
from pathlib import Path
from datetime import datetime, timezone

out = Path(sys.argv[1])
raw = out/'runs.csv'
lib = Path('runner/build/install/benchmark/lib')
src = next(Path('scala-future/src/main').rglob('FutureModel.scala'))
order = list(itertools.permutations(('original','staged','fused')))
fixed = '--scenario custom --model scala-future --pool-size 4 --in-flight 64 --external-delay-ms 50 --external-limit 128 --external-calls 1 --compute-iterations 100 --warmup-sec 3 --duration-sec 12'.split()

def digest(p):
    return hashlib.sha256(p.read_bytes()).hexdigest()

def instrument():
    text = src.read_text()
    for before, after in [
        ('private val threadId', '''private val fused = java.lang.Boolean.getBoolean("tail.fused")
  private val samples = new ConcurrentLinkedQueue[Array[Long]]()
  private var phase = 0
  private val threadId'''),
        ('val done = new CountDownLatch(workers)', '''phase += 1
    samples.clear()
    val done = new CountDownLatch(workers)'''),
        ('Deadlines.await(done, deadlineNanos)', '''Deadlines.await(done, deadlineNanos)
    if (phase == 2) {
      val file = new java.io.PrintWriter(System.getProperty("tail.file"))
      try {
        file.println("start,cpu,call,returned,end")
        samples.forEach(x => file.println(x.mkString(",")))
      } finally file.close()
    }'''),
        ('val start = System.nanoTime()\n      handle(workload, buffer, start).transformWith', '''val stamps = new Array[Long](5)
      val start = System.nanoTime()
      stamps(0) = start
      val result = if (fused) Future {
        stamps(1) = System.nanoTime()
        CpuWork.run(workload.computeIterations(), buffer)
        stamps(2) = System.nanoTime()
        val waited = workload.external().call()
        stamps(3) = System.nanoTime()
        waited
      } else handle(workload, buffer, start, stamps)
      result.transformWith'''),
        ('buffer.recordSuccess(System.nanoTime() - start, waitNanos)', '''stamps(4) = System.nanoTime()
          buffer.recordSuccess(stamps(4) - start, waitNanos)
          samples.add(stamps)'''),
        ('buffer: WorkerBuffer, arrivalNanos: Long): Future[Long] =\n    Future {','''buffer: WorkerBuffer, arrivalNanos: Long, stamps: Array[Long]): Future[Long] =
    Future {
      stamps(1) = System.nanoTime()'''),
        ('else externalCalls(workload, workload.externalCallCount(), 0L)','else externalCalls(workload, workload.externalCallCount(), 0L, stamps)'),
        ('left: Int, acc: Long): Future[Long] =','left: Int, acc: Long, stamps: Array[Long]): Future[Long] ='),
        ('workload.external().call()\n    }.flatMap(waited => externalCalls(workload, left - 1, acc + waited))','''stamps(2) = System.nanoTime()
      val waited = workload.external().call()
      stamps(3) = System.nanoTime()
      waited
    }.flatMap(waited => externalCalls(workload, left - 1, acc + waited, stamps))''')]:
        assert text.count(before)==1, before
        text=text.replace(before,after)
    return text

def measure():
    cache=Path(os.environ.get('GRADLE_USER_HOME',Path.home()/'.gradle'))/'caches/modules-2/files-2.1'
    compiler=[next(cache.rglob(name+'.jar')) for name in ('scala3-compiler_3-3.3.5','scala3-interfaces-3.3.5','tasty-core_3-3.3.5','scala-asm-9.7.0-scala-2','compiler-interface-1.9.6','util-interface-1.9.8')]
    java=Path(os.environ['JAVA_HOME'])/'bin/java'
    run=datetime.now(timezone.utc).strftime('tail-%Y%m%dT%H%M%SZ')
    commit=subprocess.check_output(['git','describe','--always','--dirty'],text=True).strip()
    with tempfile.TemporaryDirectory() as tmp:
        dest=Path(tmp)/src.name
        dest.write_text(instrument())
        jars=sorted(lib.glob('*.jar'))
        cp=os.pathsep.join(str(j) for j in jars if j.name!='scala-future.jar')
        subprocess.run([java,'-cp',os.pathsep.join(map(str,compiler+[cp])),'dotty.tools.dotc.Main','-classpath',cp,'-d',tmp,dest],check=True)
        if sys.argv[2:]==['--compile-only']: return
        out.mkdir(parents=True,exist_ok=False)
        inputs=[src,Path(__file__),*jars,*compiler]
        meta=dict(run=run,git=commit,order=order,fixed=fixed,sha256={p.name:digest(p) for p in inputs},instrumented_sha256=digest(dest))
        (out/'design.json').write_text(json.dumps(meta,indent=2)+'\n')
        for block,seq in enumerate(order,1):
            for variant in seq:
                path=out/f'{variant}-{block}.csv'
                args=[*fixed,'--run-id',run,'--repeat-id',str(block),'--manifest','design.json','--git-commit',commit,'--csv',str(raw)]
                prefix=[f'-Dtail.fused={str(variant=="fused").lower()}',f'-Dtail.file={path}']
                active=str(lib/'*') if variant=='original' else tmp+os.pathsep+str(lib/'*')
                cmd=[java,*prefix,'-cp',active,'com.innopolis.thesis.benchmark.Main',*args]
                subprocess.run([*cmd,'--command',shlex.join(['java',*cmd[1:]]).replace(tmp,'<temporary-classes>')],check=True)

if __name__=='__main__' and sys.argv[2:] in ([],['--compile-only']):
    measure()

def verify():
    meta=json.loads((out/'design.json').read_text())
    assert meta['order']==[list(s) for s in order] and meta['fixed']==fixed
    assert hashlib.sha256(instrument().encode()).hexdigest()==meta['instrumented_sha256']
    with raw.open() as f: rows=list(csv.DictReader(f))
    assert len(rows)==18 and len({(r['jdk_version'],r['host'],r['cpu_count']) for r in rows})==1
    print('block variant n rate p50 p95 p99 interior_p99 rows_ge_p99 start_cpu cpu_call call returned_end (tail means ms)')
    for i,r in enumerate(rows):
        block=i//3+1
        variant=order[block-1][i%3]
        args=shlex.split(r['command'])
        assert args[5:5+len(fixed)]==fixed and args[1]=='-Dtail.fused='+str(variant=='fused').lower()
        assert ('<temporary-classes>' in args[4])==(variant!='original')
        assert r['run_id']==meta['run'] and r['repeat_id']==str(block)
        assert [r[k] for k in ('model','pool_size','in_flight','external_limit','external_delay_ms','external_calls','wait_mode','failed','timed_out')]==['scala-future','4','64','128','50','1','blocking','0','0']
        summary=[block,variant,*[r[k] for k in ('completed','throughput_rps','p50_ms','p95_ms','p99_ms')]]
        if variant=='original':
            print(*summary)
            continue
        path=out/f'{variant}-{block}.csv'
        assert args[2].endswith('/'+path.name)
        with path.open() as f:
            data=[list(map(int,t.values())) for t in csv.DictReader(f)]
        assert len(data)==int(r['completed']) and all(sorted(t)==t for t in data)
        lat=lambda t:t[-1]-t[0]
        def q(rows,p):
            return sorted(map(lat,rows))[math.ceil(len(rows)*p/100)-1]
        for p in (50,95,99):
            assert abs(q(data,p)/1e6-float(r[f'p{p}_ms']))<0.00501
        origin=min(t[0] for t in data)
        interior=[t for t in data if 1e9<=t[-1]-origin<11e9]
        threshold=q(data,99)
        tail=[t for t in data if lat(t)>=threshold]
        means=[statistics.mean((t[j+1]-t[j])/1e6 for t in tail) for j in range(4)]
        print(*summary,round(q(interior,99)/1e6,2),len(tail),*[round(v,2) for v in means])

if __name__=='__main__' and sys.argv[2:] in ([],['--verify']):
    verify()
