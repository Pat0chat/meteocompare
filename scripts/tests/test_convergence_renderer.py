"""Source contracts complementing Android bitmap and UI tests."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / 'app/src'


class ConvergenceRendererTest(unittest.TestCase):
    def test_only_software_bitmap_renderer_in_shared_component(self):
        ring = (APP / 'main/java/com/meteocompare/app/ui/components/ConvergenceRing.kt').read_text(encoding='utf-8')
        self.assertNotIn('import androidx.compose.foundation.Canvas', ring)
        self.assertNotIn('graphicsLayer', ring)
        self.assertNotIn('HomeDiagnosticConvergence', ring)
        self.assertNotIn('staticCompositionLocalOf', ring)
        self.assertEqual(1, ring.count('drawArc('))
        self.assertIn('val canvas = android.graphics.Canvas(bitmap)', ring)
        self.assertIn('Bitmap.createBitmap(renderSize, renderSize, Bitmap.Config.ARGB_8888)', ring)
        self.assertIn('remember(sizePx, insetPx, strokePx, trackArgb, toneArgb, score)', ring)
        self.assertIn('bitmap = image, contentDescription = null', ring)

    def test_rasterization_retains_native_dimensions_and_compose_text(self):
        ring = (APP / 'main/java/com/meteocompare/app/ui/components/ConvergenceRing.kt').read_text(encoding='utf-8')
        for contract in ('minOf(constraints.maxWidth, constraints.maxHeight)',
                         'val supersampling = 2',
                         'canvas.scale(supersampling.toFloat(), supersampling.toFloat())',
                         'Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)',
                         'Paint(Paint.ANTI_ALIAS_FLAG)', 'contentScale = ContentScale.Inside',
                         'bitmap.recycle()', 'Text(\n            text = LocalWeatherUnits.current.format',
                         'rememberTextMeasurer()'):
            self.assertIn(contract, ring)

    def test_benchmark_fixture_has_no_experimental_rendering_override(self):
        fixture = (APP / 'benchmark/java/com/meteocompare/app/performance/PerformanceActivity.kt').read_text(encoding='utf-8')
        for token in ('home_diagnostic', 'HomeDiagnosticConvergence', 'McHomeDiagnostic', 'legacy_arc'):
            self.assertNotIn(token, fixture)
        self.assertIn('mutableStateOf("perf0")', fixture)
        self.assertIn('CityListContent(extendedHome', fixture)
        self.assertFalse((ROOT / '.github/workflows/home-diagnostics.yml').exists())


if __name__ == '__main__':
    unittest.main()
