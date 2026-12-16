"""Rebuild cell statistics and within-block comparisons from recorded monotonic timestamps."""
import argparse
import csv
import gzip
import json
import math
from collections import Counter, defaultdict
from pathlib import Path

NS = 10**9
MS = 10**6


def check(ok, why):
    if not ok:
        raise ValueError(why)


def quantile(values, q=.99):
    return sorted(values)[math.ceil(q*len(values))-1] if values else None


def write(path, rows):
    fields = list(dict.fromkeys(k for row in rows for k in row))
    with path.open('w', newline='') as stream:
        writer = csv.DictWriter(stream, fieldnames=fields, lineterminator='\n')
        writer.writeheader()
        writer.writerows(rows)


def deadline_counts(latencies):
    return {f'timely_{ms}':sum(x < ms*MS for x in latencies) for ms in (50,100,200)}


def intervals(pairs, duration):
    # Integrate depth independently from the clipped sum of residence times.
    edges = Counter()
    area = 0
    for a,b in pairs:
        if a < 0 or a >= duration:
            continue
        b = min(duration,b) if b >= 0 else duration
        check(a <= b, 'negative interval')
        area += b-a
        edges[a] += 1
        edges[b] -= 1
    total = peak = depth = last = 0
    for t, change in sorted(edges.items()):
        total += depth * (t-last)
        depth += change
        peak = max(peak, depth)
        last = t
    check(area == total and depth == 0, 'depth imbalance')
    return area/duration, peak


def verify_depth(marks):
    # Tied nanoTime ticks may contain several operations. The net change is unambiguous.
    depth = peak = 0
    import itertools
    for _, changes in itertools.groupby(sorted(marks), key=lambda x:x[0]):
        group = list(changes)
        depth += sum(delta for t,n,delta in group)
        check(depth >= 0 and any(n == depth for t,n,delta in group), 'recorded depth mismatch')
        peak = max(peak,max(n for t,n,delta in group))
    return peak


def events(path):
    with gzip.open(path, 'rt') as f:
        for i, row in enumerate(csv.DictReader(f)):
            check(int(row['id']) == i, 'event order')
            yield {k:v if k in ('status','error') else int(v) for k,v in row.items()}


def summarize(path, cell, seconds, end):
    rows = list(events(path))
    n = len(rows)
    duration = seconds*NS
    elapsed, cpu, threads, active = end[:4]
    check(duration <= elapsed <= duration+10*NS, 'absolute drain deadline')
    opened = cell['mode']=='O'
    load = cell['load']
    if opened:
        check(n == seconds*load, 'missing schedule entries')
    counts = Counter()
    latency, accepted_latency, wake, gaps = [], [], [], []
    late_insert = 0
    prior = None
    inner, completed = 0,0
    per_sec = [Counter() for _ in range(seconds)]
    for i,r in enumerate(rows):
        t = r['plan']
        outcome = r['status']
        check(0 <= t < duration and outcome in ('ok','error','unfinished','reject','miss'), 'outcome')
        check(opened or outcome not in ('miss','reject'), 'unexpected admission')
        counts[outcome] += 1
        sec = per_sec[t//NS]
        sec[outcome] += 1
        if opened:
            check(t == i*NS//load and r['wake'] >= t, 'clock')
            wake.append(r['wake']-t)
            if outcome in ('miss','reject'):
                check(r['in'] == -1 and r['seen']==-1, 'rejected but admitted')
                if outcome=='reject':
                    check(r['wake'] < (i+1)*NS//load, 'late rejection')
                continue
            check(r['in'] >= r['wake'], 'early insertion')
            late_insert += r['in'] >= (i+1)*NS//load
            if prior is not None:
                gaps.append(r['in']-prior)
            prior = r['in']
        if outcome == 'unfinished':
            check(r['seen']==-1 and elapsed==duration+10*NS, 'unfinished')
            continue
        check(t <= r['seen'] <= elapsed, 'completion clock')
        if outcome == 'error':
            check(bool(r['error']), 'unknown failure')
            continue
        keys = ['plan'] + (['wake','in'] if opened else []) + ['out','start']
        if cell['detail']=='full':
            keys += ['computed']
        keys += ['submit']
        if cell['detail']=='full' and cell['api']=='async':
            keys += ['fifo']
        keys += ['admit','release','publish','queue','seen']
        stamps = [r[k] for k in keys]
        check(stamps == sorted(stamps), f'stage order {i}')
        dt = r['seen'] - t
        latency.append(dt)
        sec['timely'] += dt < 100*MS
        if opened:
            accepted_latency.append(r['seen']-r['in'])
        completed += r['seen'] < duration
        inner += duration*.1 <= r['seen'] < duration*.9
    if not opened:
        check(Counter(r['plan'] for r in rows) == Counter({0:load}) +
              Counter(r['seen'] for r in rows if 0 <= r['seen'] < duration), 'closed loop conservation')
    ok = counts['ok']
    check(n > 0 and ok >= 0, 'empty run')
    extra = deadline_counts(latency)
    timely = extra['timely_100']
    check(n == sum(counts.values()) and ok == len(latency), 'conservation')
    check(active <= min(64, cell['cap'] if opened else load), 'service capacity')
    info = {key:counts[key] for key in ('ok','error','unfinished','miss','reject')}
    info.update(n=n, elapsed_s=elapsed/NS, drain_ms=(elapsed-duration)/MS, rps=ok*NS/elapsed,
                completions_rps=completed/seconds, inner_rps=inner/(seconds*.8),
                p99_ms=quantile(latency)/MS if ok else None, tail_sparse=ok<10000,
                peak_threads=threads, peak_calls=active, cpu_s=cpu/NS, cpu_us=cpu/1000/ok if ok else None)
    if len(end)>4:
        info.update(window_cpu_s=end[4]/NS, generator_cpu_s=end[5]/NS if end[5]>=0 else None)
    if opened:
        limited = (late_insert+counts['miss'])*1000 > n or quantile(wake)*load > NS
        info.update(extra, late=ok-timely, timely_pct=timely*100/n, goodput=timely/seconds,
                    cpu_per_timely_us=cpu/1000/timely if timely else None, late_insert=late_insert,
                    driver_limited=limited, pass99=(timely*100>=99*n) if not limited else None,
                    wake_p99_us=quantile(wake)/1000, min_gap_us=min(gaps)/1000 if gaps else None,
                    admission_p99_ms=quantile(accepted_latency)/MS if ok else None)
    stages = [('dispatch','plan','start'),('compute','start','computed'),
              ('handoff','computed','submit'),('admission','submit','admit'),
              ('hold','admit','release'),('publication','release','publish'),
              ('delivery','publish','queue'),('coordinator','queue','seen')]
    if opened:
        stages += [('input','in','out'),('accepted','in','seen')]
    if cell['api']=='async':
        stages += [('timer','submit','fifo'),('fifo','fifo','admit')]
    if cell['detail']=='light':
        stages = [x for x in stages if 'computed' not in x and 'fifo' not in x]
    if 'depth_in' in rows[0]:
        for name,a,b in [('input','in','out'),('result','queue','seen')]:
            if name=='input' and not opened:
                continue
            marks = [(r[k],r['depth_'+k],delta) for r in rows for k,delta in [(a,1),(b,-1)]
                     if r[k]>=0]
            info[name+'_recorded_peak'] = verify_depth(marks)
    admitted = [r for r in rows if r['status'] not in ('miss','reject')]
    for name,a,b in stages:
        spans = [(r[a],r[b]) for r in admitted if r[a]>=0 and (r[b]>=0 or r['status']=='unfinished')]
        mean, peak = intervals(spans,duration)
        info[name+'_mean_n'] = mean
        info[name+'_peak_n'] = peak
        complete = [y-x for x,y in spans if y>=0]
        info[name+'_ms'] = sum(complete)/len(complete)/MS if complete else None
    if opened:
        check(info['accepted_peak_n']<=cell['cap'], 'admission capacity')
    else:
        for q in range(4):
            start = duration*(1+2*q)//10
            stop = start + duration//5
            info[f'waiting_q{q+1}'] = sum(max(0,min(stop,r['start'] if r['start']>=0 else stop)
                                              -max(start,r['plan'])) for r in rows)/(stop-start)
    for i, sec in enumerate(per_sec):
        sec['second'] = i
        sec['backlog'] = sum(0 <= r['in' if opened else 'plan'] < (i+1)*NS and (r['seen']<0 or r['seen'] >= (i+1)*NS)
                             and r['status'] not in ('miss','reject') for r in rows)
    return info, per_sec


def analyze(directory, partial=False):
    meta = json.loads((directory/'manifest.json').read_text())
    rows, times = [], []
    for i,cell in enumerate(meta['cells'],1):
        key = f'{i:04}'
        record = directory/(key+'.json')
        if not record.exists() and partial:
            break
        result = json.loads(record.read_text())
        check(cell==result['cell'], 'order')
        row = dict(run=key, **cell, exit=result.get('exit'), wall_s=result.get('wall_s'),
                   watchdog=result.get('watchdog'), usable=False)
        rows.append(row)
        if result.get('exit') not in (0,3):
            row['reason'] = 'watchdog' if result.get('watchdog') else 'process_failure'
            continue
        lines = (directory/(key+'.log')).read_text().splitlines()
        start = int(next(l for l in lines if l.startswith('WINDOW,')).split(',')[1])
        end = list(map(int,next(l for l in lines if l.startswith('END,')).split(',')[1:]))
        rss = [v for t,v in result['samples'] if start<=t<start+meta['seconds']*1000 and v]
        row.update(rss_mib=result['rss_peak']/2**20, window_mib=max(rss)/2**20 if rss else None)
        info, per_sec = summarize(directory/(key+'.csv.gz'), cell, meta['seconds'], end)
        row.update(info)
        row['reason'] = 'driver' if info.get('driver_limited') else 'drain' if result['exit'] else 'ok'
        row['usable'] = row['reason']=='ok'
        times.extend(dict(run=key,**sec) for sec in per_sec)
    return rows, times


def comparisons(rows):
    by_key = {}
    for r in rows:
        if r['purpose']=='grid':
            by_key[r['block'],r['profile'],r['api'],r['mode'],r['model'],r['workers'],r['load']] = r
    pairs, bounds = [], []
    for block,profile,api,mode,model,w in sorted(set(k[:-1] for k in by_key)):
        def find(model,w,load):
            return by_key.get((block,profile,api,mode,model,w,load))
        base = dict(block=block,profile=profile,api=api,mode=mode,model=model,workers=w)
        if mode=='C':
            for lo,hi in [(8,32),(32,64),(64,128)]:
                ref = 8 if api=='async' else 32
                group = [find(m,p,x) for m,p in [(model,w),('java',ref)] for x in (lo,hi)]
                if not all(group):
                    continue
                a,b,c,d = group
                valid = all(r['usable'] and r['ok'] for r in group)
                item = dict(**base,contrast='growth',low=lo,high=hi,valid=bool(valid),
                            tail_sparse=any(r.get('tail_sparse', True) for r in group))
                if valid:
                    item.update(growth=b['rps']/a['rps'], relative_growth=b['rps']/a['rps']/(d['rps']/c['rps']),
                                delta_p99_ms=b['p99_ms']-a['p99_ms']-d['p99_ms']+c['p99_ms'])
                pairs.append(item)
        else:
            passed, boundary, gap = None, None, False
            for x in sorted(k[-1] for k in by_key if k[:-1]==(block,profile,api,mode,model,w)):
                a = find(model,w,x)
                if boundary is None:
                    if not a['usable']:
                        boundary,gap = x,True
                    elif not a['pass99']:
                        boundary = x
                    else:
                        passed = x
            bounds.append(dict(**base,highest_prefix=passed,first_break=boundary,invalid_break=gap))
        refs = [('java',8)] if api=='async' else [('java',32),('java',64),('scala',32),('scala',64)]
        for x in sorted(k[-1] for k in by_key if k[:-1]==(block,profile,api,mode,model,w)):
            a=find(model,w,x)
            for m,p in refs:
                b=find(m,p,x)
                if not b or a is b:
                    continue
                valid=a['usable'] and b['usable']
                item=dict(**base,contrast='at_load',load=x,reference=m,ref_workers=p,valid=valid,
                          tail_sparse=a.get('tail_sparse',True) or b.get('tail_sparse',True))
                if valid:
                    if b['rps']:
                        item.update(rate_ratio=a['rps']/b['rps'])
                    if a['ok'] and b['ok']:
                        item.update(delta_p99_ms=a['p99_ms']-b['p99_ms'])
                    if mode=='O':
                        item.update(delta_pp=a['timely_pct']-b['timely_pct'],delta_goodput=a['goodput']-b['goodput'])
                pairs.append(item)
    return pairs,bounds


def predictions(rows):
    """Report each conditional prediction separately, including missing contrasts."""
    trials = []
    data = {(r['block'],r['mode'],r['api'],r['model'],r['workers'],r['load']):r
            for r in rows if r['purpose']=='grid' and r['profile']=='io'}
    for block in sorted(set(k[0] for k in data)):
        def find(mode,api,m,w,x):
            return data.get((block,mode,api,m,w,x))
        for ref in ('java','scala'):
            for x in (64,128):
                a,b=[find('C','sync',ref,w,x) for w in (32,64)]
                row=dict(block=block,hypothesis='pool',model=ref,load=x,status='missing')
                if a and b and a['usable'] and b['usable'] and a['rps']:
                    steady=min(a[f'waiting_q{q}'] for q in range(1,5))>=1
                    condition=steady and 29<=a['hold_mean_n']<=32
                    gain=b['rps']/a['rps']
                    row.update(ratio=gain,status=('met' if gain>=1.25 else 'contradicted')
                               if condition else 'inapplicable')
                trials.append(row)
            for m in ('virtual','zio','kotlin'):
                results=[]
                for x in (1600,2400):
                    row=dict(block=block,hypothesis='timely',reference=ref,model=m,load=x,status='missing')
                    a,b=[find('O','sync',ref,w,x) for w in (32,64)]
                    alt=find('O','sync',m,8,x)
                    if all(r and r['usable'] for r in (a,b,alt)):
                        d32=alt['timely_pct']-a['timely_pct']
                        d64=alt['timely_pct']-b['timely_pct']
                        row.update(d32_pp=d32,d64_pp=d64,reversed=d64<=-5,
                                   status=('met' if d64<5 else 'contradicted') if d32>=5 else 'inapplicable')
                    results.append(row['status'])
                    trials.append(row)
                trials.append(dict(block=block,hypothesis='persistent_advantage',model=m,reference=ref,
                                   status='missing' if 'missing' in results else
                                   ('yes' if results==['contradicted']*2 else 'no')))
        for _,mode,api,m,w,x in sorted(k for k in data if k[0]==block and k[1]=='C' and k[-1]==64):
            a,b=[find(mode,api,m,w,y) for y in (64,128)]
            row=dict(block=block,hypothesis='saturation',model=m,api=api,workers=w,status='missing')
            if a and b and a['usable'] and b['usable'] and a['ok'] and b['ok']:
                stable=abs(b['hold_ms']/a['hold_ms']-1)<=.05
                condition=stable and min(a['hold_mean_n'],b['hold_mean_n'])>=61
                ratio=b['p99_ms']/a['p99_ms']
                row.update(ratio=ratio,tail_sparse=a['tail_sparse'] or b['tail_sparse'],balance=abs(b['rps']/a['rps']-1)<=.12,
                           status=('met' if ratio>=1.20 else 'contradicted') if condition else 'inapplicable')
            trials.append(row)
    return trials


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('directory',type=Path)
    parser.add_argument('--partial',action='store_true')
    args=parser.parse_args()
    rows,times=analyze(args.directory,args.partial)
    pairs,bounds=comparisons(rows)
    for name,data in [('runs',rows),('seconds',times),('pairs',pairs),('bounds',bounds),('predictions',predictions(rows))]:
        write(args.directory/(name+'.csv'),data)
    print(len(rows),Counter(r['reason'] for r in rows))
    for mode in ('C','O'):
        for load in sorted({r['load'] for r in rows if r['mode']==mode}):
            group=[r for r in rows if r['load']==load and r['mode']==mode]
            print(mode,load,'valid',sum(r['usable'] for r in group),'/',len(group),
                  'miss',sum(r.get('miss',0) for r in group))


if __name__ == '__main__':
    main()
