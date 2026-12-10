package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import com.meteocompare.app.ui.citydetail.displayWindGustKmh
import com.meteocompare.app.ui.citydetail.displayPrecipitationLabel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** Actual forecast snapshot, not an observation or synthetic expected forecast.
 * Only non-target numeric outputs are frozen from the original export. */
class GlobalForecastReplayTest {
    private data class Spec(val fixture: String, val name: String, val country: String, val lat: Double, val lon: Double, val zoneId: String, val now: String, val fetched: String)
    private val specs = listOf(
        Spec("kuala_lumpur_2026_12_08_v3", "Kuala Lumpur", "Malaysia", 3.1412, 101.68653, "Asia/Kuala_Lumpur", "2026-12-08T08:39:36.273831Z", "2026-12-08T08:37:27.779Z"),
        Spec("marseille_2026_12_08_v3", "Marseille", "France", 43.29695, 5.38107, "Europe/Paris", "2026-12-08T08:39:37.680123Z", "2026-12-08T08:37:20.967Z"),
        Spec("miami_2026_12_08_v3", "Miami", "United States", 25.77427, -80.19366, "America/New_York", "2026-12-08T08:37:26.404583Z", "2026-12-08T08:37:20.967Z"),
        Spec("montreal_2026_12_08_v3", "Montreal", "Canada", 45.50884, -73.58781, "America/Toronto", "2026-12-08T08:39:35.527563Z", "2026-12-08T08:37:28.126Z"),
        Spec("paris_2026_12_08_v3", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-08T08:37:26.406256Z", "2026-12-08T08:37:20.968Z")
    )
    private val v4Specs = listOf(
        Spec("kuala_lumpur_2026_12_08_v4", "Kuala Lumpur", "Malaysia", 3.1412, 101.68653, "Asia/Kuala_Lumpur", "2026-12-08T09:21:36.351203Z", "2026-12-08T09:21:35.294Z"),
        Spec("marseille_2026_12_08_v4", "Marseille", "France", 43.29695, 5.38107, "Europe/Paris", "2026-12-08T09:21:35.190730Z", "2026-12-08T09:21:32.649Z"),
        Spec("miami_2026_12_08_v4", "Miami", "United States", 25.77427, -80.19366, "America/New_York", "2026-12-08T09:21:35.108457Z", "2026-12-08T09:21:32.655Z"),
        Spec("montreal_2026_12_08_v4", "Montreal", "Canada", 45.50884, -73.58781, "America/Toronto", "2026-12-08T09:21:36.440440Z", "2026-12-08T09:21:35.613Z"),
        Spec("paris_2026_12_08_v4", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-08T09:21:35.190290Z", "2026-12-08T09:21:32.663Z")
    )
    private val v5Specs = listOf(
        Spec("kuala_lumpur_2026_12_08_v5", "Kuala Lumpur", "Malaysia", 3.1412, 101.68653, "Asia/Kuala_Lumpur", "2026-12-08T14:27:23.835335Z", "2026-12-08T14:27:23.006Z"),
        Spec("marseille_2026_12_08_v5", "Marseille", "France", 43.29695, 5.38107, "Europe/Paris", "2026-12-08T14:28:14.658711Z", "2026-12-08T14:28:14.405Z"),
        Spec("miami_2026_12_08_v5", "Miami", "United States", 25.77427, -80.19366, "America/New_York", "2026-12-08T14:25:37.254571Z", "2026-12-08T14:25:36.753Z"),
        Spec("montreal_2026_12_08_v5", "Montreal", "Canada", 45.50884, -73.58781, "America/Toronto", "2026-12-08T14:27:45.772024Z", "2026-12-08T14:27:45.443Z"),
        Spec("paris_2026_12_08_v5", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-08T14:28:02.328954Z", "2026-12-08T14:28:02.041Z")
    )
    private val v6Specs = listOf(
        Spec("kuala_lumpur_2026_12_08_v6", "Kuala Lumpur", "Malaysia", 3.1412, 101.68653, "Asia/Kuala_Lumpur", "2026-12-08T15:51:55.350006Z", "2026-12-08T15:06:35.907Z"),
        Spec("marseille_2026_12_08_v6", "Marseille", "France", 43.29695, 5.38107, "Europe/Paris", "2026-12-08T15:51:55.419427Z", "2026-12-08T15:06:36.740Z"),
        Spec("miami_2026_12_08_v6", "Miami", "United States", 25.77427, -80.19366, "America/New_York", "2026-12-08T15:51:55.271905Z", "2026-12-08T15:06:35.907Z"),
        Spec("montreal_2026_12_08_v6", "Montreal", "Canada", 45.50884, -73.58781, "America/Toronto", "2026-12-08T15:51:55.601087Z", "2026-12-08T15:06:35.907Z"),
        Spec("paris_2026_12_08_v6", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-08T15:51:55.557985Z", "2026-12-08T15:06:36.736Z")
    )
    private val v7Specs = listOf(
        Spec("kuala_lumpur_2026_12_10_v7", "Kuala Lumpur", "Malaysia", 3.1412, 101.68653, "Asia/Kuala_Lumpur", "2026-12-10T09:34:39.067462Z", "2026-12-10T09:34:38.572Z"),
        Spec("marseille_2026_12_10_v7", "Marseille", "France", 43.29695, 5.38107, "Europe/Paris", "2026-12-10T09:34:38.829010Z", "2026-12-10T09:34:37.910Z"),
        Spec("miami_2026_12_10_v7", "Miami", "United States", 25.77427, -80.19366, "America/New_York", "2026-12-10T09:34:38.642626Z", "2026-12-10T09:34:37.909Z"),
        Spec("montreal_2026_12_10_v7", "Montreal", "Canada", 45.50884, -73.58781, "America/Toronto", "2026-12-10T09:34:39.063634Z", "2026-12-10T09:34:38.708Z"),
        Spec("paris_2026_12_10_v7", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-10T09:34:38.284697Z", "2026-12-10T09:34:37.905Z")
    )
    private var spec = specs.first()
    private val fixture get() = spec.fixture
    private val now get() = Instant.parse(spec.now)
    private val zone get() = ZoneId.of(spec.zoneId)
    private fun rows(file: String) = RealForecastReplay.rows(fixture, file)
    private fun forecast() = RealForecastReplay.forecast(fixture,
        City("replay-fixture", spec.name, country = spec.country, latitude = spec.lat,
            longitude = spec.lon, timezone = zone.id), Instant.parse(spec.fetched))

    private fun verifyNumericOutputs() = RealForecastReplay.verifyNumericOutputs(fixture, forecast(), now)

    @Test fun scenarioPartitionsAndWindowsRemainConsistentAcrossAllRealExports() {
        val original = listOf(
            Spec("paris_2026_12_08", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-08T07:23:45.496707Z", "2026-12-08T07:21:40.495Z"),
            Spec("paris_2026_12_08_v2", "Paris", "France", 48.85341, 2.3488, "Europe/Paris", "2026-12-08T08:12:24.133770Z", "2026-12-08T08:12:20.637Z"),
            Spec("marseille_2026_12_08", "Marseille", "France", 43.29695, 5.38107, "Europe/Paris", "2026-12-08T08:13:01.220389Z", "2026-12-08T08:12:59.835Z"))
        val counts = mutableMapOf<WeatherScenarioKind, Int>()
        var windows = 0
        var membersChecked = 0
        for (s in original + specs + v4Specs + v5Specs + v6Specs + v7Specs) {
            spec = s
            val f = forecast()
            for (shift in 0 until 240 step 12) {
                val start = now.plusSeconds(shift * 3600L)
                val all = WeatherScenarioBuilder.next12h(f, start, maxScenarios = Int.MAX_VALUE)
                if (all.isEmpty()) continue
                windows++
                val displayed = WeatherScenarioBuilder.next12h(f, start)
                val members = all.flatMap { it.members }
                assertEquals("$fixture $shift", members.size, members.map { it.model }.distinct().size)
                assertEquals(100, all.sumOf { checkNotNull(it.voteSharePercent) })
                assertEquals(all.take(3).map { it.members }, displayed.map { it.members })
                assertTrue(displayed.all { it.hiddenModelCount == all.drop(3).sumOf { group -> group.modelCount } })
                assertTrue(displayed.all { it.hiddenVariantCount == (all.size - 3).coerceAtLeast(0) })
                val weights = ForecastConsensus.familyBalancedWeights(members.map { it.model })
                val total = weights.values.sum()
                for (group in all) {
                    val id = "$fixture $shift ${group.kind}/${group.timing}"
                    counts[group.kind] = (counts[group.kind] ?: 0) + 1
                    assertEquals(group.members.size, group.modelCount)
                    assertEquals(members.size, group.totalModelCount)
                    assertEquals(members.map { ForecastConsensus.groupFor(it.model) }.distinct().size, group.totalFamilyCount)
                    assertEquals(group.members.map { ForecastConsensus.groupFor(it.model) }.distinct().size, group.familyCount)
                    val exactShare = group.members.sumOf { weights.getValue(it.model) } * 100.0 / total
                    assertTrue(id, kotlin.math.abs(checkNotNull(group.voteSharePercent) - exactShare) < 1.000001)
                    assertEquals(HourlySampling.anchor(f, start), group.startInstant)
                    fun expand(w: List<ScenarioWindow>) = w.flatMap { it.startOffset until it.endOffset }.toSet()
                    assertEquals(id, group.members.flatMap { it.hours }.filter { it.wet == true }.map { it.offset }.toSet(), expand(group.wetWindows))
                    assertEquals(id, group.members.flatMap { it.hours }.filter { it.event }.map { it.offset }.toSet(), expand(group.eventWindows))
                    assertEquals(id, group.members.flatMap { it.hours }.filter { it.condition == WeatherCondition.FOG }.map { it.offset }.toSet(), expand(group.fogWindows))
                    if (group.kind in setOf(WeatherScenarioKind.RAIN, WeatherScenarioKind.SHOWERS, WeatherScenarioKind.SNOW,
                        WeatherScenarioKind.FREEZING_RAIN, WeatherScenarioKind.THUNDERSTORM, WeatherScenarioKind.PRECIPITATION_UNCERTAIN)) {
                        assertTrue(id, group.eventWindows.isNotEmpty())
                        assertTrue(id, group.timing != WeatherScenarioTiming.NONE)
                    } else {
                        assertTrue(id, group.eventWindows.isEmpty())
                        assertEquals(id, WeatherScenarioTiming.NONE, group.timing)
                    }
                    val totals = mutableListOf<Double>()
                    for (member in group.members) {
                        membersChecked++
                        val source = f.seriesByModel.getValue(member.model).hourly
                        assertEquals((0 until 12).toList(), member.hours.map { it.offset })
                        val expected = member.hours.map { hour ->
                            val h = checkNotNull(group.startInstant).plusSeconds(hour.offset * 3600L)
                            val index = source.timestamps.indexOf(h)
                            val end = source.timestamps.indexOf(h.plusSeconds(3600))
                            val amount = if (index >= 0 && end >= 0) ForecastPhysicalLimits.precipitation(source.precipitation.getOrNull(end)) else null
                            assertEquals(id, amount, hour.precipitationMm)
                            amount
                        }
                        if (expected.all { it != null }) totals += expected.filterNotNull().sum()
                    }
                    assertEquals(id, totals.minOrNull(), group.precipitationMinMm)
                    assertEquals(id, totals.maxOrNull(), group.precipitationMaxMm)
                }
            }
        }
        assertEquals(560, windows)
        println("SCENARIO_REPLAY windows=$windows members=$membersChecked groups=${counts.values.sum()} kinds=$counts")
    }

    @Test fun v7ParisRetainsDistinctRainScenariosAndMiamiRetainsMinorityRain() {
        spec = v7Specs.first { it.name == "Paris" }
        val paris = WeatherScenarioBuilder.next12h(forecast(), now)
        assertEquals(listOf(WeatherScenarioTiming.THROUGHOUT, WeatherScenarioTiming.MIDDLE, WeatherScenarioTiming.EARLY),
            paris.map { it.timing })
        assertTrue(paris.all { it.kind == WeatherScenarioKind.RAIN })
        assertEquals(listOf(72, 21, 7), paris.map { it.voteSharePercent })
        assertEquals(listOf(ScenarioWindow(1, 4), ScenarioWindow(5, 7)), paris.last().eventWindows)
        spec = v7Specs.first { it.name == "Miami" }
        val miami = WeatherScenarioBuilder.next12h(forecast(), now)
        assertEquals(listOf(WeatherScenarioKind.CLEAR, WeatherScenarioKind.RAIN), miami.map { it.kind })
        assertEquals(listOf(88, 12), miami.map { it.voteSharePercent })
        assertTrue(miami.first().eventWindows.isEmpty())
        assertEquals(listOf(ScenarioWindow(2, 4)), miami.last().eventWindows)
    }

    @Test fun allFiveExportsPreserveNonTargetNumericOutputs() {
        val count = specs.sumOf { spec = it; verifyNumericOutputs() }
        assertEquals(85_000, count)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_v3 cases=$count")
    }

    @Test fun v4ToV6ExportsPreserveNumericAndTechnicalDecisions() {
        var numericCount = 0
        var conditionCount = 0
        for (s in v4Specs + v5Specs + v6Specs) {
            spec = s
            numericCount += verifyNumericOutputs()
            val f = forecast()
            val reference = rows("conditions")
            for (engine in ForecastEngine.entries) for (mode in DisplayMode.entries) {
                val modeKey = if (mode == DisplayMode.HOURLY) "hourlyTimeline" else "dailyTimeline"
                val expected = reference.filter { it["engine"] == engine.name && it["mode"] == modeKey }
                val actual = buildSimplifiedTimeline(f, mode, now, ForecastEngineContext(engine),
                    hourlyHorizonHours = 240, dailyHorizonDays = 10)
                assertEquals(expected.size, actual.size)
                for ((row, point) in expected.zip(actual)) {
                    conditionCount++
                    val d = checkNotNull(point.conditionDiagnostic)
                    val tag = "${s.name} $engine $mode ${row["key"]}"
                    assertEquals(tag, row["condition"], point.condition?.name ?: "NA")
                    assertEquals(tag, row["status"], d.status.name)
                    assertEquals(tag, row["occurrence"], d.precipitationEvidence.name)
                    assertEquals(tag, row["episodeCount"]?.toInt(), d.significantEpisodes.size)
                    val sun = row["sunHours"]?.toDoubleOrNull()
                    if (sun == null) assertNull(tag, point.estimatedSunHours)
                    else assertEquals(tag, sun, checkNotNull(point.estimatedSunHours), 1e-9)
                    if (point.condition?.isGenericPrecipitation == true) {
                        assertNull(tag, d.agreement)
                        assertNull(tag, d.agreementDetails?.nativeSupport)
                        assertNotNull(tag, d.agreementDetails?.parentConditionAgreement)
                    }
                }
            }
        }
        assertEquals(255_000, numericCount)
        assertEquals(15_000, conditionCount)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_v4_v6 cases=$numericCount")
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_v4_v6_conditions cases=$conditionCount")
    }

    @Test fun v7ExportsPreserveNumericAndTechnicalDecisions() {
        var numericCount = 0
        var conditionCount = 0
        for (s in v7Specs) {
            spec = s
            val f = forecast()
            numericCount += verifyNumericOutputs()
            val reference = rows("conditions")
            for (engine in ForecastEngine.entries) for (mode in DisplayMode.entries) {
                val expected = reference.filter { it["engine"] == engine.name && it["mode"] == (if (mode == DisplayMode.HOURLY) "hourlyTimeline" else "dailyTimeline") }
                val actual = buildSimplifiedTimeline(f, mode, now, ForecastEngineContext(engine), hourlyHorizonHours = 240, dailyHorizonDays = 10)
                assertEquals(expected.size, actual.size)
                for ((row, point) in expected.zip(actual)) {
                    val d = checkNotNull(point.conditionDiagnostic)
                    val tag = "${s.name} $engine ${row["key"]}"
                    assertEquals(tag, row["key"], point.instant?.toString() ?: point.date.toString())
                    assertEquals(tag, row["condition"], d.condition?.name ?: "NA")
                    assertEquals(tag, row["status"], d.status.name)
                    assertEquals(tag, row["precipitationEvidence"], d.precipitationEvidence.name)
                    assertEquals(tag, row["skySelectionReason"], d.skySelectionReason?.name ?: "NA")
                    assertEquals(tag, row["episodeCount"]?.toInt(), d.significantEpisodes.size)
                    val sun = row["sun"]?.toDoubleOrNull()
                    if (sun == null) assertNull(tag, point.estimatedSunHours)
                    else assertEquals(tag, sun, checkNotNull(point.estimatedSunHours), 1e-9)
                    val shares = row.getValue("skyShares").split(';').filter { it.isNotEmpty() }
                        .associate { it.substringBefore('=') to it.substringAfter('=').toDouble() }
                    assertEquals(tag, shares.keys, d.skyVoteShares.keys.map { it.name }.toSet())
                    d.skyVoteShares.forEach { (key, value) -> assertEquals(tag, shares.getValue(key.name), value, 1e-9) }
                    conditionCount++
                }
            }
        }
        assertEquals(85_000, numericCount)
        assertEquals(5_000, conditionCount)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_v7 cases=$numericCount")
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_v7_conditions cases=$conditionCount")
    }

    @Test fun v7PublicConditionsResolveAuditedCasesWithoutHidingHazards() {
        var zeroQualified = 0
        var drizzleReviewed = 0
        var drizzleGeneralized = 0
        var unresolvedResolved = 0
        var gustHidden = 0
        var thresholdClarified = 0
        for (s in v7Specs) {
            spec = s
            val f = forecast()
            val source = rows("conditions").associateBy { it.getValue("engine") to it.getValue("key") }
            for (engine in ForecastEngine.entries) {
                val context = ForecastEngineContext(engine)
                val hourly = buildSimplifiedTimeline(f, DisplayMode.HOURLY, now, context, hourlyHorizonHours = 240)
                val daily = buildSimplifiedTimeline(f, DisplayMode.DAILY, now, context, dailyHorizonDays = 10)
                val home = ForecastAggregates.next24h(f, now, true, context)
                for (i in 0 until 24) assertEquals(publicForecastCondition(home.conditions[i], home.conditionDiagnostics[i]), publicForecastCondition(hourly[i].condition, hourly[i].conditionDiagnostic))
                for (point in hourly + daily) {
                    val d = checkNotNull(point.conditionDiagnostic)
                    val public = publicForecastCondition(point.condition, d)
                    assertNotNull("${s.name} $engine ${point.instant ?: point.date}", public.condition)
                    if (d.condition?.isGenericPrecipitation == true && d.centralPrecipitationMm == 0.0 && d.coverage >= 0.75 && d.status != ConditionStatus.INCOMPLETE && d.status != ConditionStatus.UNAVAILABLE)
                        assertTrue(public.qualifier != PublicForecastQualifier.NORMAL)
                    if (engine == ForecastEngine.MULTI_CONSENSUS) {
                        val old = source.getValue(engine.name to (point.instant?.toString() ?: point.date.toString()))
                        val oldCondition = old["publicCondition"]?.takeUnless { it == "NA" }?.let(WeatherCondition::valueOf)
                        if (oldCondition == null) unresolvedResolved++
                        if (point.instant != null && oldCondition != null && !oldCondition.isSky && oldCondition != WeatherCondition.FOG &&
                            old["publicQualifier"] == "NORMAL" && point.precipitationMm == 0.0) {
                            zeroQualified++
                            assertTrue(public.qualifier != PublicForecastQualifier.NORMAL)
                        }
                        if (point.instant != null && oldCondition == WeatherCondition.DRIZZLE && (point.precipitationMm ?: 0.0) > 0.5) {
                            drizzleReviewed++
                            if (public.condition != WeatherCondition.DRIZZLE) drizzleGeneralized++
                            if (d.alternatives.any { it == WeatherCondition.RAIN || it == WeatherCondition.RAIN_SHOWERS || it == WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN })
                                assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, public.condition)
                        }
                        if (point.windKmh != null && point.windGustKmh != null && point.windKmh > point.windGustKmh) {
                            gustHidden++
                            assertNull(point.displayWindGustKmh)
                        }
                        if (point.precipitationPercent == 50 && (point.precipitationProbabilityRaw ?: 1.0) < 0.5) {
                            thresholdClarified++
                            assertEquals("<50%", point.displayPrecipitationLabel)
                        }
                    }
                }
                if (s.name == "Paris") {
                    val p = hourly.single { it.instant == Instant.parse("2026-12-13T05:00:00Z") }
                    val public = publicForecastCondition(p.condition, p.conditionDiagnostic)
                    assertEquals(WeatherCondition.OVERCAST, public.condition)
                    assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public.qualifier)
                    assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, public.secondaryCondition)
                }
                if (s.name == "Montreal") {
                    val p = hourly.single { it.instant == Instant.parse("2026-12-12T09:00:00Z") }
                    val public = publicForecastCondition(p.condition, p.conditionDiagnostic)
                    assertEquals(WeatherCondition.OVERCAST, public.condition)
                    assertEquals(WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN, public.secondaryCondition)
                    assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public.qualifier)
                }
            }
            val all = WeatherScenarioBuilder.next12h(f, now, Int.MAX_VALUE)
            assertEquals(100, all.sumOf { checkNotNull(it.voteSharePercent) })
            assertEquals(all.take(3).map { it.voteSharePercent }, WeatherScenarioBuilder.next12h(f, now).map { it.voteSharePercent })
            println("V7_SCENARIOS ${s.name} displayed=" + WeatherScenarioBuilder.next12h(f, now).map { it.kind to it.voteSharePercent } + " all=" + all.map { it.voteSharePercent })
        }
        assertEquals(10, zeroQualified)
        assertEquals(4, unresolvedResolved)
        assertEquals(49, drizzleReviewed)
        assertEquals(2, gustHidden)
        assertEquals(2, thresholdClarified)
        assertTrue(drizzleGeneralized > 0)
        println("V7_AUDIT zeroQualified=$zeroQualified unresolvedResolved=$unresolvedResolved drizzleReviewed=$drizzleReviewed drizzleGeneralized=$drizzleGeneralized gustHidden=$gustHidden thresholdClarified=$thresholdClarified")
    }

    @Test fun v6PublicDecisionsExplainSkyAndResolveResidualAmbiguities() {
        spec = v6Specs.first { it.name == "Montreal" }
        val current = ForecastAggregates.currentConditionDecision(forecast(), now)
        assertEquals(WeatherCondition.MAINLY_CLEAR, current.condition)
        assertEquals(WeatherCondition.CLEAR, current.skyCondition)
        assertEquals(SkySelectionReason.CLOUD_DEPARTURE, current.skySelectionReason)
        assertEquals(0.5, checkNotNull(current.skyVoteShares[WeatherCondition.CLEAR]), 1e-12)
        assertEquals(0.375, checkNotNull(current.skyVoteShares[WeatherCondition.MAINLY_CLEAR]), 1e-12)
        assertEquals(0.125, checkNotNull(current.skyVoteShares[WeatherCondition.OVERCAST]), 1e-12)
        var hourlyNull = 0
        var dailyNull = 0
        for (s in v6Specs) {
            spec = s
            val f = forecast()
            for (engine in ForecastEngine.entries) {
                val context = ForecastEngineContext(engine)
                val home = ForecastAggregates.next24h(f, now, true, context)
                val hourly = buildSimplifiedTimeline(f, DisplayMode.HOURLY, now, context, hourlyHorizonHours = 240)
                val daily = buildSimplifiedTimeline(f, DisplayMode.DAILY, now, context, dailyHorizonDays = 10)
                for (i in 0 until 24) {
                    val d = checkNotNull(hourly[i].conditionDiagnostic)
                    assertEquals("${s.name} $engine $i", publicForecastCondition(home.conditions[i], home.conditionDiagnostics[i]), publicForecastCondition(d.condition, d))
                    assertEquals("${s.name} $engine $i sky votes", home.conditionDiagnostics[i].skyVoteShares, d.skyVoteShares)
                    assertEquals(home.conditionDiagnostics[i].skySelectionReason, d.skySelectionReason)
                }
                for (p in hourly + daily) {
                    val d = checkNotNull(p.conditionDiagnostic)
                    if (d.skyVoteShares.isNotEmpty()) {
                        assertEquals(1.0, d.skyVoteShares.values.sum(), 1e-9)
                        assertTrue(d.skyVoteShares.keys.all { it.isSky })
                        assertTrue(d.skyVoteShares.values.all { it in 0.0..1.0 })
                    }
                }
                if (engine == ForecastEngine.MULTI_CONSENSUS) {
                    val unresolved = hourly.count { publicForecastCondition(it.condition, it.conditionDiagnostic).condition == null }
                    val dailyUnresolved = daily.count { publicForecastCondition(it.condition, it.conditionDiagnostic).condition == null }
                    hourlyNull += unresolved; dailyNull += dailyUnresolved
                    println("V6_PUBLIC ${s.name} hourlyNull=$unresolved dailyNull=$dailyUnresolved qualifiers=" + hourly.groupingBy { publicForecastCondition(it.condition, it.conditionDiagnostic).qualifier }.eachCount())
                    if (s.name == "Miami") {
                        assertEquals(0, unresolved)
                        val scenarios = WeatherScenarioBuilder.next12h(f, now)
                        assertEquals(1, scenarios.size)
                        assertTrue(scenarios.single().measurableWindows.isEmpty())
                    }
                    if (s.name == "Montreal") {
                        assertEquals(PublicForecastQualifier.VARIABLE_SKY, publicForecastCondition(daily.first().condition, daily.first().conditionDiagnostic).qualifier)
                        assertEquals(PublicForecastQualifier.VARIABLE_SKY, publicForecastCondition(daily.first().dayCondition, daily.first().dayConditionDiagnostic).qualifier)
                        assertTrue(checkNotNull(daily.first().conditionDiagnostic).periodSkyConditions.size >= 2)
                        val possibleSnow = hourly.filter { it.condition == WeatherCondition.SNOW && it.precipitationMm == 0.0 && (it.precipitationProbabilityRaw ?: 1.0) < 0.5 }
                        assertTrue(possibleSnow.isNotEmpty())
                        assertTrue(possibleSnow.all { publicForecastCondition(it.condition, it.conditionDiagnostic).qualifier == PublicForecastQualifier.PRECIPITATION_POSSIBLE })
                    }
                    if (s.name == "Kuala Lumpur") {
                        assertEquals(PublicForecastQualifier.PRECIPITATION_PROBABLE, publicForecastCondition(hourly.first().condition, hourly.first().conditionDiagnostic).qualifier)
                        assertTrue(daily.none { publicForecastCondition(it.condition, it.conditionDiagnostic).condition == WeatherCondition.DRIZZLE })
                    }
                }
            }
        }
        assertEquals("Residual public ambiguities in the five frozen v6 exports", 0, hourlyNull)
        assertEquals(0, dailyNull)
    }

    @Test fun v5PublicDecisionsResolveMiamiAndKualaLumpurWithoutChangingTechnicalVotes() {
        spec = v5Specs.first { it.name == "Miami" }
        val miami = forecast()
        val scenarios = WeatherScenarioBuilder.next12h(miami, now)
        assertTrue(scenarios.isNotEmpty())
        assertTrue(scenarios.all { it.kind in setOf(WeatherScenarioKind.CLEAR, WeatherScenarioKind.VARIABLE_SKY, WeatherScenarioKind.OVERCAST, WeatherScenarioKind.VEILED, WeatherScenarioKind.DRY_UNSPECIFIED) })
        assertTrue(scenarios.any { it.traceWindows.isNotEmpty() })
        assertEquals(6, scenarios.sumOf { it.modelCount })
        assertTrue(scenarios.all { it.measurableWindows.isEmpty() })
        val md = ForecastAggregates.currentConditionDecision(miami, now)
        assertEquals(WeatherCondition.CLEAR, publicForecastCondition(md.condition, md).condition)
        assertEquals(PublicForecastQualifier.TRACE_POSSIBLE, publicForecastCondition(md.condition, md).qualifier)
        println("V5 MIAMI scenarios=" + scenarios.map { it.kind to it.voteSharePercent })
        spec = v5Specs.first { it.name == "Kuala Lumpur" }
        val kl = forecast()
        val hourly = ForecastAggregates.next24h(kl, now, true)
        val first = hourly.conditionDiagnostics.first()
        assertEquals(ConditionStatus.AMBIGUOUS, first.status)
        assertEquals(PrecipitationEvidence.UNCERTAIN, first.precipitationEvidence)
        assertEquals(PublicForecastQualifier.PRECIPITATION_PROBABLE, publicForecastCondition(first.condition, first).qualifier)
        assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, publicForecastCondition(first.condition, first).condition)
        assertEquals(PublicForecastQualifier.PRECIPITATION_PROBABLE, publicForecastCondition(hourly.conditions[1], hourly.conditionDiagnostics[1]).qualifier)
        assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, publicForecastCondition(hourly.conditions[3], hourly.conditionDiagnostics[3]).qualifier)
        val daily = buildSimplifiedTimeline(kl, DisplayMode.DAILY, now, ForecastEngineContext.DEFAULT, dailyHorizonDays = 10)
        assertTrue(daily.any { publicForecastCondition(it.condition, it.conditionDiagnostic).qualifier == PublicForecastQualifier.VARIABLE_WITH_PRECIPITATION })
        for (s in v5Specs) {
            spec = s; val f = forecast()
            for (engine in ForecastEngine.entries) {
                val context = ForecastEngineContext(engine)
                val home = ForecastAggregates.next24h(f, now, true, context)
                val timeline = buildSimplifiedTimeline(f, DisplayMode.HOURLY, now, context)
                for (i in 0 until 24) assertEquals("${s.name} $engine $i", publicForecastCondition(home.conditions[i], home.conditionDiagnostics[i]), publicForecastCondition(timeline[i].condition, timeline[i].conditionDiagnostic))
            }
        }
    }

    @Test fun kualaLumpurV4SeparatesParentFromExactSubtypeAndOccurrence() {
        spec = v4Specs.first { it.name == "Kuala Lumpur" }
        val d = checkNotNull(buildSimplifiedTimeline(forecast(), DisplayMode.HOURLY, now,
            ForecastEngineContext.DEFAULT).first().conditionDiagnostic)
        assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, d.condition)
        assertEquals(ConditionStatus.ESTIMATED, d.status)
        assertNull(d.agreement)
        val detail = checkNotNull(d.agreementDetails)
        assertEquals(1.0, checkNotNull(detail.occurrenceAgreement), 1e-12)
        assertEquals(0.75, checkNotNull(detail.parentConditionAgreement), 1e-12)
        assertEquals(0.375, checkNotNull(detail.phaseAgreement), 1e-12)
        assertTrue(hasCorroboratedOccurrence(d))
        assertTrue(checkNotNull(detail.parentConditionAgreement) >= 0.75)
        assertEquals(ConditionVisualTreatment.NORMAL, conditionVisualTreatment(d.condition, d))
    }

    @Test fun v4DivergenceWarningsDoNotDisappearBehindHighGlobalScore() {
        spec = v4Specs.first { it.name == "Paris" }
        val paris = ConfidenceCalculator(EqualWeighting()).dayConfidence(forecast(), LocalDate.parse("2026-12-08"))
        assertTrue(DivergentForecastDimension.PRECIPITATION_OCCURRENCE in paris.strongDivergences)
        spec = v4Specs.first { it.name == "Kuala Lumpur" }
        val tropical = ConfidenceCalculator(EqualWeighting()).dayConfidence(forecast(), LocalDate.parse("2026-12-08"))
        assertEquals(DivergentForecastDimension.PRECIPITATION_AMOUNT, tropical.strongDivergences.first())
        assertTrue(DivergentForecastDimension.GUSTS in tropical.strongDivergences)
        assertTrue(DivergentForecastDimension.PRECIPITATION_TYPE in tropical.strongDivergences)
        val missing = DayConfidence(LocalDate.parse("2026-12-08"), null, null, null, null)
        assertTrue(missing.strongDivergences.isEmpty())
    }

    @Test fun allFiveExportsUseContainingSlotAndPreserveWetDryOccurrenceAndSolar() {
        for (s in specs) {
            spec = s; val f = forecast()
            val hourly = buildSimplifiedTimeline(f, DisplayMode.HOURLY, now, ForecastEngineContext.DEFAULT, hourlyHorizonHours = 240)
            val daily = buildSimplifiedTimeline(f, DisplayMode.DAILY, now, ForecastEngineContext.DEFAULT, dailyHorizonDays = 10)
            val aggregate = ForecastAggregates.next24h(f, now, true)
            assertEquals(s.name, hourly.first().instant, aggregate.startInstant)
            assertTrue(aggregate.startInstant <= now && now < aggregate.startInstant.plusSeconds(3600))
            for (i in 0 until 24) {
                assertEquals(s.name, hourly[i].condition, aggregate.conditions[i])
                assertEquals(hourly[i].temperatureC ?: Double.NaN, aggregate.temperatures[i] ?: Double.NaN, 1e-9)
            }
            for (p in hourly) {
                val d = checkNotNull(p.conditionDiagnostic)
                if (d.precipitationEvidence == PrecipitationEvidence.WET) assertNotNull(d.condition)
                if (d.condition == WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN || d.condition == WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN || d.condition == WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN) {
                    assertEquals(PrecipitationEvidence.WET, d.precipitationEvidence)
                    assertTrue(ConditionReason.PRECIPITATION_TYPE_DISAGREEMENT in d.reasons)
                    assertFalse(d.status == ConditionStatus.RELIABLE)
                }
                assertFalse(d.status == ConditionStatus.INCOMPLETE)
                if (p.solarSlotPhase == SolarSlotPhase.NIGHT) assertTrue((p.estimatedSunHours ?: 0.0) <= 1e-10)
            }
            assertEquals(10, daily.size)
            assertTrue(daily.all { it.estimatedSunHours != null })
            println("GLOBAL_REPLAY ${s.name} generic=" + hourly.count { it.condition?.name?.endsWith("UNCERTAIN") == true } +
                " ambiguous=" + hourly.count { it.conditionDiagnostic?.status == ConditionStatus.AMBIGUOUS } +
                " episodes=" + daily.sumOf { it.conditionDiagnostic?.significantEpisodes?.size ?: 0 })
        }
    }

    @Test fun tropicalMinorityDrizzleBecomesGenericWithoutChangingAmounts() {
        spec = specs.first { it.name == "Kuala Lumpur" }; val f = forecast()
        val at = Instant.parse("2026-12-08T09:00:00Z")
        val point = buildSimplifiedTimeline(f, DisplayMode.HOURLY, at, ForecastEngineContext.DEFAULT).first()
        assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, point.condition)
        assertEquals(2.6072439670508194, checkNotNull(point.precipitationMm), 1e-9)
        assertEquals(97, point.precipitationPercent)
        assertEquals(PrecipitationEvidence.WET, point.conditionDiagnostic?.precipitationEvidence)
        assertTrue(WeatherCondition.THUNDERSTORM in checkNotNull(point.conditionDiagnostic).alternatives)
    }

    @Test fun realMontrealSnowEpisodesRetainQuantitativeEvidence() {
        spec = specs.first { it.name == "Montreal" }; val f = forecast()
        val daily = buildSimplifiedTimeline(f, DisplayMode.DAILY, now, ForecastEngineContext.DEFAULT, dailyHorizonDays = 10)
        val snow = daily.flatMap { it.conditionDiagnostic?.significantEpisodes.orEmpty() }.filter { it.condition == WeatherCondition.SNOW }
        assertTrue(snow.isNotEmpty())
        for (e in snow) {
            assertTrue(e.minimumSupportingFamilies >= 2)
            assertTrue(e.minimumFamilySupport >= 0.5 - 1e-12)
            assertTrue(checkNotNull(e.conditionalWaterEquivalentMm) > 0)
            assertTrue(e.endExclusive > e.start)
        }
    }

    @Test fun sunriseAndSunsetUseWholeSlotNotOnlyItsStart() {
        val start = Instant.parse("2026-12-08T06:00:00Z")
        val window = ForecastSolarWindow(start.plusSeconds(1800), start.plusSeconds(10*3600+1800))
        assertEquals(SolarSlotPhase.SUNRISE_TRANSITION, solarSlotPhase(window, start))
        assertEquals(SolarSlotPhase.SUNSET_TRANSITION, solarSlotPhase(window, start.plusSeconds(10*3600)))
        assertEquals(SolarSlotPhase.NIGHT, solarSlotPhase(window, start.minusSeconds(3600)))
        assertEquals(SolarSlotPhase.DAY, solarSlotPhase(window, start.plusSeconds(3600)))
    }

    @Test fun episodesRequireIndependentFamiliesQuantitiesAndContinuity() {
        val date = LocalDate.parse("2026-12-08")
        val start = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
        fun fixture(models: List<WeatherModel>, codes: List<Int?>, amounts: List<Double?>): CityForecast {
            return CityForecast(City("episode-fixture", "Fixture", country = "France",
                latitude = 48.85, longitude = 2.35, timezone = "UTC"), models.associateWith { model ->
                ForecastSeries(model, HourlyForecast(
                    timestamps = List(5) { start.plusSeconds(it * 3600L) },
                    temperature2m = List(5) { 5.0 }, precipitation = amounts,
                    windSpeed10m = List(5) { 4.0 }, weatherCode = codes, cape = List(5) { 2000.0 }
                ), DailyForecast(listOf(date), listOf(5.0), listOf(5.0), listOf(1.0), listOf(4.0)))
            })
        }
        val independent = listOf(WeatherModel.ECMWF, WeatherModel.GFS)
        val siblings = listOf(WeatherModel.ECMWF, WeatherModel.ECMWF_AIFS)
        val amounts = listOf(0.0, 0.4, null, 0.6, 0.0)
        val codes = listOf(3, 95, 95, 95, 3)
        val episodes = fixture(independent, codes, amounts).precipitationEpisodes(date, java.time.ZoneOffset.UTC)
            .filter { it.condition == WeatherCondition.THUNDERSTORM }
        assertEquals(2, episodes.size)
        assertEquals(start, episodes[0].start)
        assertEquals(start.plusSeconds(3600), episodes[0].endExclusive)
        assertEquals(start.plusSeconds(7200), episodes[1].start)
        assertEquals(0.6, checkNotNull(episodes[1].conditionalWaterEquivalentMm), 1e-12)
        assertTrue(fixture(siblings, codes, amounts).precipitationEpisodes(date, java.time.ZoneOffset.UTC).isEmpty())
        assertTrue(fixture(independent, List(5) { 3 }, amounts).precipitationEpisodes(date, java.time.ZoneOffset.UTC)
            .none { it.condition == WeatherCondition.THUNDERSTORM })
        assertTrue(fixture(independent, codes, List(5) { 0.0 }).precipitationEpisodes(date, java.time.ZoneOffset.UTC).isEmpty())
    }

    @Test fun tropicalOverallConvergenceIncludesAmountGustAndNativeWetType() {
        spec = specs.first { it.name == "Kuala Lumpur" }
        val d = ConfidenceCalculator(EqualWeighting()).dayConfidence(forecast(), LocalDate.parse("2026-12-08"))
        assertEquals(96, d.overallPercent)
        assertEquals(100, d.occurrenceConvergencePercent)
        assertEquals(0, d.precipitation?.amountConvergencePercent)
        assertEquals(11, d.intensityConvergencePercent)
        assertNotNull(d.dailyWetTypeConvergencePercent)
        assertTrue(checkNotNull(d.comprehensiveConvergencePercent) < 80)
        println("GLOBAL_CONVERGENCE Kuala Lumpur legacy=${d.overallPercent} comprehensive=${d.comprehensiveConvergencePercent} type=${d.dailyWetTypeConvergencePercent}")
    }

}
