"""Guard the lifecycle, permissions and localization of the opt-in notification."""
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/com/meteocompare/app'
NOTIF = JAVA / 'notification'


def read(name):
    return (NOTIF / name).read_text(encoding='utf-8')


class PersistentWeatherContracts(unittest.TestCase):
    def test_worker_reuses_cache_and_forecast_engine(self):
        worker = read('PersistentWeatherWorker.kt')
        self.assertIn('getCityForecastStream(', worker)
        self.assertIn('maxCacheAgeMs = if (force) 0L else interval', worker)
        self.assertIn('if (cacheOnly && !force)', worker)
        self.assertIn('repository.readCachedCityForecast(city, models)', worker)
        self.assertIn('ForecastAggregates.notificationHours(', worker)
        self.assertIn('observeForecastEngine()', worker)
        self.assertLess(worker.index('notifier.canPost()'), worker.index('getCityForecastStream('))
        self.assertIn('store.postIfCurrent(key, settings)', worker)
        self.assertNotIn('getCurrentLocation(', worker)
        self.assertNotIn('setForeground(', worker)
        repo = (JAVA / 'data/repository/ForecastRepositoryImpl.kt').read_text(encoding='utf-8')
        local = repo.split('override suspend fun readCachedCityForecast(', 1)[1].split('override fun getCityForecastStream(', 1)[0]
        self.assertIn('readCacheSafely(city, models)', local)
        self.assertNotIn('fetchAndCache', local)
        self.assertNotIn('getCityForecastStream', local)

    def test_unique_schedule_and_boot_repair(self):
        schedule = read('PersistentWeatherScheduler.kt')
        self.assertIn('15, TimeUnit.MINUTES', schedule)
        self.assertIn('ExistingPeriodicWorkPolicy.KEEP', schedule)
        self.assertIn('.setInitialDelay(15, TimeUnit.MINUTES)', schedule)
        self.assertIn('return if (kick) refresh(context, replace = replace)', schedule)
        self.assertIn('replace = networkKick && priorActive.isNotEmpty()', schedule)
        self.assertIn('kick = firstActivation', read('PersistentWeatherUi.kt'))
        self.assertIn('cancelUniqueWork(PERIODIC)', schedule)
        self.assertIn('if (BuildConfig.BUILD_TYPE == "benchmark") return', schedule)
        repair = (JAVA / 'widget/WidgetRefreshRepairReceiver.kt').read_text(encoding='utf-8')
        self.assertIn('PersistentWeatherScheduler.reconcile(appContext, kick = true)', repair)

    def test_dismissal_and_stable_private_notification_identity(self):
        notifier = read('PersistentWeatherNotifier.kt')
        receiver = read('PersistentWeatherReceiver.kt')
        store = read('PersistentWeatherStore.kt')
        for token in ('setOngoing(true)', 'setOnlyAlertOnce(true)', 'setSilent(true)', 'VISIBILITY_PRIVATE',
                      'setDeleteIntent(', 'FLAG_IMMUTABLE', 'appendPath(key)'):
            self.assertIn(token, notifier)
        self.assertIn('it.withCity(key, false)', receiver)
        self.assertIn('current == expected', store)
        self.assertIn('CurrentLocationStore.WIDGET_CITY_ID else id', store)
        manifest = ET.parse(ROOT / 'app/src/main/AndroidManifest.xml')
        ns = '{http://schemas.android.com/apk/res/android}'
        receivers = [r for r in manifest.findall('.//receiver') if r.get(ns+'name') == '.notification.PersistentWeatherReceiver']
        self.assertEqual(len(receivers), 1)
        self.assertEqual(receivers[0].get(ns+'exported'), 'false')

    def test_resources_all_seven_languages_and_six_slots(self):
        res = ROOT / 'app/src/main/res'
        keys = set()
        for suffix in ('', '-en', '-de', '-es', '-it', '-ru', '-tr'):
            current = {s.get('name') for s in ET.parse(res / ('values'+suffix) / 'strings.xml').findall('string') if s.get('name','').startswith('persistent_weather_')}
            if not keys:
                keys = current
            self.assertEqual(current, keys, suffix)
        self.assertEqual(len(keys), 14)
        layout = (res / 'layout/notification_persistent_weather_expanded.xml').read_text(encoding='utf-8')
        for index in range(6):
            self.assertIn(f'@+id/persistent_weather_hour_{index}"', layout)
            self.assertIn(f'@+id/persistent_weather_icon_{index}"', layout)

    def test_expanded_notification_uses_structured_remoteviews_and_theme_colors(self):
        res = ROOT / 'app/src/main/res'
        ns = '{http://schemas.android.com/apk/res/android}'
        layout = ET.parse(res / 'layout/notification_persistent_weather_expanded.xml')
        nodes = list(layout.iter())
        self.assertTrue(all(n.tag in ('LinearLayout', 'TextView', 'ImageView') for n in nodes))
        ids = [n.get(ns + 'id').removeprefix('@+id/') for n in nodes if n.get(ns + 'id')]
        self.assertEqual(len(ids), len(set(ids)))
        self.assertNotIn('persistent_weather_expanded_summary', ids)
        notifier = read('PersistentWeatherNotifier.kt')
        for field in ('expanded_temperature', 'freshness', 'apparent', 'probability', 'min', 'max', 'wind', 'convergence'):
            self.assertIn('persistent_weather_' + field, ids)
            self.assertIn('R.id.persistent_weather_' + field, notifier)
        for index in range(6):
            for field in ('temperature', 'probability'):
                self.assertIn(f'persistent_weather_{field}_{index}', ids)
                self.assertIn(f'R.id.persistent_weather_{field}_{index}', notifier)
        for suffix in ('', '-night'):
            palette = ET.parse(res / ('values' + suffix) / 'notification_colors.xml')
            names = {node.get('name') for node in palette.findall('color')}
            self.assertTrue({'notification_text_convergence_high', 'notification_text_convergence_medium',
                             'notification_text_probability_zero', 'notification_forecast_tile'}.issubset(names))
        self.assertIn('publicForecastCondition(snapshot.current?.condition, snapshot.current)', notifier)
        self.assertIn('setCustomBigContentView(expanded)', notifier)
        self.assertIn('probabilityColor(hour.probability)', notifier)
        self.assertIn('R.string.persistent_weather_precip_short', notifier)
        self.assertIn('WeatherTimeFormat.usesTwelveHourClock(locale, clock)', notifier)

    def test_expanded_tiles_share_geometry_and_no_system_large_icon(self):
        res = ROOT / 'app/src/main/res'
        ns = '{http://schemas.android.com/apk/res/android}'
        root = ET.parse(res / 'layout/notification_persistent_weather_expanded.xml').getroot()
        by_id = {node.get(ns+'id', '').removeprefix('@+id/'): node for node in root.iter()}
        self.assertEqual(root.get(ns+'layout_width'), 'match_parent')
        self.assertIn('persistent_weather_current_icon', by_id)
        for name in ('current_metrics', 'daily_metrics', 'hour_row_0', 'hour_row_1'):
            row = by_id['persistent_weather_'+name]
            self.assertEqual(row.get(ns+'layout_width'), 'match_parent')
            self.assertEqual(len(row), 3)
            for tile in row:
                self.assertEqual(tile.get('style'), '@style/PersistentWeatherTile')
                self.assertEqual(tile.get(ns+'layout_width'), '0dp')
                self.assertEqual(tile.get(ns+'layout_weight'), '1')
                self.assertEqual(tile.get(ns+'layout_height'), 'match_parent')
        styles = ET.parse(res / 'values/persistent_weather_styles.xml')
        props = {style.get('name'): {item.get('name'): item.text for item in style} for style in styles.findall('style')}
        self.assertEqual(props['PersistentWeatherTile']['android:minHeight'], '40dp')
        self.assertEqual(props['PersistentWeatherLabel']['android:textSize'], '11sp')
        self.assertEqual(props['PersistentWeatherValue']['android:textSize'], '14sp')
        self.assertNotIn('.setLargeIcon(', read('PersistentWeatherNotifier.kt'))
        self.assertIn('setImageViewBitmap(R.id.persistent_weather_current_icon', read('PersistentWeatherNotifier.kt'))

    def test_reuses_prepared_day_and_hour_and_skips_identical_posts(self):
        worker = read('PersistentWeatherWorker.kt')
        self.assertIn('old.forecast == it && old.context == ctx && old.date == date', worker)
        self.assertIn('previous.anchor == anchor && previous.hourly == settings.hourly', worker)
        self.assertIn('previous?.day ?: run', worker)
        self.assertIn('key in active && rendered.get(key)?.presentation == presentation', worker)
        self.assertLess(worker.index('if (unchanged)'), worker.index('notifier.build(key'))
        self.assertIn('PersistentWeatherMemo<PreparedForecast>(4)', worker)
        self.assertIn('PersistentWeatherWorker.forget(key)', read('PersistentWeatherStore.kt'))
        self.assertIn('needsResumeRefresh', read('PersistentWeatherScheduler.kt'))
        self.assertIn('reconcileOnResume(applicationContext)', (JAVA / 'MainActivity.kt').read_text(encoding='utf-8'))

    def test_display_preferences_and_manual_mode_do_not_force_network(self):
        schedule = read('PersistentWeatherScheduler.kt')
        self.assertIn('cacheOnly = true', schedule)
        self.assertIn('previous[0] == next[0] && previous[5] == next[5]', schedule)
        self.assertIn('if (cacheOnly && !force) RENDER', schedule)
        ui = read('PersistentWeatherUi.kt')
        self.assertNotIn('reconcile(app, kick = true)', ui)
        repo = (JAVA / 'data/repository/ForecastRepositoryImpl.kt').read_text(encoding='utf-8')
        self.assertIn('if (maxCacheAgeMs == Long.MAX_VALUE)', repo)
        self.assertIn('latest != null && (maxCacheAgeMs == Long.MAX_VALUE ||', repo)
