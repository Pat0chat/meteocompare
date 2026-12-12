# Local storage maintenance

The maintenance worker is independent of forecast and calibration network work. It uses unique daily WorkManager work (first run delayed ten minutes), plus coalesced work after favorite removal (15-second delay). Android may defer execution. Benchmark builds do not schedule it. No network constraints or new network calls are introduced.

## Retention and ownership

| Store | Retention / budget |
| --- | --- |
| Operational Room forecasts | 7 days by fetch time |
| Calibration forecast and reference samples | 35 days by UTC target date |
| Local model and engine evolution | 12 days by snapshot time |
| Climate normals | Keep active favorites, even stale; delete orphan IDs (both legacy and ERA5 keys) |
| Historical weather JSON | Last 30 civil days (one-day safety margin if zone unknown), at most 64 logical files / 8 MiB |
| UV | 7 days, 128 keys / conservative 8 MiB |
| Marine | 7 days, 128 keys / conservative 8 MiB |
| Vigilance | 48 hours, 256 keys / conservative 8 MiB |
| Notification deduplication | 4 days |
| Radar HTTP | Existing 64 MiB limit, unchanged |

Cache freshness and retention are distinct. Age and orphan deletion run even offline. The authoritative favorites and current grid preferences are read without the UI empty-on-error fallback. Failure aborts destructive cleanup; maintenance stages can retry independently of network work. Coordinate and department caches are retained when shared by another active city. Unresolved French favorites conservatively retain department data until age eviction. Widgets and persistent notifications resolve their city from the same roster. Current-location grids never retain calibration, evolution, climate, or weather history. The current operational forecast is retained subject to its age.

A process-wide coroutine gate serializes durable writes and roster mutations, not network requests. Generation tickets invalidate responses started before deletion, even after re-adding the same ID. Roster commits and generation updates are indivisible with respect to cancellation. Cleanup checks active ownership before deleting; a re-added city is not purged as an orphan. Shared-cache hard budgets can evict oldest entries even for active cities. No new Room schema or migration.

## Space reclamation

In Debug, `MeteoCompare/Storage` logs database and WAL bytes, SQLite page count/size, free pages and per-table row counts (no location IDs). Free pages are reusable even if the file does not shrink. A unique weekly worker (charging, device idle, screen off) attempts a passive checkpoint and skips when it cannot complete. VACUUM is conditional on at least 10 MiB free pages, at least 30% free pages, and enough free filesystem space for two copies of the database plus 10 MiB. A large WAL (10 MiB) can be checkpointed separately. No compaction at launch or per forecast refresh. These are maintenance policies, not a hard total database byte cap for arbitrarily many active cities. OS scheduling, active readers and insufficient disk space can postpone reclamation.

## Validation

`StorageRetentionTest`, `StorageWriteGateTest`, `StorageMaintenanceRoomTest`, `HistoricalWeatherRepositoryTest` and `scripts/tests/test_storage_maintenance.py` cover retention boundaries, shared budgets, stale writers, cancellation, orphan cleanup, active climate normals, idempotency, three-year SQLite churn and physical page reclamation. Android instrumentation is needed for actual Room, WorkManager, filesystem and WAL behavior.
