package com.meteocompare.app.domain.usecase

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.random.Random
import org.junit.Test

// Frozen v1.25.0 reference (linear scan), independent of the production fast path.
private data class ReferenceSunshineFraction(val fraction: Double, val source: SunshineSource)

private fun sunshineFractionWithSource(
    totalCloud: Int?, lowCloud: Int?, midCloud: Int?, highCloud: Int?,
    sunshineSeconds: Double?, directNormalWm2: Double?
): ReferenceSunshineFraction? {
    val seconds = sunshineSeconds?.takeIf { it.isFinite() && it in 0.0..3600.0 }
    if (seconds != null) return ReferenceSunshineFraction(seconds / 3600.0, SunshineSource.MODEL_DURATION)

    // Neither high-cloud transmissivity nor hourly MEAN irradiance tells us
    // how many minutes passed the direct-sunshine threshold when cloud cover
    // is nearly total. A high DNI can still support the VEILED condition, but
    // only sunshine_duration is a defensible source for a minute count here.
    if (totalCloud != null && totalCloud in 90..100) return null

    val dni = directNormalWm2?.takeIf { it.isFinite() && it in 0.0..1500.0 }
    if (dni != null) {
        // Hour-averaged DNI cannot yield the exact number of sunny seconds.
        // This deliberately smooth proxy should not be called a WMO sunshine measurement.
        return ReferenceSunshineFraction(((dni - 120.0) / 250.0).coerceIn(0.0, 1.0), SunshineSource.DIRECT_RADIATION)
    }

    val low = lowCloud?.takeIf { it in 0..100 }
    val mid = midCloud?.takeIf { it in 0..100 }
    val high = highCloud?.takeIf { it in 0..100 }
    if (low != null && mid != null && high != null && totalCloud in 0..100) {
        // Approximate optical attenuation: high clouds are usually more translucent
        // than low/middle clouds, but their exact thickness is unknown to the model.
        return ReferenceSunshineFraction(((1 - 0.95 * low / 100.0) *
            (1 - 0.80 * mid / 100.0) *
            (1 - 0.40 * high / 100.0)).coerceIn(0.0, 1.0), SunshineSource.CLOUD_LAYERS)
    }
    return totalCloud?.takeIf { it in 0..100 }?.let { ReferenceSunshineFraction((100 - it) / 100.0, SunshineSource.TOTAL_CLOUD) }
}

/**
 * Cover the daylight interval using one unique hourly value per physical hour.
 * Cloud at timestamp t describes [t,t+1h), but Open-Meteo sunshine_duration
 * and DNI at t+1 describe the PRECEDING hour, so we explicitly align t+1.
 * Reject <50% daylight coverage and substantial overcast hours without
 * solar evidence rather than extrapolating sunny samples across unknown sky.
 */
internal fun referenceSolar(
    sunrise: Instant,
    sunset: Instant,
    timestamps: List<Instant>,
    cloudCover: List<Int?>,
    cloudCoverLow: List<Int?> = emptyList(),
    cloudCoverMid: List<Int?> = emptyList(),
    cloudCoverHigh: List<Int?> = emptyList(),
    sunshineDuration: List<Double?> = emptyList(),
    directNormalIrradiance: List<Double?> = emptyList()
): SunshineEstimate? {
    if (sunset <= sunrise) return null
    val daylightSeconds = (sunset.epochSecond - sunrise.epochSecond).toDouble()
    if (daylightSeconds <= 0.0 || daylightSeconds > 24.0 * 3600.0) return null
    val indices = timestamps.withIndex().associate { it.value to it.index }
    var coveredSeconds = 0.0
    var sunnySeconds = 0.0
    val sources = linkedSetOf<SunshineSource>()
    var unknownOvercastSeconds = 0.0
    val seen = hashSetOf<Instant>()
    for (i in timestamps.indices) {
        val start = timestamps[i]
        if (!seen.add(start)) continue
        val end = start.plusSeconds(3600)
        val overlap = max(0L, minOf(end.epochSecond, sunset.epochSecond) -
            maxOf(start.epochSecond, sunrise.epochSecond)).toDouble()
        if (overlap <= 0.0) continue
        val next = indices[start.plusSeconds(3600)]
        val fraction = sunshineFractionWithSource(
            cloudCover.getOrNull(i), cloudCoverLow.getOrNull(i),
            cloudCoverMid.getOrNull(i), cloudCoverHigh.getOrNull(i),
            next?.let { sunshineDuration.getOrNull(it) },
            next?.let { directNormalIrradiance.getOrNull(it) }
        )
        if (fraction == null) {
            if (cloudCover.getOrNull(i) in 90..100) unknownOvercastSeconds += overlap
            continue
        }
        coveredSeconds += overlap
        sunnySeconds += overlap * fraction.fraction
        sources += fraction.source
    }
    // Extrapolating sunny samples into hours where nearly all the sky is
    // covered but opacity is unknown is particularly misleading. Those hours
    // need actual solar data to justify any reported daily sunshine duration.
    if (unknownOvercastSeconds >= daylightSeconds * 0.20) return null
    if (coveredSeconds < daylightSeconds * 0.5) return null
    return SunshineEstimate(
        (daylightSeconds / 3600.0 * sunnySeconds / coveredSeconds).coerceIn(0.0, 24.0),
        sources.toSet(), coveredSeconds < daylightSeconds
    )
}

private data class Input(val times:List<Instant>,val clouds:List<Int?>,val low:List<Int?>,val mid:List<Int?>,val high:List<Int?>,val sun:List<Double?>,val dni:List<Double?>,val rise:Instant,val set:Instant) {
    fun old()=referenceSolar(rise,set,times,clouds,low,mid,high,sun,dni)
    fun candidate()=estimateCloudAdjustedDaylightDetails(rise,set,times,clouds,low,mid,high,sun,dni)
}

class SolarWindowEquivalenceTest {
    @Test fun sixHundredSolarWindowsMatchV1250() {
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
            check(input.old()==input.candidate()) { "solar case $i" }
        }
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=solar_v1251 cases=600")
    }
}
