# Network diagnostics (1.28.0)

The app classifies network errors and observes existing OkHttp calls in Debug and
Release. No new request, probe, permission, dependency or automatic telemetry is
introduced. The existing timeouts, retry, caching and TLS configuration are
unchanged.

## Copy a report

- Reproduce a location search failure and select **Copy network report** beneath
  the error (geocoding only).
- For a forecast failure, select the same action on the Home error card or
  the city detail error (forecast only).
- In **Settings → About → Network diagnostics**, copy recent attempts for all
  tracked services. Review the report before sharing. A restart of the app
  process clears the in-memory history.

The report uses a fixed English vocabulary: app version, Debug/Release, Android
API level, service, category, last observed phase, HTTP status, call duration,
protocol/TLS version where available, and allowlisted exception names. It does
not include searches, city names, location coordinates, URLs, IP addresses,
headers or response contents, raw exception messages, stack traces or identifiers.
The app does not upload the report; copying it places it in Android's clipboard,
where the system and the user's chosen destination govern subsequent handling.

## Interpret the results

`HTTP_CALL` describes transport activity, and `APPLICATION` describes problems
at the repository boundary (including explicit offline checks and response
decoding). An HTTP 200 result followed by an application error is not proof of
an Internet outage. An error in the `TLS` category may occur after the secure
connection was established, so also consider the reported phase.

Phases are the last observed stage, not a packet trace. Pooled connections can
skip DNS/connection/TLS callbacks; retries and parallel route attempts may
interleave. A regular cancellation is not a failure; call timeouts are retained.
The duration includes waiting and retries, not just the final observed phase.
Historical weather, previous runs, marine and the MeteoCompare Worker are also
tracked at the HTTP layer; map and radar tile requests are excluded.

The store is limited to 2 successful calls, 4 HTTP/transport failures and 4
application failures per service (6 services, maximum 60 entries), in memory
only. A later successful forecast refresh cannot displace earlier geocoding
failures. Only the user's copy action generates the text report.

See [TESTING.md](../TESTING.md#network-diagnostics-debug-and-release) for focused
JVM checks and the manual Release test procedure.
