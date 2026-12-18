import csv
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import start_pair as launcher


class LauncherTest(unittest.TestCase):
    def test_only_two_real_authorized_phones_honor_first(self):
        def read(*args):
            if args==('devices',):
                return ('List of devices attached\n'
                        's1 device\nemulator-5540 device\nwrong unauthorized\n'
                        'h1 device\nqemu device\ndisconnected offline\n')
            self.assertIn(args[1],('s1','h1','qemu'))
            if args[-1]=='ro.kernel.qemu':
                return '1' if args[1]=='qemu' else '0'
            if args[-1]=='ro.product.brand':
                return 'HONOR' if args[1]=='h1' else 'samsung'
            return 'test-model'
        with patch.object(launcher,'read',side_effect=read):
            self.assertEqual(launcher.phones(),[('h1','HONOR','test-model'),('s1','samsung','test-model')])

    def test_wrong_device_count_never_installs(self):
        with patch.object(launcher.shutil,'which',return_value='adb'),patch.object(launcher,'pair_run') as run,\
                patch('builtins.print'),patch.object(launcher,'phones') as phones:
            for n in (0,1,3):
                phones.return_value=[('id','brand','model')]*n
                with self.assertRaises(RuntimeError):
                    launcher.start()
            run.assert_not_called()

    def test_cancel_before_confirmation_keeps_devices_untouched(self):
        with patch.object(launcher.shutil,'which',return_value='adb'),patch.object(launcher,'pair_run') as run,\
                patch('builtins.print'),patch.object(launcher,'phones',return_value=[('id','brand','model')]*2):
            for keys in ([''],['4'],['1','']):
                with patch('builtins.input',side_effect=keys):
                    launcher.start()
            run.assert_not_called()

    def test_csv_has_a_row_for_a_missed_frame_and_no_identity_data(self):
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/'связь.json'
            path.write_text(json.dumps({'cases':[{'size':'compact','profile':'auto','exact':False,
                'acked':False,'from':'B','transmissions':3,'to_ack_ms':None,'digest':'hidden'}]}),encoding='utf8')
            launcher.csv_report(path)
            with path.with_suffix('.csv').open(encoding='utf-8-sig',newline='') as f:
                rows=list(csv.DictReader(f,delimiter=';'))
            self.assertEqual(len(rows),1)
            self.assertEqual(rows[0]['Размер кадра'],'compact')
            self.assertEqual(rows[0]['До ответа, мс'],'')
            self.assertEqual(rows[0]['Точно получено'],'False')
            self.assertNotIn('hidden',rows[0].values())


if __name__=='__main__':
    unittest.main()
