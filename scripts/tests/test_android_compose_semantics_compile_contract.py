"""Guard against unsupported Compose UI-test APIs in instrumented tests.

The project uses Compose SemanticsConfiguration's indexing operator to read the
GetTextLayoutResult action. getOrNull() is not available on that type, and
SemanticsNodeInteraction.assertExists() is a member, not a top-level import.
This structural check complements the AndroidTest compilation in CI.
"""

from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
ANDROID_TEST = ROOT / "app/src/androidTest"
UNSUPPORTED_GET_LAYOUT = re.compile(
    r"\.getOrNull\s*\(\s*SemanticsActions\.GetTextLayoutResult\s*\)"
)
UNSUPPORTED_ASSERT_EXISTS_IMPORT = re.compile(
    r"^\s*import\s+androidx\.compose\.ui\.test\.assertExists\s*$",
    re.MULTILINE,
)
# Kotlin treats a bracket starting a new statement after a line ending in
# `.config` as an array literal, not a call to SemanticsConfiguration.get().
# Keep the dot and index access together; a line break before `.config` is safe.
UNSUPPORTED_SPLIT_SEMANTICS_INDEX = re.compile(
    r"\.config[ \t]*\r?\n[ \t]*\[\s*SemanticsActions\.GetTextLayoutResult\s*\]"
)


DEPRECATED_COMPOSE_RULE_IMPORT = re.compile(
    r"^[ \t]*import[ \t]+androidx\.compose\.ui\.test\.junit4\."
    r"(?:createComposeRule|createAndroidComposeRule|createEmptyComposeRule)\b",
    re.MULTILINE,
)


class AndroidComposeSemanticsCompilationContract(unittest.TestCase):
    def test_compose_rule_imports_use_v2(self):
        sources = list(ANDROID_TEST.rglob("*.kt"))
        self.assertTrue(sources, "Instrumented Kotlin tests must exist")
        for source in sources:
            with self.subTest(source=source.relative_to(ROOT)):
                self.assertNotRegex(
                    source.read_text(encoding="utf-8"), DEPRECATED_COMPOSE_RULE_IMPORT
                )

    def test_compose_rule_guard_distinguishes_v1_and_v2(self):
        for name in ("createComposeRule", "createAndroidComposeRule", "createEmptyComposeRule"):
            with self.subTest(name=name):
                self.assertRegex(
                    f"import androidx.compose.ui.test.junit4.{name} as rule",
                    DEPRECATED_COMPOSE_RULE_IMPORT,
                )
                self.assertNotRegex(
                    f"import androidx.compose.ui.test.junit4.v2.{name}",
                    DEPRECATED_COMPOSE_RULE_IMPORT,
                )

    def test_no_unsupported_get_or_null_on_semantics_configuration(self):
        sources = list(ANDROID_TEST.rglob("*.kt"))
        self.assertTrue(sources, "Instrumented Kotlin tests must exist")
        for source in sources:
            with self.subTest(source=source.relative_to(ROOT)):
                self.assertNotRegex(source.read_text(encoding="utf-8"), UNSUPPORTED_GET_LAYOUT)

    def test_semantics_index_is_not_split_after_config(self):
        sources = list(ANDROID_TEST.rglob("*.kt"))
        self.assertTrue(sources, "Instrumented Kotlin tests must exist")
        for source in sources:
            with self.subTest(source=source.relative_to(ROOT)):
                self.assertNotRegex(
                    source.read_text(encoding="utf-8"),
                    UNSUPPORTED_SPLIT_SEMANTICS_INDEX,
                )

    def test_semantics_index_guard_rejects_regression_but_allows_valid_code(self):
        broken = "val action = node.fetchSemanticsNode().config\n    [SemanticsActions.GetTextLayoutResult].action"
        fixed = "val action = node.fetchSemanticsNode()\n    .config[SemanticsActions.GetTextLayoutResult].action"
        self.assertRegex(broken, UNSUPPORTED_SPLIT_SEMANTICS_INDEX)
        self.assertNotRegex(fixed, UNSUPPORTED_SPLIT_SEMANTICS_INDEX)

    def test_thermal_render_bounds_use_dp_rect_edges(self):
        source = (ANDROID_TEST / "java/com/meteocompare/app/ui/citydetail/TimelineThermalRenderTest.kt").read_text(
            encoding="utf-8"
        )
        self.assertNotRegex(source, r"\.height\s*\.value\b")
        self.assertIn("private fun DpRect.heightDp(): Float = (bottom - top).value", source)
        self.assertEqual(source.count(".heightDp()"), 5)  # Helper and four assertions.

    def test_assert_exists_is_not_imported_as_a_top_level_extension(self):
        sources = list(ANDROID_TEST.rglob("*.kt"))
        self.assertTrue(sources, "Instrumented Kotlin tests must exist")
        for source in sources:
            with self.subTest(source=source.relative_to(ROOT)):
                self.assertNotRegex(
                    source.read_text(encoding="utf-8"), UNSUPPORTED_ASSERT_EXISTS_IMPORT
                )


if __name__ == "__main__":
    unittest.main()
