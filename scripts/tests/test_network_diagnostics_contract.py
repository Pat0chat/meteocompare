"""Source-level guardrails for an opt-in, bounded diagnostic report."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
MAIN = ROOT / "app/src/main/java/com/meteocompare/app"
RES = ROOT / "app/src/main/res"


class NetworkDiagnosticsContractTest(unittest.TestCase):
    def test_listener_enabled_in_release_without_extra_requests(self):
        module = (MAIN / "di/NetworkModule.kt").read_text(encoding="utf-8")
        baseline = module.split("fun provideOkHttp()", 1)[1].split("fun provideMeteoCompareOkHttp", 1)[0]
        self.assertIn(".eventListenerFactory(NetworkDiagnosticListener.factory())", baseline)
        self.assertLess(baseline.index(".eventListenerFactory"), baseline.index("if (BuildConfig.DEBUG)"))
        listener = (MAIN / "core/network/NetworkDiagnosticListener.kt").read_text(encoding="utf-8")
        for event in ("dnsStart", "connectStart", "secureConnectStart", "responseHeadersStart",
                      "responseHeadersEnd", "responseBodyStart", "callFailed", "callEnd"):
            self.assertIn(f"override fun {event}(", listener)
        for forbidden in ("newCall(", ".execute(", ".enqueue(", ".body.", ".headers(", ".queryParameter("):
            self.assertNotIn(forbidden, listener)

    def test_report_uses_fixed_labels_and_bounded_session_memory(self):
        diagnostics = (MAIN / "core/network/NetworkDiagnostics.kt").read_text(encoding="utf-8")
        self.assertIn("SUCCESS(2), TRANSPORT_FAILURE(4), APPLICATION_FAILURE(4)", diagnostics)
        self.assertIn("queue.removeFirst()", diagnostics)
        self.assertIn("safeExceptionTypes()", diagnostics)
        report = diagnostics.split("fun report(", 1)[1].split("internal object NetworkDiagnostics", 1)[0]
        for forbidden in (".message", ".stackTrace", ".url", ".request(", ".body", "latitude", "longitude"):
            self.assertNotIn(forbidden, report)

    def test_tls_details_are_allowlisted_and_used_in_both_layers(self):
        diagnostics = (MAIN / "core/network/NetworkDiagnostics.kt").read_text(encoding="utf-8")
        self.assertIn("MeteoCompare network diagnostic v2", diagnostics)
        self.assertIn("PKIXReason.NO_TRUST_ANCHOR -> TlsFailureReason.NO_TRUST_ANCHOR", diagnostics)
        self.assertIn('it.message == "Trust anchor for certification path not found."', diagnostics)
        self.assertIn("it.reason == BasicReason.UNSPECIFIED", diagnostics)
        self.assertIn("TlsFailureReasonSource.KNOWN_PLATFORM_MESSAGE", diagnostics)
        self.assertIn("TlsFailureReasonSource.UNAVAILABLE", diagnostics)
        self.assertEqual(2, diagnostics.count("error.safeTlsFailureDetail(category)"))
        report = diagnostics.split("fun report(", 1)[1].split("internal object NetworkDiagnostics", 1)[0]
        self.assertIn("tlsReason=${it.reason.name}", report)
        self.assertIn("tlsReasonSource=${it.source.name}", report)
        for forbidden in (".certPath", ".certificate", ".subject", ".issuer", ".message", ".stackTrace"):
            self.assertNotIn(forbidden, report)

    def test_protocol_exception_names_are_preserved_for_minified_release(self):
        diagnostics = (MAIN / "core/network/NetworkDiagnostics.kt").read_text(encoding="utf-8")
        rules = (ROOT / "app/proguard-rules.pro").read_text(encoding="utf-8")
        for exception in ("StreamResetException", "ConnectionShutdownException"):
            self.assertIn(f'"{exception}"', diagnostics)
            self.assertIn(f"-keepnames class okhttp3.internal.http2.{exception}", rules)

    def test_copy_available_for_search_detail_home_and_settings(self):
        for file in ("citylist/AddCitySheet.kt", "citylist/CityListScreen.kt",
                     "citydetail/CityDetailScreen.kt", "settings/SettingsScreen.kt"):
            self.assertIn("NetworkDiagnosticsCopyButton(", (MAIN / "ui" / file).read_text(encoding="utf-8"))
        copy = (MAIN / "ui/components/NetworkDiagnosticsCopyButton.kt").read_text(encoding="utf-8")
        self.assertIn("onClick = {", copy)
        self.assertIn("clipboard.setPrimaryClip(", copy)
        self.assertNotIn("getPrimaryClip", copy)

    def test_translations_match_in_all_seven_languages(self):
        files = sorted(RES.glob("values*/strings_network_diagnostics.xml"))
        self.assertEqual(7, len(files))
        expected = {node.attrib["name"] for node in ET.parse(RES / "values/strings_network_diagnostics.xml").getroot()}
        self.assertEqual(11, len(expected))
        for file in files:
            actual = {node.attrib["name"] for node in ET.parse(file).getroot()}
            self.assertEqual(expected, actual, file)


if __name__ == "__main__":
    unittest.main()
