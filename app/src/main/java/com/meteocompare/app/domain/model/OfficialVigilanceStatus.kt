package com.meteocompare.app.domain.model

import java.time.Instant

internal enum class OfficialVigilanceStatus {
    UNSUPPORTED_LOCATION, LOADING, UNAVAILABLE, STALE, INCOMPLETE_PERIOD, NO_ALERT, ALERT
}

/** Never infer all-clear from null, expired, partial or unlocalisable warnings. */
internal fun officialVigilanceStatus(
    city: City,
    forecast: VigilanceForecast?,
    start: Instant?,
    end: Instant?,
    loading: Boolean = false
): OfficialVigilanceStatus {
    if (!city.isFrenchLocation) return OfficialVigilanceStatus.UNSUPPORTED_LOCATION
    if (forecast == null) return if (loading) OfficialVigilanceStatus.LOADING else OfficialVigilanceStatus.UNAVAILABLE
    if (forecast.isStale) return OfficialVigilanceStatus.STALE
    if (start == null || end == null || start >= end) return OfficialVigilanceStatus.INCOMPLETE_PERIOD
    val periods = forecast.periods.filter { p ->
        val a = p.begin
        val b = p.end
        a != null && b != null && a < b && a < end && b > start
    }
    // Missing period timing cannot rule out an alert within the visible range.
    if (forecast.periods.any { p ->
        (p.begin == null || p.end == null || p.begin >= p.end) && p.maxColor != VigilanceColor.GREEN
    }) return OfficialVigilanceStatus.ALERT
    if (periods.flatMap { it.phenomena }.any { alert ->
        alert.maxColor.id >= VigilanceColor.YELLOW.id &&
            (alert.intervals.isEmpty() || alert.intervals.any { interval ->
                val a = interval.begin
                val b = interval.end
                interval.color.id >= VigilanceColor.YELLOW.id &&
                    (a == null || b == null || a >= b || (a < end && b > start))
            })
    }) return OfficialVigilanceStatus.ALERT
    // A non-green product without sufficiently detailed alerts is not an all-clear.
    if (periods.any { p -> p.maxColor != VigilanceColor.GREEN && p.phenomena.none { alert ->
            alert.maxColor == p.maxColor && alert.intervals.any { it.color == p.maxColor }
        } }) return OfficialVigilanceStatus.INCOMPLETE_PERIOD
    var coveredUntil: Instant = start
    for (period in periods.sortedBy { it.begin }) {
        val a = requireNotNull(period.begin)
        val b = requireNotNull(period.end)
        if (a > coveredUntil) break
        if (b > coveredUntil) coveredUntil = b
        if (coveredUntil >= end) return OfficialVigilanceStatus.NO_ALERT
    }
    return OfficialVigilanceStatus.INCOMPLETE_PERIOD
}
