#!/usr/bin/env python3
"""Opt-in ERA5 reference acquisition, never run in ordinary unit tests.

Download immutable 2016–2025 inputs, then calculate expected means independently
with Decimal. Offline --check validates hashes and recomputes all expected files.
No synthetic values are substituted if a request fails.
"""
import argparse
import collections
import datetime as dt
import decimal
import hashlib
import json
from pathlib import Path
import tempfile
import time
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1] / 'app/src/test/resources/era5_reference'
START, END = dt.date(2016, 1, 1), dt.date(2025, 12, 31)
SOURCE = 'Open-Meteo Historical Weather API / ERA5 (Copernicus C3S/ECMWF)'
# A ten-year request can count as hundreds of calls. Space requests for the
# published free API minute/hour quotas (https://open-meteo.com/en/pricing).
DOWNLOAD_INTERVAL_SECONDS = 240
CITIES = {
    'paris': (48.86, 2.35), 'el-nido': (11.20, 119.41), 'bangkok': (13.75, 100.50),
    'tromso': (69.65, 18.96), 'phoenix': (33.45, -112.07), 'sydney': (-33.87, 151.21),
    'tokyo': (35.68, 139.69), 'mumbai': (19.08, 72.88), 'zurich': (47.38, 8.54),
    'prague': (50.08, 14.44), 'auckland': (-36.85, 174.76), 'honolulu': (21.31, -157.86),
    'cayenne': (4.94, -52.33), 'yakutsk': (62.03, 129.73), 'oymyakon': (63.46, 142.77),
    'kuwait': (29.38, 47.99), 'la-paz': (-16.50, -68.15), 'lhasa': (29.65, 91.12),
    'singapore': (1.35, 103.82), 'cape-town': (-33.92, 18.42), 'dakar': (14.72, -17.47),
    'kathmandu': (27.72, 85.32), 'kiritimati': (1.87, -157.43), 'lord-howe': (-31.55, 159.08),
    'st-johns': (47.56, -52.71),
}


def url(coords):
    return 'https://archive-api.open-meteo.com/v1/archive?' + urllib.parse.urlencode({
        'latitude': coords[0], 'longitude': coords[1], 'start_date': str(START), 'end_date': str(END),
        'daily': 'temperature_2m_max,temperature_2m_min', 'timezone': 'auto', 'models': 'era5',
        'temperature_unit': 'celsius',
    })


def digest(data):
    return hashlib.sha256(data).hexdigest()


def derive(raw):
    data = json.loads(raw, parse_float=decimal.Decimal)
    if data.get('error') or not data.get('timezone'):
        raise ValueError('Missing timezone or archive error')
    daily = data['daily']
    if any(data['daily_units'].get(k) != '°C' for k in ('temperature_2m_max', 'temperature_2m_min')):
        raise ValueError('Unexpected temperature units')
    dates = daily['time']
    highs, lows = daily['temperature_2m_max'], daily['temperature_2m_min']
    expected_dates = [str(START + dt.timedelta(days=i)) for i in range((END - START).days + 1)]
    if dates != expected_dates or len(highs) != len(dates) or len(lows) != len(dates):
        raise ValueError('Incomplete, duplicated or unordered calendar')
    rows = ['date\tmax_c\tmin_c']
    buckets = collections.defaultdict(list)
    for date, high, low in zip(dates, highs, lows):
        rows.append(f'{date}\t{"" if high is None else high}\t{"" if low is None else low}')
        if high is None or low is None:
            continue
        high, low = decimal.Decimal(high), decimal.Decimal(low)
        if high.is_finite() and low.is_finite() and -100 <= low <= high <= 70:
            buckets[date[5:]].append((high, low))
    paired = sum(map(len, buckets.values()))
    if paired * 100 < len(dates) * 95:
        raise ValueError('Less than 95% valid temperature pairs')
    means = ['month_day\tmax_c\tmin_c\tcount']
    with decimal.localcontext() as ctx:
        ctx.prec = 40
        for key, pairs in sorted(buckets.items()):
            count = len(pairs)
            means.append(f'{key}\t{sum(p[0] for p in pairs) / count}\t{sum(p[1] for p in pairs) / count}\t{count}')
    return ('\n'.join(rows) + '\n').encode(), ('\n'.join(means) + '\n').encode(), data['timezone']


def process(download):
    if download and ROOT.exists():
        raise SystemExit(f'Refusing to overwrite frozen corpus: {ROOT}')
    if not download and not (ROOT / 'manifest.json').is_file():
        raise SystemExit('ERA5 corpus absent: run --download on a network-enabled machine first.')
    manifest = None if download else json.loads((ROOT / 'manifest.json').read_text(encoding='utf-8'))
    entries = {}
    with tempfile.TemporaryDirectory(dir=ROOT.parent) as tmp:
        target = Path(tmp) / 'era5_reference'
        target.mkdir()
        for index, (name, coords) in enumerate(CITIES.items()):
            request_url = url(coords)
            if download:
                if index:
                    time.sleep(DOWNLOAD_INTERVAL_SECONDS)
                print(f'Downloading ERA5 location {index + 1}/{len(CITIES)}: {name}', flush=True)
                request = urllib.request.Request(request_url, headers={'User-Agent': 'MeteoCompare-ERA5-regression-fixtures/1'})
                with urllib.request.urlopen(request, timeout=90) as r:
                    raw = r.read()
            else:
                raw = (ROOT / f'{name}.json').read_bytes()
            daily, normals, zone = derive(raw)
            files = {f'{name}.json': raw, f'{name}.daily.tsv': daily, f'{name}.normals.tsv': normals}
            entry = {'url': request_url, 'timezone': zone, 'sha256': {k: digest(v) for k, v in files.items()}}
            entries[name] = entry
            if download:
                for filename, content in files.items():
                    (target / filename).write_bytes(content)
            else:
                for filename, content in files.items():
                    if (ROOT / filename).read_bytes() != content:
                        raise ValueError(f'Fixture mismatch: {filename}')
        if download:
            metadata = {'source': SOURCE,
                        'start_date': str(START), 'end_date': str(END),
                        'retrieved_at_utc': dt.datetime.now(dt.timezone.utc).isoformat(), 'cities': entries}
            (target / 'manifest.json').write_text(json.dumps(metadata, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
            target.rename(ROOT)
        elif (manifest['cities'] != entries or manifest['start_date'] != str(START)
              or manifest['end_date'] != str(END) or manifest.get('source') != SOURCE):
            raise ValueError('Manifest mismatch')
    print(f'ERA5: {len(entries)} locations, fixed 2016–2025 inputs verified')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('--download', action='store_true')
    group.add_argument('--check', action='store_true')
    process(parser.parse_args().download)
