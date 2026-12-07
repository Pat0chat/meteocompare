#!/usr/bin/env python3
"""Compare paired, frozen application forecasts to independent observations.

Input CSV contracts and a reproducible acquisition protocol are in
 docs/weather-reliability.md. No network, imputation or fit to the holdout set.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path
from statistics import mean

ENGINES = ('MULTI_CONSENSUS', 'CALIBRATION', 'SCENARIOS', 'ADAPTIVE')
CONDITIONS = frozenset('CLEAR MAINLY_CLEAR PARTLY_CLOUDY VEILED OVERCAST FOG DRIZZLE RAIN RAIN_SHOWERS SNOW SNOW_SHOWERS FREEZING_RAIN THUNDERSTORM'.split())
WET = CONDITIONS - {'CLEAR', 'MAINLY_CLEAR', 'PARTLY_CLOUDY', 'VEILED', 'OVERCAST', 'FOG'}


def instant(s):
    value = datetime.fromisoformat(s.replace('Z', '+00:00'))
    if value.utcoffset() is None:
        raise ValueError(f'Timestamp must be timezone aware: {s}')
    return value


def number(row, field, lo=0, hi=math.inf):
    value = row[field].strip()
    if not value:
        return None
    n = float(value)
    if not math.isfinite(n) or not lo <= n <= hi:
        raise ValueError(f'Invalid {field}: {value}')
    return n


def category(row):
    value = row['condition'].strip()
    if not value:
        return None
    if value not in CONDITIONS:
        raise ValueError(f'Invalid condition: {value}')
    return value


def read_csv(path, forecast):
    rows = {}
    fields = {'location', 'valid_start', 'valid_end', 'sunshine_minutes', 'precip_mm', 'condition'}
    fields |= {'issued_at', 'engine', 'rain_probability_pct'} if forecast else {'regime', 'region', 'season'}
    with open(path, newline='', encoding='utf-8-sig') as file:
        reader = csv.DictReader(file)
        if not fields <= set(reader.fieldnames or []):
            raise ValueError(f'{path}: missing columns {fields-set(reader.fieldnames or [])}')
        for raw in reader:
            start, end = instant(raw['valid_start']), instant(raw['valid_end'])
            length = (end-start).total_seconds()/60
            if not 0 < length <= 1500 or not raw['location'].strip():
                raise ValueError('Invalid interval or location')
            key = (raw['location'], start, end)
            row = dict(sun=number(raw, 'sunshine_minutes', hi=length),
                       rain=number(raw, 'precip_mm'), condition=category(raw))
            if forecast:
                issued = instant(raw['issued_at'])
                if issued > start or raw['engine'] not in ENGINES:
                    raise ValueError('Forecast issued after validity start, or unknown engine')
                key += (issued, raw['engine'])
                row['prob'] = number(raw, 'rain_probability_pct', hi=100)
            else:
                row.update({name: raw[name].strip() or 'unspecified' for name in ('regime','region','season')})
            if key in rows:
                raise ValueError(f'Duplicate key: {key}')
            rows[key] = row
    return rows


def ratio(n, d):
    return n/d if d else None


def contingency(pairs):
    tp = sum(p and o for p,o in pairs)
    fp = sum(p and not o for p,o in pairs)
    fn = sum(not p and o for p,o in pairs)
    tn = len(pairs)-tp-fp-fn
    return dict(n=len(pairs), tp=tp, fp=fp, fn=fn, tn=tn,
                FAR=ratio(fp,tp+fp), POD=ratio(tp,tp+fn), CSI=ratio(tp,tp+fp+fn))


def scores(rows, version):
    # Compare metric-specific common samples; report abstentions separately.
    solar, rain, prob, conditions, occurrence = [], [], [], [], []
    for before, after, obs in rows:
        sample = (before,after)[version]
        if all(r.get('sun') is not None for r in (before,after,obs)):
            solar.append(sample['sun']-obs['sun'])
        if all(r.get('rain') is not None for r in (before,after,obs)):
            rain.append((sample['rain'] > .1, obs['rain'] > .1))
        if before.get('prob') is not None and after.get('prob') is not None and obs.get('rain') is not None:
            prob.append((sample['prob']/100 - int(obs['rain'] > .1))**2)
        if all(r.get('condition') is not None for r in (before,after,obs)):
            conditions.append((obs['condition'],sample['condition']))
            occurrence.append((sample['condition'] in WET, obs['condition'] in WET))
    coverage = {key: sum(r[version].get(key) is not None and r[2].get('rain' if key=='prob' else key) is not None for r in rows)
                for key in ('sun','rain','prob','condition')}
    matrix = defaultdict(Counter)
    for actual, predicted in conditions:
        matrix[actual][predicted] += 1
    return dict(coverage=coverage, sunshine=dict(n=len(solar), MAE_minutes=mean(map(abs,solar)) if solar else None,
                bias_minutes=mean(solar) if solar else None), measurable_rain=contingency(rain),
                wet_condition=contingency(occurrence), Brier=dict(n=len(prob),score=mean(prob) if prob else None),
                conditions=dict(n=len(conditions), accuracy=ratio(sum(a==b for a,b in conditions),len(conditions)),
                                confusion={a:dict(v) for a,v in sorted(matrix.items())}))


def compare(before, after, observations):
    groups = defaultdict(list)
    unmatched_observations = set(observations)
    keys = before.keys() | after.keys()
    without_observations = 0
    for key in sorted(keys):
        obs = observations.get(key[:3])
        if obs is None:
            without_observations += 1
            continue
        unmatched_observations.discard(key[:3])
        start,end,issued,engine = key[1:]
        lead = (start-issued).total_seconds()/3600
        bucket = '0-24h' if lead < 24 else '24-72h' if lead < 72 else '72h+'
        period = 'hourly' if (end-start).total_seconds() <= 3600 else 'daily'
        row = (before.get(key,{}), after.get(key,{}), obs)
        # Never pool hourly and daily scores (minutes, event definitions differ).
        for label in ('all',f'lead={bucket}',f'regime={obs["regime"]}',f'region={obs["region"]}',f'season={obs["season"]}'):
            groups[(engine,period,label)].append(row)
    return {'event_threshold_mm_strictly_greater_than':.1,
            'before_rows':len(before),'after_rows':len(after),'observations':len(observations),
            'unmatched_before_rows':len(before.keys()-after.keys()),'unmatched_after_rows':len(after.keys()-before.keys()),
            'forecast_keys_without_observations':without_observations,'observations_without_forecast':len(unmatched_observations),
            'engines_present':sorted({k[-1] for k in keys}),
            'groups':[dict(engine=engine,period=period,stratum=label,observed_keys=len(rows),
                           before=scores(rows,0),after=scores(rows,1)) for (engine,period,label),rows in sorted(groups.items())]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--before', required=True, type=Path)
    parser.add_argument('--after', required=True, type=Path)
    parser.add_argument('--observations', required=True, type=Path)
    parser.add_argument('--output', type=Path)
    args = parser.parse_args()
    try:
        report = compare(read_csv(args.before,True),read_csv(args.after,True),read_csv(args.observations,False))
    except (ValueError, KeyError) as error:
        parser.error(str(error))
    if not report['groups']:
        parser.error('No forecasts match the observations')
    result = json.dumps(report,indent=2,allow_nan=False)+'\n'
    if args.output:
        args.output.write_text(result,encoding='utf-8')
    else:
        print(result,end='')

if __name__ == '__main__':
    main()
