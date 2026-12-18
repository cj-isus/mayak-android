import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import mayak2_pair as qa


class CoordinatorTest(unittest.TestCase):
    def setUp(self):
        self.tx={'tx':True,'at':1100,'ack':2930,'digest':'same','volume':3,'attempts':1,'parts':1}
        self.rx={'tx':False,'at':1730,'count':1,'source':'sound','digest':'same','volume':2,'mode':0}
        self.clocks={'A':qa.Clock(100,5),'B':qa.Clock(-100,9)}
        self.case={'from':'A','mode':'auto'}

    def measure(self):
        return qa.result(self.case,self.tx,self.rx,self.clocks)

    def test_quiet_profiles_only(self):
        defaults=qa.cases((*qa.QUIET,'auto','range'),5,True,True)
        self.assertEqual(len(defaults),62)
        self.assertTrue(all(c['mode']!='audible' for c in defaults))
        for modes in (['audible'],[],['auto','audible'],['any']):
            with self.assertRaises(ValueError):
                qa.cases(modes,1,True,False)
        with self.assertRaises(ValueError):
            qa.cases(qa.MODES,10,True,True)

    def test_series_exercises_all_three_wire_sizes_in_both_directions(self):
        series=qa.cases(('auto',*qa.QUIET),3,True,True)
        self.assertEqual(len(series),32)
        for side in 'AB':
            sizes=[row['size'] for row in series if row['from']==side]
            self.assertEqual(sizes.count('compact'),10)
            self.assertEqual(sizes.count('full'),5)
            self.assertEqual(sizes.count('multi'),1)
        for i,row in enumerate(series):
            prefix=f'{i:02d}'
            body=row['body']
            encoded=(prefix+((' '+body+' ') if body else '')+'9fab0e')
            size=len(encoded.encode('utf8' if '👋' in body else 'cp1251'))
            self.assertEqual(row['size'],'compact' if size==8 else 'full' if size<=24 else 'multi')

    def test_wrong_size_or_no_transmission_is_an_invalid_run(self):
        self.case['size']='compact'
        for size,n in [('full',1),(None,2),('compact',0)]:
            self.tx.update(size=size,attempts=n)
            with self.assertRaises(RuntimeError):
                self.measure()
        self.tx.update(size='compact',attempts=1)
        self.assertTrue(self.measure()['acked'])

    def test_latency_summary_never_merges_packet_sizes(self):
        rows=[{**self.measure(),'size':'compact'}, {**self.measure(),'size':'full','to_ack_ms':3000},
              {**self.measure(),'size':'multi','to_ack_ms':None,'acked':False}]
        groups=qa.summary(rows)['sizes']
        self.assertEqual(groups['compact']['ack_median_ms'],1830)
        self.assertEqual(groups['full']['ack_median_ms'],3000)
        self.assertIsNone(groups['multi']['ack_median_ms'])
        self.assertEqual(groups['multi']['total'],1)

    def test_same_phone_double_adb_is_rejected_before_install(self):
        with tempfile.TemporaryDirectory() as folder:
            target=Path(folder)/'test.json'
            options=qa.argparse.Namespace(a='one',b='two',profiles='auto',repeat=1,one_way=False,
                    long=False,conditions='QA',virtual=False,adb='adb',out=target,prepare=Path(folder))
            with patch.object(qa.Phone,'boot_id',return_value='boot'),patch.object(qa.Phone,'prepare') as prepare:
                with self.assertRaisesRegex(ValueError,'same phone'):
                    qa.pair_run(options)
                prepare.assert_not_called()
            self.assertFalse(json.loads(target.read_text(encoding='utf8'))['completed'])
            self.assertNotIn('boot',target.read_text(encoding='utf8'))

    def test_asymmetric_and_multiframe(self):
        jobs=qa.cases(['auto'],3,False,True)
        self.assertEqual([x['from'] for x in jobs],['A']*4)
        self.assertIn('👋',jobs[-1]['body'])

    def test_only_exact_text_received_by_microphone_and_authenticated_answer_counts(self):
        self.assertTrue(self.measure()['acked'])
        self.tx['ack']=0
        self.assertTrue(self.measure()['exact'])
        self.assertFalse(self.measure()['acked'])
        self.tx['ack']=2930
        self.rx['digest']='other'
        self.assertFalse(self.measure()['acked'])
        self.rx['digest']='same'
        self.rx['source']='qr'
        self.assertFalse(self.measure()['exact'])
        self.rx['source']='sound'
        self.rx['count']=2
        self.assertTrue(self.measure()['duplicate'])
        self.assertFalse(self.measure()['acked'])
        self.rx['mode']=4
        with self.assertRaises(AssertionError):
            self.measure()

    def test_two_clock_estimate_and_local_ack(self):
        row=self.measure()
        self.assertEqual(row['to_ack_ms'],1830)
        self.assertEqual(row['to_open_ms_est'],830)
        self.assertEqual(row['clock_uncertainty_ms_est'],16)
        self.clocks['A']=None
        self.assertIsNone(self.measure()['to_open_ms_est'])
        self.assertEqual(self.measure()['to_ack_ms'],1830)

    def test_report_contains_no_test_data_or_identifiers(self):
        row=json.dumps(self.measure())
        for field in ('digest','M2.K','secret','same','serial'):
            self.assertNotIn(field,row)

    def test_statistics_keep_losses_in_denominator(self):
        rows=[self.measure()]
        self.tx['attempts']=2
        self.tx['ack']=6300
        rows.append(self.measure())
        self.tx['ack']=0
        rows.append(self.measure())
        report=qa.summary(rows)['all']
        self.assertEqual(report['total'],3)
        self.assertEqual(report['first_try'],1)
        self.assertEqual(report['exact'],3)
        self.assertEqual(report['with_ack'],2)
        self.assertEqual(report['ack_p95_ms'],5200)
        self.assertIsNone(qa.summary([])['all']['ack_median_ms'])

    def test_rejects_unexpected_barriers_and_serial(self):
        with self.assertRaises(ValueError):
            qa.Phone('other phone','a'*32)
        d=qa.Phone('example:123','a'*32)
        with self.assertRaises(ValueError):
            d.put('../escape','ok')
        with self.assertRaises(ValueError):
            d.put('card',"abc' something")
        with patch.object(d,'cmd') as cmd:
            d.put('ready','ok')
            text=str(cmd.call_args)
            self.assertIn('cache/air2-',text)
            self.assertNotIn('volume',text)


if __name__=='__main__':
    unittest.main()
