"""Paired callback placement control. Run from benchmark as for scala_tail.py."""
from scala_tail import instrument, src, fixed, digest, lib, out, raw
import csv, json, os, shlex, math, statistics, subprocess, sys, tempfile, hashlib
from pathlib import Path
from datetime import datetime, timezone

staged = '--staged' in sys.argv[2:]
if staged:
    sys.argv.remove('--staged')
flag = '-Dtail.fused='+str(not staged).lower()
order=[('pool','inline'),('inline','pool')]*3
before='''          loop(deadlineNanos, workload, buffer)
      }
    }
  }

  private def handle'''
after=before.replace('      }','      }(if (java.lang.Boolean.getBoolean("tail.inline")) ExecutionContext.parasitic else ec)')
# Resolve the context once so the timed path performs no property lookup.
code=instrument()
assert code.count(before)==1
code=code.replace(before,after).replace('private val fused =','private val inlineCompletion = java.lang.Boolean.getBoolean("tail.inline")\n  private val fused =').replace('if (java.lang.Boolean.getBoolean("tail.inline"))','if (inlineCompletion)')

def measure():
    cache=Path(os.environ.get('GRADLE_USER_HOME',Path.home()/'.gradle'))/'caches/modules-2/files-2.1'
    compiler=[next(cache.rglob(name+'.jar')) for name in ('scala3-compiler_3-3.3.5','scala3-interfaces-3.3.5','tasty-core_3-3.3.5','scala-asm-9.7.0-scala-2','compiler-interface-1.9.6','util-interface-1.9.8')]
    java=Path(os.environ['JAVA_HOME'])/'bin/java'
    run=datetime.now(timezone.utc).strftime(('staged' if staged else 'callback')+'-%Y%m%dT%H%M%SZ')
    commit=subprocess.check_output(['git','describe','--always','--dirty'],text=True).strip()
    with tempfile.TemporaryDirectory() as tmp:
        dest=Path(tmp)/src.name
        dest.write_text(code)
        jars=sorted(lib.glob('*.jar'))
        cp=os.pathsep.join(str(j) for j in jars if j.name!='scala-future.jar')
        subprocess.run([java,'-cp',os.pathsep.join(map(str,compiler+[cp])),'dotty.tools.dotc.Main','-classpath',cp,'-d',tmp,dest],check=True)
        out.mkdir(parents=True,exist_ok=False)
        inputs=[src,Path(__file__),Path(__file__).with_name('scala_tail.py'),*jars,*compiler]
        meta=dict(run=run,git=commit,order=order,fixed=fixed,sha256={p.name:digest(p) for p in inputs},instrumented_sha256=digest(dest))
        (out/'design.json').write_text(json.dumps(meta,indent=2)+'\n')
        for block,seq in enumerate(order,1):
            for variant in seq:
                path=out/f'{variant}-{block}.csv'
                args=[*fixed,'--run-id',run,'--repeat-id',str(block),'--manifest','design.json','--git-commit',commit,'--csv',str(raw)]
                prefix=[flag,f'-Dtail.inline={str(variant=="inline").lower()}',f'-Dtail.file={path}']
                cmd=[java,*prefix,'-cp',tmp+os.pathsep+str(lib/'*'),'com.innopolis.thesis.benchmark.Main',*args]
                subprocess.run([*cmd,'--command',shlex.join(['java',*cmd[1:]]).replace(tmp,'<temporary-classes>')],check=True)

if sys.argv[2:]==[]:
    measure()
assert sys.argv[2:] in ([],['--verify'])
meta=json.loads((out/'design.json').read_text())
assert meta['order']==[list(s) for s in order] and meta['fixed']==fixed
assert hashlib.sha256(code.encode()).hexdigest()==meta['instrumented_sha256']
with raw.open() as f: rows=list(csv.DictReader(f))
assert len(rows)==12 and len({(r['jdk_version'],r['host'],r['cpu_count']) for r in rows})==1
for i,r in enumerate(rows):
    block=i//2+1
    variant=order[block-1][i%2]
    args=shlex.split(r['command'])
    assert args[7:7+len(fixed)]==fixed and args[1]==flag and args[2]=='-Dtail.inline='+str(variant=='inline').lower()
    assert r['run_id']==meta['run'] and r['repeat_id']==str(block)
    assert [r[k] for k in ('model','pool_size','in_flight','external_limit','external_delay_ms','external_calls','wait_mode','failed','timed_out')]==['scala-future','4','64','128','50','1','blocking','0','0']
    path=out/f'{variant}-{block}.csv'
    assert args[3].endswith('/'+path.name)
    with path.open() as f:
        t=[list(map(int,r.values())) for r in csv.DictReader(f)]
    assert len(t)==int(r['completed']) and all(sorted(x)==x for x in t)
    lat=sorted(x[-1]-x[0] for x in t)
    for p in (50,95,99):
        assert abs(lat[math.ceil(len(lat)*p/100)-1]/1e6-float(r[f'p{p}_ms']))<0.00501
    print(block,variant,r['throughput_rps'],r['p99_ms'],statistics.median((x[-1]-x[3])/1e6 for x in t))
