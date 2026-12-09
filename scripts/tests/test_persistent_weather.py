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
        self.assertIn('ForecastAggregates.notificationHours(', worker)
        self.assertIn('observeForecastEngine()', worker)
        self.assertLess(worker.index('notifier.canPost()'), worker.index('getCityForecastStream('))
        self.assertIn('store.postIfCurrent(key, settings)', worker)
        self.assertNotIn('getCurrentLocation(', worker)
        self.assertNotIn('setForeground(', worker)

    def test_unique_schedule_and_boot_repair(self):
        schedule = read('PersistentWeatherScheduler.kt')
        self.assertIn('15, TimeUnit.MINUTES', schedule)
        self.assertIn('ExistingPeriodicWorkPolicy.KEEP', schedule)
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
        self.assertEqual(len(keys), 12)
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
        self.assertIn('R.string.metric_precipitation', notifier)
        self.assertIn('WeatherTimeFormat.usesTwelveHourClock(locale, clock)', notifier)
