"""Markdown formatting of the test bench results."""
from __future__ import annotations

from typing import List

LABELS = {
    'MULTI': 'Multi-consensus (app, default)',
    'SCENARIOS': 'Scenarios (app)',
    'CALIB_REANALYSIS': 'Calibration (app, reanalysis)',
    'ADAPTIVE_REANALYSIS': 'Adaptive (app, reanalysis)',
    'CALIB_OBS': 'Calibration, station-based profiles',
    'ADAPTIVE_OBS': 'Adaptive, station-based profiles',
    'DECAY_OBS': 'Proposed: decaying bias',
    'DECAY_WEIGHTS_OBS': 'Proposed: decaying bias + weights',
    'DECAY_WEIGHTS_OBS_30D': 'Proposed: decaying bias + weights, 30 days (app)',
    'RECALIBRATED_PROBA_CITY': 'Proposed: probability recalibrated per city, 30 d, reanalysis (app)',
    'EMPIRICAL_CALIB_OBS': 'Proposed: empirical range around Calibration, 30 d (app)',
    'SIMPLE_MEDIAN': 'Baseline: plain median',
    'ECMWF_ONLY': 'Baseline: ECMWF IFS alone',
    'BEST_RECENT': 'Baseline: best recent model',
    'RECALIBRATED_PROBA': 'Proposed: recalibrated probability',
    'EMPIRICAL': 'Proposed: empirical range',
}
VARIABLE_TITLES = {
    'tmax': ('Maximum temperature', '°C'),
    'tmin': ('Minimum temperature', '°C'),
    'wind': ('Maximum mean wind', 'km/h'),
}


def _get(results: dict, variable: str, lead: int, method: str) -> dict:
    return results['metrics'].get(f'{variable}|{lead}|{method}', {'n': 0})


def _wins(results: dict, variable: str, lead: int, method: str, baseline: str = 'MULTI') -> str:
    wins = total = 0
    for city in results['config']['cities']:
        a = results['city_metrics'].get(f'{variable}|{lead}|{method}|{city}', {})
        b = results['city_metrics'].get(f'{variable}|{lead}|{baseline}|{city}', {})
        if a.get('n') and b.get('n'):
            total += 1
            wins += a['mae'] < b['mae'] - 1e-12
    return f'{wins}/{total}'


def _methods_present(results: dict, variable: str, lead: int, order) -> List[str]:
    return [m for m in order if _get(results, variable, lead, m).get('n')]


def render(results: dict) -> str:
    config = results['config']
    leads = config['leads']
    lines = [
        '# MeteoCompare engine test bench',
        '',
        f"Period evaluated: {config['start']} → {config['end']} · lead times D+{', D+'.join(map(str, leads))} · "
        f"{len(config['cities'])} stations · models: the app's default selection.",
        '',
        'Ground truth: hourly METARs (Tmax, Tmin, wind) and GHCN-Daily (rain). Error = forecast − observation.',
        '',
        '## The current calibration reference against the stations',
        '',
        '| Variable | Mean gap reanalysis − station | Mean absolute gap | Days |',
        '|---|---:|---:|---:|',
    ]
    for variable, label in (('tmax', 'Tmax (°C)'), ('tmin', 'Tmin (°C)'), ('wind', 'Max wind (km/h)'),
                            ('precip', 'Rain (mm)')):
        gap = results['reference_gap'].get(variable, {})
        if gap.get('n'):
            lines.append(f"| {label} | {gap['bias']:+.2f} | {gap['mae']:.2f} | {gap['n']} |")
    lines.append('')

    order = ['MULTI', 'SCENARIOS', 'CALIB_REANALYSIS', 'ADAPTIVE_REANALYSIS', 'CALIB_OBS', 'ADAPTIVE_OBS',
             'DECAY_OBS', 'DECAY_WEIGHTS_OBS', 'DECAY_WEIGHTS_OBS_30D', 'SIMPLE_MEDIAN', 'ECMWF_ONLY', 'BEST_RECENT']
    for variable, (title, unit) in VARIABLE_TITLES.items():
        lines += [f'## {title} — mean absolute error ({unit})', '',
                  'In parentheses: relative gap to Multi-consensus (negative = better).', '',
                  '| Method | ' + ' | '.join(f'D+{l}' for l in leads) + ' | Cities won D+1 | Bias D+1 |',
                  '|---|' + '---:|' * len(leads) + '---:|---:|']
        for method in order:
            cells = []
            for lead in leads:
                metric = _get(results, variable, lead, method)
                base = _get(results, variable, lead, 'MULTI')
                if not metric.get('n'):
                    cells.append('—')
                    continue
                delta = (metric['mae'] / base['mae'] - 1) * 100 if base.get('n') else 0.0
                cells.append(f"{metric['mae']:.2f}" + ('' if method == 'MULTI' else f' ({delta:+.0f} %)'))
            first = _get(results, variable, leads[0], method)
            wins = '—' if method == 'MULTI' else _wins(results, variable, leads[0], method)
            bias = f"{first['bias']:+.2f}" if first.get('n') else '—'
            lines.append(f'| {LABELS[method]} | ' + ' | '.join(cells) + f' | {wins} | {bias} |')
        lines.append('')

    lines += ['## Rain', '', '### Rain probability — Brier score (lower = better)', '',
              '| Method | ' + ' | '.join(f'D+{l}' for l in leads) + ' |', '|---|' + '---:|' * len(leads)]
    for method in ('MULTI', 'CALIB_REANALYSIS', 'ADAPTIVE_REANALYSIS', 'CALIB_OBS', 'ADAPTIVE_OBS', 'RECALIBRATED_PROBA',
                   'RECALIBRATED_PROBA_CITY'):
        cells = []
        for lead in leads:
            metric = _get(results, 'precip_brier', lead, method)
            cells.append(f"{metric['rmse'] ** 2:.3f}" if metric.get('n') else '—')
        lines.append(f'| {LABELS[method]} | ' + ' | '.join(cells) + ' |')
    lines += ['', '### Displayed amount — mean absolute error (mm)', '',
              '| Method | ' + ' | '.join(f'D+{l}' for l in leads) + ' |', '|---|' + '---:|' * len(leads)]
    for method in ('MULTI', 'CALIB_REANALYSIS', 'CALIB_OBS'):
        cells = []
        for lead in leads:
            metric = _get(results, 'precip_mm', lead, method)
            cells.append(f"{metric['mae']:.2f}" if metric.get('n') else '—')
        lines.append(f'| {LABELS[method]} | ' + ' | '.join(cells) + ' |')
    shifts = {c: s for c, s in config.get('precip_shift_days', {}).items() if s is not None}
    if shifts:
        shifted = sorted(c for c, s in shifts.items() if s)
        lines += ['', f"GHCN window shifted by one day for: {', '.join(shifted) if shifted else 'no station'}."]
    lines.append('')

    lines += ['## Ranges: share of observations inside', '',
              'The app\'s range has no declared confidence level; the empirical range targets 80 %.', '',
              '| Variable | Range | ' + ' | '.join(f'D+{l}' for l in leads) + ' | Mean width D+1 |',
              '|---|---|' + '---:|' * len(leads) + '---:|']
    for variable, (title, unit) in VARIABLE_TITLES.items():
        for kind in ('MULTI', 'CALIB_REANALYSIS', 'EMPIRICAL', 'EMPIRICAL_CALIB_OBS'):
            cells = []
            for lead in leads:
                stat = results['intervals'].get(f'{variable}|{lead}|{kind}', {})
                cells.append(f"{stat['coverage'] * 100:.0f} %" if stat.get('n') else '—')
            first = results['intervals'].get(f'{variable}|{leads[0]}|{kind}', {})
            width = f"{first['mean_width']:.1f} {unit}" if first.get('n') else '—'
            lines.append(f'| {title} | {LABELS.get(kind, kind)} | ' + ' | '.join(cells) + f' | {width} |')
    lines.append('')
    return '\n'.join(lines)
