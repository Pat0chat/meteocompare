"""Offline maintenance contracts and multi-year SQLite simulation using real DAO SQL."""
from contextlib import closing
from pathlib import Path
import re
import sqlite3
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / 'app/src/main/java/com/meteocompare/app'
DAY = 86400000


def source(path):
    return (APP / path).read_text(encoding='utf-8')


def delete_sql(file, table, column, comparison):
    sql = next(s for s in re.findall(r'@Query\("([^"]+)"\)', source('data/local/' + file))
               if re.fullmatch(rf'DELETE FROM {table} WHERE {column} {re.escape(comparison)} :\w+', s))
    return re.sub(r':\w+', '?', sql)


class StorageMaintenanceTest(unittest.TestCase):
    def test_worker_is_offline_and_scheduled_outside_benchmark_startup(self):
        worker = source('data/worker/StorageMaintenanceWorker.kt')
        self.assertIn('ExistingPeriodicWorkPolicy.KEEP', worker)
        self.assertIn('PeriodicWorkRequestBuilder<StorageMaintenanceWorker>(24, TimeUnit.HOURS)', worker)
        self.assertNotIn('setRequiredNetworkType', worker)
        self.assertIn('setRequiresCharging(true).setRequiresDeviceIdle(true)', worker)
        app = source('MeteoCompareApplication.kt')
        self.assertLess(app.index('if (BuildConfig.BUILD_TYPE == "benchmark") return'), app.index('StorageMaintenanceScheduler.schedule('))
        bias = source('data/worker/BiasRefreshWorker.kt')
        self.assertNotIn('deleteOlderThan(', bias)
        self.assertNotIn('purgeOlderThan(', bias)

    def test_strict_roster_and_late_writes(self):
        cities = source('data/repository/CityRepositoryImpl.kt')
        strict = cities.split('internal suspend fun readStorageCities(', 1)[1].split('/**', 1)[0]
        self.assertIn('favoritesDataStore.data.first()', strict)
        self.assertNotIn('getOrDefault', strict)
        self.assertIn('readCurrentStorageCity(context)', strict)
        for path in ('ForecastRepositoryImpl.kt', 'ForecastEvolutionRecorder.kt', 'HistoricalWeatherRepository.kt',
                     'HistoricalEngineRecorder.kt', 'ClimateNormalsRepositoryImpl.kt', 'UvIndexRepositoryImpl.kt',
                     'MarineRepositoryImpl.kt', 'VigilanceRepositoryImpl.kt'):
            self.assertIn('storageWrites.persist(storageTicket)', source('data/repository/' + path), path)
        for path in ('BootstrapBiasHistoryUseCase.kt', 'FetchBiasObservationsUseCase.kt'):
            self.assertIn('storageWrites.persist(storageTicket)', source('domain/usecase/' + path), path)
        maintenance = source('data/storage/StorageMaintenance.kt')
        self.assertIn('database.withTransaction', maintenance)
        self.assertIn('readStorageCities(context, json)', maintenance)
        self.assertIn('ClimateNormalsRepositoryImpl.cacheCityId(it)', maintenance)
        self.assertIn('locationKey', maintenance)
        self.assertIn('isVigilanceDepartmentStillUsed(department, cities)', maintenance)
        self.assertIn('StorageRetention.shouldCompact', maintenance)
        self.assertIn('db.execSQL("VACUUM")', maintenance)

    def test_three_years_of_sqlite_churn(self):
        with closing(sqlite3.connect(':memory:')) as db, db:
            db.executescript('''
                CREATE TABLE forecast_cache(cityId TEXT, modelKey TEXT, fetchedAtEpochMs INTEGER, PRIMARY KEY(cityId, modelKey));
                CREATE TABLE forecast_samples(cityId TEXT, modelKey TEXT, variable TEXT, targetDateEpochDay INTEGER, issuedAtEpochMs INTEGER, PRIMARY KEY(cityId, modelKey, variable, targetDateEpochDay, issuedAtEpochMs));
                CREATE TABLE observation_samples(cityId TEXT, variable TEXT, targetDateEpochDay INTEGER, PRIMARY KEY(cityId, variable, targetDateEpochDay));
                CREATE TABLE forecast_evolution_samples(cityId TEXT, modelKey TEXT, snapshotAtEpochMs INTEGER, PRIMARY KEY(cityId, modelKey, snapshotAtEpochMs));
                CREATE TABLE climate_normals(cityId TEXT, month INTEGER, day INTEGER, PRIMARY KEY(cityId, month, day));
                CREATE INDEX forecast_day ON forecast_samples(targetDateEpochDay);
                CREATE INDEX observation_day ON observation_samples(targetDateEpochDay);
                CREATE INDEX evolution_time ON forecast_evolution_samples(snapshotAtEpochMs);
            ''')
            forecast_age = delete_sql('ForecastCacheDao.kt', 'forecast_cache', 'fetchedAtEpochMs', '<')
            bias_age = delete_sql('BiasSampleDao.kt', 'forecast_samples', 'targetDateEpochDay', '<')
            obs_age = delete_sql('BiasSampleDao.kt', 'observation_samples', 'targetDateEpochDay', '<')
            evo_age = delete_sql('ForecastEvolutionDao.kt', 'forecast_evolution_samples', 'snapshotAtEpochMs', '<')
            tables = {'forecast_cache': 'ForecastCacheDao.kt', 'forecast_samples': 'BiasSampleDao.kt',
                      'observation_samples': 'BiasSampleDao.kt', 'forecast_evolution_samples': 'ForecastEvolutionDao.kt',
                      'climate_normals': 'ClimateNormalDao.kt'}
            orphan_sql = {table: delete_sql(file, table, 'cityId', '=') for table, file in tables.items()}
            start = 20000
            maxima = dict.fromkeys(tables, 0)
            for offset in range(1096):
                day = start + offset
                active = {'stable', f'rotating-{offset // 30}'}
                for city in active:
                    db.executemany('INSERT OR REPLACE INTO forecast_cache VALUES(?,?,?)', [(city, str(model), day * DAY) for model in range(3)])
                    db.executemany('INSERT OR REPLACE INTO forecast_samples VALUES(?,?,?,?,?)',
                                   [(city, str(model), str(variable), day-1, (day-1-lead)*DAY)
                                    for model in range(3) for variable in range(3) for lead in range(1, 8)])
                    db.executemany('INSERT OR REPLACE INTO observation_samples VALUES(?,?,?)', [(city, str(v), day-1) for v in range(3)])
                    db.executemany('INSERT OR REPLACE INTO forecast_evolution_samples VALUES(?,?,?)', [(city, str(m), day*DAY+b*10800000) for m in range(7) for b in range(8)])
                    if offset % 30 == 0:
                        db.execute('INSERT OR IGNORE INTO climate_normals VALUES(?,?,?)', ('era5-v1:' + city, 1, 1))
                for sql, cutoff in ((forecast_age, (day-7)*DAY), (bias_age, day-35), (obs_age, day-35), (evo_age, (day-12)*DAY)):
                    db.execute(sql, (cutoff,))
                for table in tables:
                    keep = {'era5-v1:' + city for city in active} if table == 'climate_normals' else active
                    ids = {row[0] for row in db.execute(f'SELECT DISTINCT cityId FROM {table}')}
                    for orphan in ids - keep:
                        db.execute(orphan_sql[table], (orphan,))
                    self.assertLessEqual({row[0] for row in db.execute(f'SELECT DISTINCT cityId FROM {table}')}, keep)
                    maxima[table] = max(maxima[table], db.execute(f'SELECT COUNT(*) FROM {table}').fetchone()[0])
            self.assertEqual(6, maxima['forecast_cache'])
            self.assertLessEqual(maxima['forecast_samples'], 2*35*3*3*7)
            self.assertLessEqual(maxima['observation_samples'], 2*35*3)
            self.assertLessEqual(maxima['forecast_evolution_samples'], 2*13*7*8)
            self.assertEqual(2, maxima['climate_normals'])

    def test_sqlite_reclaims_pages_after_age_purge_and_vacuum(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / 'weather.db'
            with closing(sqlite3.connect(path)) as db, db:
                db.execute('CREATE TABLE forecast_cache(cityId TEXT, fetchedAtEpochMs INTEGER, payload BLOB)')
                db.executemany('INSERT INTO forecast_cache VALUES(?,?,?)',
                               [('stable', 0, bytes(32768)) for _ in range(500)] + [('stable', 20*DAY, bytes(32768))])
                db.commit()
                initial = path.stat().st_size
                db.execute(delete_sql('ForecastCacheDao.kt', 'forecast_cache', 'fetchedAtEpochMs', '<'), (13*DAY,))
                db.commit()
                self.assertGreater(db.execute('PRAGMA freelist_count').fetchone()[0] * db.execute('PRAGMA page_size').fetchone()[0], 10*1024*1024)
                self.assertEqual(initial, path.stat().st_size)
                db.execute('VACUUM')
                self.assertLess(path.stat().st_size, initial // 10)
                self.assertEqual(1, db.execute('SELECT COUNT(*) FROM forecast_cache').fetchone()[0])


if __name__ == '__main__':
    unittest.main()
