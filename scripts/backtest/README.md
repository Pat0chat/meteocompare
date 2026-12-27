# Forecast engine test bench

This folder replays, day by day, what MeteoCompare would have displayed in
about twenty cities, then compares it with what the weather stations actually
measured. It serves two purposes:

1. **measure the current engines** (Multi-consensus, Calibration, Scenarios,
   Adaptive) against real observations, not against a reanalysis;
2. **evaluate improvements before porting them to Kotlin** (decaying bias,
   reliability weights, calibrated ranges, recalibrated rain probability,
   calibration on stations).

Nothing here is shipped in the application.

## First results (May–September 2026, 20 stations)

Full report: [`results/2026-05-to-2026-09.md`](results/2026-05-to-2026-09.md).
Mean absolute error at D+1, relative gap to Multi-consensus in parentheses:

| Method | Tmax | Tmin | Max wind | Rain (Brier) |
|---|---:|---:|---:|---:|
| Multi-consensus (app default) | 0.97 °C | 1.28 °C | 8.1 km/h | 0.111 |
| Current Calibration (reanalysis) | 1.05 (+9 %) | 1.28 (not calibrated) | 8.2 (+2 %) | 0.104 |
| Current Adaptive (reanalysis) | 1.05 (+8 %) | 1.29 (+1 %) | 8.2 (+2 %) | 0.104 |
| Scenarios | 1.01 (+4 %) | 1.29 (+1 %) | 8.2 (+1 %) | — |
| Calibration on stations | 0.79 (−19 %) | 1.01 (−21 %) | 3.6 (−56 %) | 0.089 |
| Decaying bias + weights, on stations | 0.78 (−20 %) | 0.98 (−23 %) | 3.6 (−56 %) | — |
| Recalibrated rain probability | — | — | — | 0.071 (−36 %) |

What these figures say:

1. **The current calibration degrades Tmax at D+1** (+9 %) and helps only a
   little at D+5–D+7. The cause is the reference: against the stations, the
   reanalysis is 0.5 °C too cold in Tmax and underestimates max wind by
   8 km/h. Correcting the models towards it adds that bias.
2. **Calibrating on station observations** beats Multi-consensus in 20 cities
   out of 20 in Tmax and 18 out of 20 in Tmin (−19 % and −21 % error), and
   the bias drops to almost zero. On wind, the −56 % gain comes mostly from
   the exposure of airport anemometers (see the limitations).
3. **The estimation method matters little next to the reference**: decaying
   bias and reliability weights gain only one to two more points than the
   30-day mean, but without a 14-day threshold.
4. **The Adaptive engine dilutes the calibration**: even with station-based
   profiles, it gains only 7 % in Tmax, against 19 % for Calibration.
5. **The Scenarios engine improves no daily variable**: it is worse than
   Multi-consensus in 18 cities out of 20 in Tmax.
6. **The rain probability is poorly calibrated**: converting it into an
   observed frequency per bin cuts the Brier score by 36 %.
7. **The app's ranges are too narrow and get more so as the lead time
   grows**: 74 % of observed Tmax fall inside at D+1, 56 % at D+7, and only
   23 % for wind. The empirical range holds 73–75 % at every lead time.

### What the app can reproduce

The app keeps only 30 days of history per city and observes rain on the
reanalysis. Replayed under these conditions, the variants give:

- **Tmax calibrated on stations**: now done by the app, with the same daily
  definition (`FetchBiasObservationsUseCase`,
  `MetarDailyMaxTemperature`). Wind and rain stay on the reanalysis.
- **Decaying bias + weights, over 30 days**: Tmax 0.78 / 1.02 / 1.40 / 1.92 °C
  at D+1 / D+3 / D+5 / D+7, against 0.79 / 1.02 / 1.39 / 1.88 for the current
  Calibration on stations. No gain: the app's calibration stays as it is.
- **Rain probability recalibrated per city** (30 days, rain from the
  reanalysis): Brier 0.114 at D+1, worse than Multi-consensus (0.111). The
  36 % gain came from the history of the whole panel and from GHCN rain;
  the recalibration is not ported.
- **Empirical range around Calibration, over 30 days**: 73, 72, 71 and 72 %
  of observed Tmax fall inside from D+1 to D+7, for a width of 2.3 °C,
  against 74 % at D+1 and 56 % at D+7 for the current range (3.0 °C). It is
  the only one of these three variants that brings a gain.

## Running

```bash
# First run: downloads the data (≈ 20 min, cached in build/backtest-cache)
python3 -m scripts.backtest.run

# Later runs, without network
python3 -m scripts.backtest.run --offline

# Subset, other period or other lead times
python3 -m scripts.backtest.run --stations LFPO,LFLL --start 2026-06-01 --end 2026-08-31 --leads 1,2,3
```

The report is written to `build/backtest/report.md`, the raw figures to
`build/backtest/results.json`.

### With your own station

Many places have no airport nearby, and METARs outside the United States do
not report rain. A personal station (Weather Underground, CWOP, any logger)
can be the ground truth instead. Export its daily values to a CSV:

```csv
date,tmax,tmin,wind,precip
2026-07-01,31.2,24.0,18,12.5
2026-07-02,30.1,23.6,,0
```

`date` is the local calendar day; `tmax` and `tmin` are in °C, `wind` is the
day's maximum in km/h, `precip` in mm. Any column may be absent and an empty
cell is a missing value. Then describe the station in a panel file next to
the CSV and pass it to the bench:

```json
[{"icao": "IELNID1", "name": "El Nido", "timezone": "Asia/Manila",
  "lat": 11.18, "lon": 119.39, "observations_csv": "elnido_daily.csv"}]
```

```bash
python3 -m scripts.backtest.run --panel my_panel.json --start 2026-06-01 --end 2026-11-30
```

`icao` is only a label here. Forecasts and the reanalysis are read at
`lat`/`lon`, so give the station's own position. A station's daily maximum
comes from continuous sampling, slightly above the maximum of hourly values
used on the forecast side: read small Tmax differences with that in mind.

## What is measured, and how

| Step | Source | Detail |
|---|---|---|
| Past forecasts | Open-Meteo Previous Runs | Same requests and same daily aggregation as the app (`BootstrapBiasHistoryUseCase`): local calendar day, all hours present. The app's default model selection. |
| The app's current reference | Open-Meteo Archive | Reanalysis used today for the calibration profiles. |
| Ground truth: Tmax, Tmin, wind | METAR (IEM archive) | One report per hour (the closest to the top of the hour), local calendar day, at least 20 hours. Same definition as on the forecast side: maximum or minimum of hourly values. |
| Ground truth: rain | NOAA GHCN-Daily | METARs outside the United States do not report rain. The GHCN total often covers 06:00–06:00 UTC: the one-day shift that fits best is chosen per station and stated in the report. |

Each point of the panel is placed **on the airport**: this measures forecast
quality, without mixing in the gap between a city centre and its station.

**No information leak.** For a D+L forecast of date D, issued on day D − L,
the calibration profiles use only the target dates in
[D − L − 30 d, D − L), exactly like `BiasSampleDao`. The proposed variants
follow the same rule.

## Fidelity to the app code

`engines.py` and `reliability.py` are line-by-line ports of
`ForecastConsensus.kt`, `ForecastEngineV3.kt` and `ModelReliability.kt`
(including the `roundToInt` rounding and the naive addition of `sumOf`).
Two safeguards run in CI:

- `scripts/tests/test_backtest_engines.py` compares the catalogue, the
  lineages and the constants of the port with the Kotlin code;
- `ForecastEngineV3ParityTest` replays 720 cases generated by
  `python3 -m scripts.backtest.parity` with the Kotlin engine and requires
  the same results to within 10⁻⁹.

Any change to a Kotlin engine must therefore come with the same change in
the port, followed by `python3 -m scripts.backtest.parity`.

## Files

| File | Role |
|---|---|
| `catalogue.py` | Models, API keys, lineages, default selection |
| `engines.py` | Faithful port of the four engines and of the rain engine |
| `reliability.py` | Port of the reliability score and of the calibration profiles |
| `variants.py` | Candidate improvements (never used by the app) |
| `sources.py` | Downloads with an on-disk cache |
| `dataset.py` | Daily aggregation of forecasts and observations |
| `panel.py`, `panel.json` | Panel stations (METAR + GHCN) |
| `run.py`, `report.py` | Evaluation and report |
| `parity.py` | Python ↔ Kotlin parity corpus |

## Known limitations

- A single season evaluated by default (May–September 2026), 20 stations.
  GHCN-Daily publishes several weeks late, which bounds the end of the
  period.
- METARs from many countries give the temperature to the nearest degree.
- Airport wind is measured in open terrain, at 10 m: it is often stronger
  than in town. Calibrating on these stations brings the forecast closer to
  the "standard" wind, not to the wind felt in a sheltered street.
- GHCN rain is not accumulated over the same window as the calendar day.
  Comparisons between methods remain fair, because they share this flaw,
  but the absolute values are noisy.
- The test bench assumes the reanalysis is available the next day. In the
  app, it arrives a few days late, which delays the calibration a little.
