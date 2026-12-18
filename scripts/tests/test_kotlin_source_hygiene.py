"""Low-cost Kotlin source hygiene checks (no Android SDK required).

These checks catch deterministic issues only. They do not attempt to replace
Kotlin/Compose compilation or infer unused public APIs.
"""

from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
KOTLIN_SOURCES = tuple(source for module in ("app", "baselineprofile", "benchmark")
                       for source in (ROOT / module / "src").rglob("*.kt"))
# Kotlin delegated-state property access invokes these imported operators
# implicitly, so their names need not appear in a source file body.
IMPLICIT_OPERATOR_IMPORTS = {"getValue", "setValue", "provideDelegate"}


class KotlinSourceHygieneTest(unittest.TestCase):
    def test_no_duplicate_kotlin_imports(self):
        duplicates = []
        for source in KOTLIN_SOURCES:
            imports = [line.strip() for line in source.read_text(encoding="utf-8").splitlines()
                       if line.startswith("import ")]
            seen = set()
            for imported in imports:
                if imported in seen:
                    duplicates.append(f"{source.relative_to(ROOT)}: {imported}")
                seen.add(imported)
        self.assertEqual([], duplicates)

    def test_no_obviously_unused_explicit_kotlin_imports(self):
        unused = []
        for source in KOTLIN_SOURCES:
            lines = source.read_text(encoding="utf-8").splitlines()
            body = "\n".join(line for line in lines if not line.startswith("import "))
            for line in lines:
                if not line.startswith("import "):
                    continue
                imported = line.removeprefix("import ").strip()
                if imported.endswith(".*"):
                    continue
                name = imported.split(" as ")[-1].rsplit(".", 1)[-1]
                if name in IMPLICIT_OPERATOR_IMPORTS:
                    continue
                if not re.search(r"\b" + re.escape(name) + r"\b", body):
                    unused.append(f"{source.relative_to(ROOT)}: {imported}")
        self.assertEqual([], unused)

    def test_history_export_reuses_json_with_original_defaults(self):
        source = (ROOT / "app/src/main/java/com/meteocompare/app/data/repository/HistoricalWeatherRepository.kt").read_text(encoding="utf-8")
        export = source.split("suspend fun cachedExport(", 1)[1].split("private suspend fun", 1)[0]
        self.assertIn("exportJson.encodeToJsonElement(HistoricalCache.serializer(), cached)", export)
        self.assertNotIn("Json {", export)
        companion = source.split("companion object {", 1)[1]
        self.assertIn("private val exportJson by lazy { Json { encodeDefaults = true } }", companion)
        self.assertIn("json.decodeFromString(HistoricalCache.serializer()", source)
        self.assertIn("json.encodeToString(HistoryStore.serializer()", source)

    def test_history_viewmodel_retains_application_context_qualifier(self):
        source = (ROOT / "app/src/main/java/com/meteocompare/app/ui/citydetail/HistoricalWeatherViewModel.kt").read_text(encoding="utf-8")
        self.assertIn("import dagger.hilt.android.qualifiers.ApplicationContext", source)
        # The ViewModel now retains the context for the local forecast archive.
        # Keep the Hilt qualifier explicitly on the constructor parameter, not
        # the backing field, so future Kotlin default targets cannot change it.
        self.assertRegex(source, r"@HiltViewModel\s+class HistoricalWeatherViewModel @Inject constructor\(\s*"
                                 r"@param:ApplicationContext\s+private\s+val\s+context:\s*Context,")
        self.assertNotRegex(source, r"@ApplicationContext\s+(?:private\s+val\s+)?context:\s*Context")
        self.assertNotRegex(source, r"@field:ApplicationContext\b")

    def test_debug_weather_gallery_uses_all_conditions_and_shared_labels(self):
        source = (ROOT / "app/src/debug/java/com/meteocompare/app/ui/components/AnimatedWeatherIconPreview.kt").read_text(encoding="utf-8")
        self.assertIn("private val previewConditions = WeatherCondition.entries", source)
        self.assertIn("items = previewConditions", source)
        self.assertIn("stringResource(weatherConditionLabelRes(condition))", source)
        self.assertNotIn("previewLabel", source)


if __name__ == "__main__":
    unittest.main()
