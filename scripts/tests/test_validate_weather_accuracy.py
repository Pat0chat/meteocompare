import csv
import tempfile
import unittest
from datetime import datetime, timezone, timedelta
from pathlib import Path
from scripts.validate_weather_accuracy import compare, read_csv, contingency, ENGINES


class WeatherAccuracyTests(unittest.TestCase):
    def test_paired_metrics_and_missing_are_not_zero(self):
        start = datetime(2026,1,1,12,tzinfo=timezone.utc)
        before, after, obs = {}, {}, {}
        for i, (actual,pred1,pred2) in enumerate([(True,True,True),(False,True,False),(True,False,True),(False,False,False)]):
            at = start + timedelta(hours=i)
            key = ('station',at,at+timedelta(hours=1))
            obs[key] = dict(sun=20,rain=.2 if actual else 0,condition='RAIN' if actual else 'CLEAR',regime='winter',region='oceanic',season='DJF')
            for engine in ENGINES:
                forecast_key = key + (start-timedelta(hours=6), engine)
                before[forecast_key] = dict(sun=10,rain=.3 if pred1 else 0,prob=50,condition='RAIN' if pred1 else 'CLEAR')
                after[forecast_key] = dict(sun=25 if i!=3 else None,rain=.3 if pred2 else 0,prob=100 if pred2 else 0,condition='RAIN' if pred2 else 'CLEAR')
        report = compare(before,after,obs)
        self.assertEqual(len(report['engines_present']),4)
        group = next(g for g in report['groups'] if g['stratum']=='all')
        self.assertEqual(group['before']['sunshine'],dict(n=3,MAE_minutes=10,bias_minutes=-10))
        self.assertEqual(group['after']['sunshine'],dict(n=3,MAE_minutes=5,bias_minutes=5))
        self.assertEqual(group['before']['coverage']['sun'],4)
        self.assertEqual(group['after']['coverage']['sun'],3)
        self.assertEqual(group['before']['measurable_rain']['FAR'],.5)
        self.assertEqual(group['before']['measurable_rain']['POD'],.5)
        self.assertAlmostEqual(group['before']['measurable_rain']['CSI'],1/3)
        self.assertEqual(group['after']['measurable_rain']['CSI'],1)
        self.assertEqual(group['before']['Brier']['score'],.25)
        self.assertEqual(group['after']['Brier']['score'],0)
        self.assertEqual(group['after']['conditions']['confusion'],{'CLEAR':{'CLEAR':2},'RAIN':{'RAIN':2}})

    def test_empty_events_do_not_imply_perfect_score(self):
        self.assertIsNone(contingency([(False,False)])['CSI'])
        self.assertIsNone(contingency([])['POD'])

    def test_csv_refuses_late_forecast_duplicate_and_invalid_values(self):
        fields = 'location,valid_start,valid_end,sunshine_minutes,precip_mm,condition,issued_at,engine,rain_probability_pct'
        row = 'A,2026-01-01T10:00:00Z,2026-01-01T11:00:00Z,20,0,CLEAR,2026-01-01T09:00:00Z,MULTI_CONSENSUS,5'
        with tempfile.TemporaryDirectory() as d:
            p = Path(d)/'data.csv'
            p.write_text(fields+'\n'+row+'\n')
            self.assertEqual(len(read_csv(p,True)),1)
            for invalid in [row+'\n'+row,row.replace('09:00:00Z','11:00:00Z'),row.replace(',20,',',61,'),row.replace(',20,',',nan,')]:
                p.write_text(fields+'\n'+invalid+'\n')
                with self.assertRaises(ValueError):
                    read_csv(p,True)

if __name__ == '__main__':
    unittest.main()
