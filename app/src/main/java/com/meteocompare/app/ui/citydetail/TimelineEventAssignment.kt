package com.meteocompare.app.ui.citydetail

/** Each event finds its nearest displayed point only once. First ties, original
 * event order and matching by exact timestamp/date (not milliseconds) are retained. */
internal fun assignTimelineEvents(
    points: List<SimplifiedTimelinePoint>, events: List<ForecastEvent>
): List<List<ForecastEvent>> {
    if (events.isEmpty() || points.isEmpty()) return List(points.size) { emptyList() }
    val slots = List(points.size) { mutableListOf<ForecastEvent>() }
    for (event in events) {
        if (event.kind == ForecastEventKind.STABLE) continue
        val nearest = points.minByOrNull { timelineDistance(it, event.peakPoint) } ?: continue
        points.forEachIndexed { index, point ->
            if (sameTimelinePoint(nearest, point)) slots[index].add(event)
        }
    }
    return slots
}

internal fun timelineDistance(
    first: SimplifiedTimelinePoint,
    second: SimplifiedTimelinePoint
): Long = when {
    first.instant != null && second.instant != null ->
        kotlin.math.abs(first.instant.toEpochMilli() - second.instant.toEpochMilli())
    first.date != null && second.date != null ->
        kotlin.math.abs(first.date.toEpochDay() - second.date.toEpochDay()) * 86_400_000L
    else -> Long.MAX_VALUE
}
