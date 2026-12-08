"""Check supplemental run identities, raw commands, summaries and preserved launch scripts.
Run from benchmark/: python3 -B ../output/panel/check.py
"""
from pathlib import Path
import csv, hashlib, json, shlex, subprocess, sys

root=Path(__file__).parent
assert __debug__, 'Run without -O'
series={'sensitivity':('sweep',60),'window':('window',12),'adapters':('adapters',60),
        'tail':('scala_tail',18),'callback':('callback',12),'staged':('callback',12),
        'cases':('cases',325),'deadline':('deadline',25)}
def read(path):
    with path.open() as f:return list(csv.DictReader(f))

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def check_equal(content,path):
    assert content.splitlines()==path.read_text().splitlines(),path

seen=set()
hosts=set()
for k,(script,n) in series.items():
    folder=root/k
    meta=json.loads((folder/'design.json').read_text())
    assert meta['run'] not in seen
    seen.add(meta['run'])
    for name,value in meta['sha256'].items():
        if name.endswith('.py'):
            assert any(f.exists() and sha(f)==value for f in (root/name,root/'recorded'/name)),(k,name)
        if name.endswith(('.java','.scala')):
            assert any(sha(p)==value for p in Path('.').glob('*/src/main/**/'+name)),(k,name)
    rows=read(folder/'runs.csv')
    assert len(rows)==n and sum(1 if isinstance(seq,str) else len(seq) for seq in meta['order'])==n
    for r in rows:
        hosts.add((r['cpu_count'],r['host'],r['jdk_version']))
        tokens=shlex.split(r['command'])
        i=tokens.index('--scenario')
        opts=dict(zip(tokens[i::2],tokens[i+1::2]))
        assert opts['--scenario']==r['scenario']=='custom' and int(r['failed'])==0
        assert r['manifest']==opts['--manifest']=='design.json'
        assert r['run_id']==opts['--run-id']==meta['run'] and r['git_commit']==opts['--git-commit']==meta['git']
        assert r['repeat_id']==opts['--repeat-id'] and int(opts['--duration-sec'])==float(r['duration_sec'])
        for key in ['external_limit','external_calls','external_delay_ms','in_flight']:
            assert r[key]==opts['--'+key.replace('_','-')]
        assert r['pool_size']==('0' if opts['--model']=='virtual' else opts['--pool-size'])
        assert r['fan_out']==opts.get('--fan-out','false')
        assert r['timeout_ms']==opts.get('--timeout-ms','0')
        assert int(r['completed'])+int(r['timed_out'])>0
        if k in ('sensitivity','adapters'):
            assert int(r['max_occupied_slots'])==min(int(r['in_flight']),int(r['pool_size']),int(r['external_limit']))
    cmd=[sys.executable,'-B',str(root/(script+'.py')),str(folder),'--verify']
    if k=='staged':cmd.append('--staged')
    report=subprocess.check_output(cmd,text=True)
    if k in ('cases','deadline'):check_equal(report,root/(k+'-summary.csv'))
    print(k,n,'verified')
assert len(hosts)==1
check_equal(subprocess.check_output([sys.executable,'-B',str(root/'summary.py')],text=True),root/'scala-summary.csv')
base=read(Path('results/matrix.csv'))+read(Path('results/edge-cases.csv'))
control=read(root.parent/'defense/control/control.csv')
assert len(base)==175 and len(control)==18
assert len(base)+len(control)+sum(n for _,n in series.values())==717
print('524 supplemental rows checked, 193 prior rows counted separately.')
import tempfile,subprocess,sys
with tempfile.TemporaryDirectory() as tmp:
    for source,dataset in [('matrix','matrix'),('edge-cases','edge')]:
        for action,suffix in [('validate','validated'),('aggregate','summary')]:
            name=source+'.'+suffix+'.csv'
            dest=Path(tmp)/name
            src=Path('results')/(source+('.csv' if action=='validate' else '.validated.csv'))
            subprocess.run([sys.executable,'-B','scripts/evidence.py',action,'--input',str(src),'--dataset',dataset,'--repeats','5','--output',str(dest)],check=True,stdout=subprocess.DEVNULL)
            assert dest.read_bytes()==(Path('results')/name).read_bytes(),name
subprocess.run([sys.executable,'-B','scripts/worker_control.py',str(root.parent/'defense/control'),'--verify'],check=True)
print('Original validation and aggregation reproduced byte for byte.')
