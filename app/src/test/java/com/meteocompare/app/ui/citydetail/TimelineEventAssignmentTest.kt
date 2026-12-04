package com.meteocompare.app.ui.citydetail

import java.time.Instant
import java.time.LocalDate
import kotlin.random.Random
import org.junit.Test

class TimelineEventAssignmentTest {
    @Test fun assignmentsRetainFirstTieDuplicateIdentityAndOrder() {
        val random = Random(1251)
        val base = Instant.parse("2026-03-29T00:00:00Z")
        val date = LocalDate.of(2026, 3, 29)
        repeat(300) { case ->
            val points = List(case % 25) { index ->
                when (case % 4) {
                    0 -> SimplifiedTimelinePoint(instant = base.plusSeconds(index * 3600L))
                    1 -> SimplifiedTimelinePoint(date = date.plusDays((index / 2).toLong()), tempMaxC = index.toDouble())
                    2 -> SimplifiedTimelinePoint(instant = base.plusNanos(index.toLong()), tempMaxC = index.toDouble())
                    else -> SimplifiedTimelinePoint(tempMaxC = index.toDouble())
                }
            }.shuffled(random)
            val events = List(12) { index ->
                val peak = when (case % 4) {
                    0 -> SimplifiedTimelinePoint(instant = base.plusSeconds(index * 3600L + 1800))
                    1 -> SimplifiedTimelinePoint(date = date.plusDays(index.toLong()))
                    2 -> SimplifiedTimelinePoint(instant = base.plusNanos(index.toLong()))
                    else -> points.getOrNull(index) ?: SimplifiedTimelinePoint()
                }
                ForecastEvent(ForecastEventKind.entries[index % ForecastEventKind.entries.size], ForecastInsightLevel.INFO, index, peak)
            }
            val expected = points.map { point -> events.filter { event ->
                val nearest = points.minByOrNull { timelineDistance(it, event.peakPoint) }
                nearest != null && sameTimelinePoint(nearest, point) && event.kind != ForecastEventKind.STABLE
            } }
            check(assignTimelineEvents(points, events) == expected) { "Event assignment case $case" }
        }
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=events_v1251 cases=300")
    }
}
