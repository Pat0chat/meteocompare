package com.meteocompare.app.domain.usecase

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Test

// Independent straightforward reference: sort unique rows and check continuous
// daylight intervals. Use native duration in seconds, and constrain the
// proxy by the integral of a bounded irradiance signal.
internal fun referenceSolar(
    sunrise: Instant, sunset: Instant, timestamps: List<Instant>, cloudCover: List<Int?>,
    cloudCoverLow: List<Int?> = emptyList(), cloudCoverMid: List<Int?> = emptyList(),
    cloudCoverHigh: List<Int?> = emptyList(), sunshineDuration: List<Double?> = emptyList(),
    directNormalIrradiance: List<Double?> = emptyList()
): SunshineEstimate? {
    val day = sunset.epochSecond - sunrise.epochSecond
    if (day !in 1..86400) return null
    val first = timestamps.withIndex().groupBy { it.value }.toSortedMap()
    var edge = sunrise.epochSecond
    var seconds = 0.0
    val sources = mutableSetOf<SunshineSource>()
    for ((start, rows) in first) {
        val a = maxOf(start.epochSecond, sunrise.epochSecond)
        val b = minOf(start.epochSecond + 3600, sunset.epochSecond)
        if (b <= a) continue
        if (a != edge) return null
        val duration = (b-a).toDouble()
        val i = rows.first().index
        val j = first[start.plusSeconds(3600)]?.last()?.index
        val native = j?.let { sunshineDuration.getOrNull(it) }?.takeIf { it in 0.0..3600.0 }
        if (native != null) {
            seconds += minOf(native, duration)
            sources += SunshineSource.MODEL_DURATION
        } else {
            val layers = listOf(cloudCoverLow, cloudCoverMid, cloudCoverHigh).map { it.getOrNull(i) }
            val layerPrior = if (layers.all { it != null && it in 0..100 })
                layers.zip(listOf(.95,.80,.40)).fold(1.0) { acc,(cloud,coefficient) -> acc * (1.0 - cloud!! * coefficient / 100) }
                else null
            val prior = layerPrior ?: cloudCover.getOrNull(i)?.takeIf { it in 0..100 }?.let { (100-it)/100.0 }
            val irradiance = j?.let { directNormalIrradiance.getOrNull(it) }?.takeIf { it in 0.0..1500.0 }
            val energy = irradiance?.times(3600)?.takeIf { it <= 1500 * duration }
            if (energy != null) {
                val minSeconds = maxOf(0.0, (energy - 120 * duration) / 1380)
                val maxSeconds = minOf(duration, energy / 120)
                seconds += (prior?.times(duration) ?: (minSeconds+maxSeconds)/2).coerceIn(minSeconds,maxSeconds)
                sources += SunshineSource.DIRECT_RADIATION
            } else {
                seconds += (prior ?: return null) * duration
                sources += if (layerPrior != null) SunshineSource.CLOUD_LAYERS else SunshineSource.TOTAL_CLOUD
            }
        }
        edge = b
    }
    if (edge != sunset.epochSecond) return null
    return SunshineEstimate(seconds / 3600, sources)
}

private data class Input(val times:List<Instant>,val clouds:List<Int?>,val low:List<Int?>,val mid:List<Int?>,val high:List<Int?>,val sun:List<Double?>,val dni:List<Double?>,val rise:Instant,val set:Instant) {
    fun old()=referenceSolar(rise,set,times,clouds,low,mid,high,sun,dni)
    fun candidate()=estimateCloudAdjustedDaylightDetails(rise,set,times,clouds,low,mid,high,sun,dni)
}

class SolarWindowEquivalenceTest {
    @Test fun sixHundredSolarWindowsMatchIndependentPhysicalReference() {
        val rng=Random(1251)
        val zones=listOf("UTC","Europe/Paris","Asia/Kathmandu","Australia/Lord_Howe","Pacific/Kiritimati","America/St_Johns")
        val dates=listOf(LocalDate.of(2028,2,29),LocalDate.of(2026,3,29),LocalDate.of(2026,10,25),LocalDate.of(2026,10,4),LocalDate.of(2026,12,31))
        repeat(600) { i ->
            val start=dates[i%dates.size].atStartOfDay(ZoneId.of(zones[i%zones.size])).toInstant()
            val raw=(0..240).map { start.plusSeconds(it*3600L).plusNanos(if (i%7==0) 500 else 0) }
            val times=raw.filter { i%5!=0 || rng.nextInt(10)!=0 }.toMutableList()
            if(i%3==0) times.addAll(times.take(12))
            if(i%4==0) times.shuffle(rng) else times.sort()
            val n=times.size
            fun clouds()=List<Int?>(n) { if(rng.nextInt(5)==0) null else rng.nextInt(-5,106) }
            val rise=start.plusSeconds((i%8)*3600L+13*60+17).plusNanos(300)
            val set=rise.plusSeconds((5+i%14)*3600L+29*60)
            val input=Input(times,clouds(),if(i%2==0) clouds() else emptyList(),clouds(),clouds(),
                if(i%3==0) emptyList() else List<Double?>(n) { if(rng.nextInt(4)==0) null else rng.nextDouble(-100.0,3800.0) },
                if(i%5==0) emptyList() else List<Double?>(n) { if(rng.nextInt(4)==0) null else rng.nextDouble(-10.0,1600.0) },rise,set)
            val expected = input.old()
            val actual = input.candidate()
            check((expected == null) == (actual == null)) { "solar coverage case $i" }
            if (expected != null && actual != null) {
                check(kotlin.math.abs(expected.hours - actual.hours) <= 1e-9) { "solar duration case $i" }
                check(expected.sources == actual.sources && !actual.extrapolated) { "solar provenance case $i" }
            }
        }
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=solar_v1251 cases=600")
    }
}
