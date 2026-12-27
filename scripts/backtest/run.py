"""Test bench for the MeteoCompare forecast engines.

Replays, day by day and without looking at the future, what the app would
have displayed for each city of the panel, then compares it with the station
observations.

    python3 -m scripts.backtest.run --start 2026-05-01 --end 2026-09-30

The first run downloads the data (cached in build/backtest-cache); later
runs work offline with --offline.
"""
from __future__ import annotations

import argparse
import json
import math
from collections import defaultdict
from datetime import date, timedelta
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from . import engines, variants
from .catalogue import DEFAULT_SELECTION
from .dataset import CityData, load_city
from .panel import load_panel
from .reliability import Sample, build_profile, window_samples
from .sources import Fetcher, SourceError

WARMUP_DAYS = 37
CONTINUOUS = {
    # variable: (app bias variable, tight, wide, minimum, calibrated by the app)
    'tmax': ('TEMPERATURE', 0.5, 3.0, None, True),
    'tmin': ('TEMPERATURE', 0.5, 3.0, None, False),
    'wind': ('WIND_SPEED', 2.0, 12.0, 0.0, True),
}
METHODS = (
    'MULTI', 'SCENARIOS', 'CALIB_REANALYSIS', 'ADAPTIVE_REANALYSIS',
    'CALIB_OBS', 'ADAPTIVE_OBS', 'DECAY_OBS', 'DECAY_WEIGHTS_OBS',
    'DECAY_WEIGHTS_OBS_30D', 'SIMPLE_MEDIAN', 'ECMWF_ONLY', 'BEST_RECENT',
)
PRECIP_METHODS = ('MULTI', 'CALIB_REANALYSIS', 'ADAPTIVE_REANALYSIS', 'CALIB_OBS', 'ADAPTIVE_OBS',
                  'RECALIBRATED_PROBA', 'RECALIBRATED_PROBA_CITY')
INTERVALS = ('MULTI', 'CALIB_REANALYSIS', 'EMPIRICAL', 'EMPIRICAL_CALIB_OBS')
# The app keeps only 30 days of history per city (purged at 35 days).
APP_WINDOW_DAYS = 30


class Metric:
    __slots__ = ('n', 'abs', 'sum', 'sq')

    def __init__(self):
        self.n = 0
        self.abs = 0.0
        self.sum = 0.0
        self.sq = 0.0

    def add(self, error: float) -> None:
        self.n += 1
        self.abs += abs(error)
        self.sum += error
        self.sq += error * error

    def as_dict(self) -> dict:
        if not self.n:
            return {'n': 0}
        return {'n': self.n, 'mae': self.abs / self.n, 'bias': self.sum / self.n,
                'rmse': math.sqrt(self.sq / self.n)}


def _profiles(history: Dict[str, Dict[date, Sample]], variable: str, lead: int,
              issue: date) -> Dict[str, engines.CalibrationProfile]:
    out = {}
    for model, samples in history.items():
        profile = build_profile(variable, lead, window_samples(samples, issue))
        if profile is not None:
            out[model] = profile
    return out


def _histories(city: CityData, lead: int, variable: str, reference: Dict[date, float]):
    out: Dict[str, Dict[date, Sample]] = {}
    for model, series in city.forecasts.get(lead, {}).items():
        out[model] = {d: Sample(d, f, reference[d]) for d, f in series.get(variable, {}).items() if d in reference}
    return out


def evaluate(cities: List[CityData], leads, eval_start: date, eval_end: date) -> dict:
    metrics = defaultdict(Metric)              # (var, lead, method)
    city_metrics = defaultdict(Metric)         # (var, lead, method, icao)
    interval_stats = defaultdict(lambda: [0, 0, 0.0])  # (var, lead, kind) -> n, inside, width
    precip_records = []
    reference_gap = defaultdict(Metric)        # var -> reanalysis − observation
    days = [eval_start + timedelta(days=i) for i in range((eval_end - eval_start).days + 1)]

    for city in cities:
        for variable in ('tmax', 'tmin', 'wind', 'precip'):
            for day in days:
                rea = city.reanalysis.get(variable, {}).get(day)
                obs = city.observed.get(variable, {}).get(day)
                if rea is not None and obs is not None:
                    reference_gap[variable].add(rea - obs)

        for lead in leads:
            by_model = city.forecasts.get(lead, {})
            for variable, (bias_variable, tight, wide, minimum, app_calibrates) in CONTINUOUS.items():
                observed = city.observed.get(variable, {})
                hist_rea = _histories(city, lead, variable, city.reanalysis.get(variable, {}))
                hist_obs = _histories(city, lead, variable, observed)
                decay = {m: variants.DecaySeries([(d, s.forecast - s.observation) for d, s in h.items()])
                         for m, h in hist_obs.items()}
                past_errors: List[Tuple[date, float]] = []
                past_calib_errors: List[Tuple[date, float]] = []
                errors_obs = {m: sorted((d, s.forecast - s.observation) for d, s in h.items())
                              for m, h in hist_obs.items()}
                for day in days:
                    truth = observed.get(day)
                    entries = [engines.Entry(m, s[variable][day]) for m, s in by_model.items()
                               if day in s.get(variable, {})]
                    if truth is None or not entries:
                        continue
                    issue = day - timedelta(days=lead)
                    options = engines.ContinuousOptions(tight=tight, wide=wide, min=minimum)
                    prof_rea = _profiles(hist_rea, bias_variable, lead, issue) if app_calibrates else {}
                    prof_obs = _profiles(hist_obs, bias_variable, lead, issue)
                    results = {
                        'MULTI': engines.continuous(entries, options),
                        'SCENARIOS': engines.continuous(entries, engines.ContinuousOptions(
                            engine=engines.SCENARIOS, tight=tight, wide=wide, min=minimum)),
                        'CALIB_REANALYSIS': engines.continuous(entries, engines.ContinuousOptions(
                            engine=engines.CALIBRATION, calibration=prof_rea, tight=tight, wide=wide, min=minimum)),
                        'ADAPTIVE_REANALYSIS': engines.continuous(entries, engines.ContinuousOptions(
                            engine=engines.ADAPTIVE, calibration=prof_rea, tight=tight, wide=wide, min=minimum)),
                        'CALIB_OBS': engines.continuous(entries, engines.ContinuousOptions(
                            engine=engines.CALIBRATION, calibration=prof_obs, tight=tight, wide=wide, min=minimum)),
                        'ADAPTIVE_OBS': engines.continuous(entries, engines.ContinuousOptions(
                            engine=engines.ADAPTIVE, calibration=prof_obs, tight=tight, wide=wide, min=minimum)),
                    }
                    centrals = {name: result.central for name, result in results.items()}
                    states = {e.model: decay[e.model].as_of(issue) if e.model in decay else None
                              for e in entries}
                    centrals['DECAY_OBS'] = variants.decayed_consensus(
                        entries, states, tight, wide, skill_weights=False, minimum=minimum)
                    centrals['DECAY_WEIGHTS_OBS'] = variants.decayed_consensus(
                        entries, states, tight, wide, skill_weights=True, minimum=minimum)
                    # Same variant, with only the 30 days the app keeps.
                    since = issue - timedelta(days=APP_WINDOW_DAYS)
                    states_30 = {}
                    for entry in entries:
                        window = [(d, e) for d, e in errors_obs.get(entry.model, []) if since <= d < issue]
                        states_30[entry.model] = variants.DecaySeries(window).as_of(issue) if window else None
                    centrals['DECAY_WEIGHTS_OBS_30D'] = variants.decayed_consensus(
                        entries, states_30, tight, wide, skill_weights=True, minimum=minimum)
                    values = sorted(e.value for e in entries)
                    middle = len(values) // 2
                    centrals['SIMPLE_MEDIAN'] = (values[middle] if len(values) % 2
                                                  else (values[middle - 1] + values[middle]) / 2)
                    ecmwf = by_model.get('ECMWF', {}).get(variable, {}).get(day)
                    centrals['ECMWF_ONLY'] = ecmwf
                    centrals['BEST_RECENT'] = _best_recent(entries, hist_obs, issue) or centrals['MULTI']

                    for name, central in centrals.items():
                        if central is None:
                            continue
                        metrics[(variable, lead, name)].add(central - truth)
                        city_metrics[(variable, lead, name, city.icao)].add(central - truth)

                    # Ranges: the app's own and the proposed empirical range.
                    for kind, interval in (('MULTI', results['MULTI'].interval),
                                           ('CALIB_REANALYSIS', results['CALIB_REANALYSIS'].interval)):
                        _record_interval(interval_stats, (variable, lead, kind), interval.low, interval.high, truth)
                    best = centrals['DECAY_WEIGHTS_OBS']
                    window = [e for d, e in past_errors if issue - timedelta(days=30) <= d < issue]
                    empirical = variants.empirical_interval(best, window) if best is not None else None
                    if empirical:
                        _record_interval(interval_stats, (variable, lead, 'EMPIRICAL'), empirical[0],
                                         empirical[1], truth)
                    if best is not None:
                        past_errors.append((day, truth - best))
                    # Empirical range around the Calibration central value (what the app computes).
                    calib = centrals['CALIB_OBS']
                    window = [e for d, e in past_calib_errors if issue - timedelta(days=APP_WINDOW_DAYS) <= d < issue]
                    empirical = variants.empirical_interval(calib, window) if calib is not None else None
                    if empirical:
                        _record_interval(interval_stats, (variable, lead, 'EMPIRICAL_CALIB_OBS'), empirical[0],
                                         empirical[1], truth)
                    if calib is not None:
                        past_calib_errors.append((day, truth - calib))

            _precipitation(city, lead, days, metrics, city_metrics, precip_records)

    _recalibrate_precipitation(precip_records, metrics, city_metrics)
    return {
        'metrics': {f'{v}|{l}|{m}': x.as_dict() for (v, l, m), x in metrics.items()},
        'city_metrics': {f'{v}|{l}|{m}|{c}': x.as_dict() for (v, l, m, c), x in city_metrics.items()},
        'intervals': {f'{v}|{l}|{k}': {'n': s[0], 'coverage': s[1] / s[0] if s[0] else None,
                                       'mean_width': s[2] / s[0] if s[0] else None}
                      for (v, l, k), s in interval_stats.items()},
        'reference_gap': {v: m.as_dict() for v, m in reference_gap.items()},
    }


def _record_interval(stats, key, low, high, truth) -> None:
    if low is None or high is None:
        return
    entry = stats[key]
    entry[0] += 1
    entry[1] += low <= truth <= high
    entry[2] += high - low


def _best_recent(entries, history, issue) -> Optional[float]:
    best_value, best_mae = None, math.inf
    for entry in entries:
        samples = window_samples(history.get(entry.model, {}), issue)
        if len(samples) < 14:
            continue
        mae = sum(abs(s.forecast - s.observation) for s in samples) / len(samples)
        if mae < best_mae:
            best_value, best_mae = entry.value, mae
    return best_value


def _precipitation(city: CityData, lead: int, days, metrics, city_metrics, records) -> None:
    observed = city.observed.get('precip', {})
    if not observed:
        return
    by_model = city.forecasts.get(lead, {})
    hist_rea = _histories(city, lead, 'precip', city.reanalysis.get('precip', {}))
    hist_obs = _histories(city, lead, 'precip', observed)
    for day in days:
        truth = observed.get(day)
        rows = [engines.PrecipitationRow(m, s['precip'][day]) for m, s in by_model.items()
                if day in s.get('precip', {})]
        if truth is None or not rows:
            continue
        issue = day - timedelta(days=lead)
        wet = truth > 0.1
        profiles = {'REANALYSIS': _profiles(hist_rea, 'PRECIPITATION', lead, issue),
                    'OBS': _profiles(hist_obs, 'PRECIPITATION', lead, issue)}
        results = {
            'MULTI': engines.precipitation(rows, engines.MULTI_CONSENSUS),
            'CALIB_REANALYSIS': engines.precipitation(rows, engines.CALIBRATION, calibration=profiles['REANALYSIS']),
            'ADAPTIVE_REANALYSIS': engines.precipitation(rows, engines.ADAPTIVE, calibration=profiles['REANALYSIS']),
            'CALIB_OBS': engines.precipitation(rows, engines.CALIBRATION, calibration=profiles['OBS']),
            'ADAPTIVE_OBS': engines.precipitation(rows, engines.ADAPTIVE, calibration=profiles['OBS']),
        }
        for name, result in results.items():
            _record_precip(metrics, city_metrics, city.icao, lead, name, result.probability_percent,
                           result.central_amount_mm, truth, wet)
        multi = results['MULTI']
        if multi.probability_percent is not None:
            reanalysis = city.reanalysis.get('precip', {}).get(day)
            records.append({'city': city.icao, 'lead': lead, 'day': day, 'issue': issue,
                            'p': multi.probability_percent / 100.0, 'wet': wet,
                            'wet_reanalysis': None if reanalysis is None else reanalysis > 0.1,
                            'amount': multi.central_amount_mm, 'truth': truth})


def _record_precip(metrics, city_metrics, icao, lead, name, probability, amount, truth, wet) -> None:
    if probability is not None:
        p = probability / 100.0
        metrics[('precip_brier', lead, name)].add((p - wet) ** 2)
        city_metrics[('precip_brier', lead, name, icao)].add((p - wet) ** 2)
    if amount is not None:
        metrics[('precip_mm', lead, name)].add(amount - truth)
        city_metrics[('precip_mm', lead, name, icao)].add(amount - truth)


def _recalibrate_precipitation(records, metrics, city_metrics, window_days: int = 45) -> None:
    by_lead = defaultdict(list)
    for record in records:
        by_lead[record['lead']].append(record)
    for lead, items in by_lead.items():
        items.sort(key=lambda r: r['day'])
        for record in items:
            start = record['issue'] - timedelta(days=window_days)
            history = [(r['p'], r['wet']) for r in items if start <= r['day'] < record['issue']]
            p = variants.recalibrated_probability(record['p'], history)
            metrics[('precip_brier', lead, 'RECALIBRATED_PROBA')].add((p - record['wet']) ** 2)
            city_metrics[('precip_brier', lead, 'RECALIBRATED_PROBA', record['city'])].add((p - record['wet']) ** 2)
            # What the app can do: its own city, its last 30 days, rain from the reanalysis.
            since = record['issue'] - timedelta(days=APP_WINDOW_DAYS)
            local = [(r['p'], r['wet_reanalysis']) for r in items
                     if r['city'] == record['city'] and since <= r['day'] < record['issue']
                     and r['wet_reanalysis'] is not None]
            p_city = variants.recalibrated_probability(record['p'], local)
            metrics[('precip_brier', lead, 'RECALIBRATED_PROBA_CITY')].add((p_city - record['wet']) ** 2)
            city_metrics[('precip_brier', lead, 'RECALIBRATED_PROBA_CITY', record['city'])].add(
                (p_city - record['wet']) ** 2)
            if record['amount'] is not None:
                metrics[('precip_mm', lead, 'RECALIBRATED_PROBA')].add(record['amount'] - record['truth'])


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--start', type=date.fromisoformat, default=date(2026, 5, 1))
    parser.add_argument('--end', type=date.fromisoformat, default=date(2026, 9, 30))
    parser.add_argument('--leads', default='1,3,5,7')
    parser.add_argument('--stations', default='', help='Comma-separated ICAO list (default: the whole panel)')
    parser.add_argument('--panel', default=None,
                        help='Panel JSON to use instead of panel.json, for example with a personal station')
    parser.add_argument('--cache-dir', default='build/backtest-cache')
    parser.add_argument('--offline', action='store_true', help='Use the cache only')
    parser.add_argument('--json', default='build/backtest/results.json')
    parser.add_argument('--report', default='build/backtest/report.md')
    args = parser.parse_args()

    leads = tuple(int(x) for x in args.leads.split(','))
    wanted = {s.strip().upper() for s in args.stations.split(',') if s.strip()}
    fetcher = Fetcher(Path(args.cache_dir), offline=args.offline)
    cities = []
    for station in (load_panel(Path(args.panel)) if args.panel else load_panel()):
        if wanted and station['icao'] not in wanted:
            continue
        try:
            cities.append(load_city(fetcher, station, DEFAULT_SELECTION, leads,
                                    args.start - timedelta(days=WARMUP_DAYS), args.end))
        except SourceError as error:
            print(f"{station['icao']} skipped: {error}")
    results = evaluate(cities, leads, args.start, args.end)
    results['config'] = {'start': args.start.isoformat(), 'end': args.end.isoformat(), 'leads': leads,
                         'models': DEFAULT_SELECTION, 'cities': [c.icao for c in cities],
                         'precip_shift_days': {c.icao: c.precip_shift_days for c in cities}}
    Path(args.json).parent.mkdir(parents=True, exist_ok=True)
    Path(args.json).write_text(json.dumps(results, indent=1, default=str), encoding='utf-8')
    from .report import render
    report = render(results)
    Path(args.report).parent.mkdir(parents=True, exist_ok=True)
    Path(args.report).write_text(report, encoding='utf-8')
    print(report)


if __name__ == '__main__':
    main()
