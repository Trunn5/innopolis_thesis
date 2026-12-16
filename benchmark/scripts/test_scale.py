import gzip
from collections import Counter
import json
from pathlib import Path
import tempfile
import unittest

from scale import plan
import csv
from scale_summary import verify_depth, NS, MS, intervals, summarize, deadline_counts, comparisons, analyze


class ScalingTests(unittest.TestCase):
    def test_schedule(self):
        rows = list(plan(False))
        self.assertEqual(len(rows),1280)
        self.assertEqual(rows,list(plan(False)))
        self.assertEqual(Counter((r['mode'],r['workers']==64) for r in rows),
                         {('C',False):400, ('C',True):40, ('O',False):700, ('O',True):140})
        for b in range(1,6):
            configs = [tuple(v for k,v in r.items() if k!='block') for r in rows if r['block']==b]
            self.assertEqual(len(set(configs)),256)
        self.assertEqual(len(list(plan(True))),153)

    def test_clipping(self):
        self.assertEqual(intervals([(0,50),(20,110),(70,-1),(120,125)],100),(1.6,2))
        with self.assertRaises(ValueError):
            intervals([(2,1)],100)

    def test_recorded_depth(self):
        self.assertEqual(verify_depth([(5,1,1),(6,2,1),(7,1,-1)]),2)
        with self.assertRaises(ValueError):
            verify_depth([(5,1,1),(7,1,-1)])

    def test_deadlines(self):
        self.assertEqual(deadline_counts([50*MS,100*MS-1,100*MS,200*MS]),
                         {'timely_50':0,'timely_100':2,'timely_200':3})

    def setUp(self):
        t = tempfile.TemporaryDirectory()
        self.addCleanup(t.cleanup)
        self.path = Path(t.name)/'0001.csv.gz'
        self.cell = dict(mode='O',load=5,cap=1,detail='full',api='sync')
        self.rows = []
        for i,status in enumerate(['ok','reject','miss','error','unfinished']):
            p=i*NS//5
            ts=[p,p]+[-1]*11
            if status=='ok':
                ts=[0,0,1,2,3,4,5,-1,6,7,8,9,100*MS]
            if status=='miss':
                ts[1]+=NS//5
            if status=='error':
                ts[2:4]=[p+1,p+2]
                ts[-2:]=[p+3,p+4]
            if status=='unfinished':
                ts[2]=p+1
            self.rows.append([i,status,*ts,'exception' if status=='error' else ''])

    def emit(self):
        with gzip.open(self.path,'wt') as f:
            writer=csv.writer(f)
            writer.writerow('id status plan wake in out start computed submit fifo admit release publish queue seen error'.split())
            writer.writerows(self.rows)

    def test_ledger(self):
        self.emit()
        stats,_=summarize(self.path,self.cell,1,[11*NS,10,1,1])
        self.assertTrue(stats['driver_limited'])
        self.assertIsNone(stats['pass99'])
        self.assertEqual(stats['late'],1)
        self.assertEqual(stats['goodput'],0)
        self.assertEqual(stats['n'],5)
        self.assertEqual(stats['unfinished'],1)
        with self.assertRaises(ValueError):
            summarize(self.path,self.cell,1,[10*NS,10,1,1])
        self.rows.pop()
        self.emit()
        with self.assertRaises(ValueError):
            summarize(self.path,self.cell,1,[11*NS,10,1,1])

    def test_closed_replacement(self):
        self.cell.update(mode='C',load=1)
        self.rows=[self.rows[0],[1,'unfinished',100*MS, *([-1]*12),'']]
        self.emit()
        r,_=summarize(self.path,self.cell,1,[11*NS,10,1,1])
        self.assertAlmostEqual(r['rps'],1/11)
        self.rows[1][2]+=1
        self.emit()
        with self.assertRaises(ValueError):
            summarize(self.path,self.cell,1,[11*NS,10,1,1])

    def test_failure_retained(self):
        out=self.path.parent
        (out/'manifest.json').write_text(json.dumps(dict(cells=[self.cell])))
        (out/'0001.json').write_text(json.dumps(dict(cell=self.cell,exit=-9,watchdog=True)))
        rows,_=analyze(out)
        self.assertEqual(rows[0]['reason'],'watchdog')
        self.assertFalse(rows[0]['usable'])

    def test_block_contrasts(self):
        rows=[]
        for m,w,x,y,p99 in [('java',32,32,100,10),('java',32,64,150,15),
                             ('scala',32,32,90,9),('scala',32,64,180,13)]:
            rows.append(dict(block=1,profile='io',api='sync',purpose='grid',mode='C',model=m,
                             workers=w,load=x,rps=y,p99_ms=p99,ok=100,usable=True))
        pairs,_=comparisons(rows)
        growth=next(x for x in pairs if x['model']=='scala' and x['contrast']=='growth')
        self.assertTrue(growth['tail_sparse'])
        self.assertAlmostEqual(growth['relative_growth'],4/3)
        self.assertEqual(growth['delta_p99_ms'],-1)


if __name__=='__main__':
    unittest.main()
