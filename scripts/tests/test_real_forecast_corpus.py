"""Keep the frozen real-weather corpus inventory aligned with its JVM consumers."""
import csv
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CORPUS = ROOT / "app/src/test/resources/weather_regression/real"
TESTS = ROOT / "app/src/test/java/com/meteocompare/app/domain/usecase"


class RealForecastCorpusInventoryTest(unittest.TestCase):
    def test_every_fixture_is_declared_and_complete(self):
        declared = set()
        for name in ("Paris", "Coastal", "Global"):
            text = (TESTS / f"{name}ForecastReplayTest.kt").read_text(encoding="utf-8")
            declared.update(re.findall(r'"([a-z_]+_2026_12_(?:08(?:_v[2-6])?|10_v7))"', text))
        self.assertEqual(len(declared), 28)
        self.assertEqual(declared, {path.name for path in CORPUS.iterdir()})
        numeric_points = technical_points = 0
        for name in sorted(declared):
            with self.subTest(fixture=name):
                folder = CORPUS / name
                expected = {"README.md", "hourly.tsv", "daily.tsv", "numeric.tsv"}
                if name.endswith(("_v4", "_v5", "_v6", "_v7")):
                    expected.add("conditions.tsv")
                self.assertEqual(expected, {p.name for p in folder.iterdir()})
                self.assertRegex((folder / "README.md").read_text(encoding="utf-8"), r"[a-f0-9]{64}")
                for filename in expected - {"README.md"}:
                    with (folder / filename).open(encoding="utf-8", newline="") as stream:
                        header, *rows = csv.reader(stream, delimiter="\t")
                    self.assertTrue(rows)
                    self.assertTrue(all(len(row) == len(header) for row in rows))
                    if filename in {"numeric.tsv", "conditions.tsv"}:
                        self.assertEqual(len(rows), 1000)
                        self.assertEqual(len({tuple(row[:3]) for row in rows}), 1000)
                    if filename == "numeric.tsv":
                        self.assertEqual(len(header) - 3, 17)
                        numeric_points += len(rows) * 17
                    elif filename == "conditions.tsv":
                        technical_points += len(rows)
        self.assertEqual(numeric_points, 476000)
        self.assertEqual(technical_points, 20000)
