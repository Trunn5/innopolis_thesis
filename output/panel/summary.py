"""Generate one row per Scala run after scala_tail.py and callback.py validation."""
import csv, math, shlex, statistics, sys
from pathlib import Path
root=Path(__file__).parent
writer=csv.writer(sys.stdout,lineterminator='\n')
writer.writerow(['block','variant','completed','throughput_rps','p50_ms','p95_ms','p99_ms','interior_p99','tail_n','start_cpu','cpu_call','call','return_end','median_return_end'])
for series in ('tail','callback','staged'):
    with (root/series/'runs.csv').open() as f:
        rows=list(csv.DictReader(f))
    for r in rows:
        path=next(s.split('=',1)[1] for s in shlex.split(r['command']) if s.startswith('-Dtail.file='))
        variant=Path(path).stem.split('-')[0]
        base=[r['repeat_id'],('chain-' if series=='staged' else '')+variant,*[r[k] for k in ('completed','throughput_rps','p50_ms','p95_ms','p99_ms')]]
        if variant=='original':
            writer.writerow(base+['NA']*7)
            continue
        with (root/series/Path(path).name).open() as f:
            data=[list(map(int,t.values())) for t in csv.DictReader(f)]
        assert len(data)==int(r['completed']) and all(sorted(t)==t for t in data)
        def latency(t):return t[-1]-t[0]
        def p99(ts):return sorted(map(latency,ts))[math.ceil(len(ts)*.99)-1]
        origin=min(t[0] for t in data)
        interior=[t for t in data if 1e9<=t[-1]-origin<11e9]
        threshold=p99(data)
        assert abs(threshold/1e6-float(r['p99_ms']))<=.00501
        tail=[t for t in data if latency(t)>=threshold]
        means=[statistics.mean((t[j+1]-t[j])/1e6 for t in tail) for j in range(4)]
        assert abs(sum(means)-statistics.mean(latency(t)/1e6 for t in tail))<1e-6
        writer.writerow(base+[round(p99(interior)/1e6,2),len(tail),*[round(v,5) for v in means],
                              round(statistics.median((t[-1]-t[3])/1e6 for t in data),5)])
