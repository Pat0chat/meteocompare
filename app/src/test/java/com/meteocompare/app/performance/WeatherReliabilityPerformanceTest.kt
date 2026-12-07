package com.meteocompare.app.performance

import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import org.junit.Test
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.domain.usecase.*
import java.time.*
import java.lang.management.ManagementFactory
import com.sun.management.ThreadMXBean
import kotlin.system.measureNanoTime
/** Optional same-input JVM benchmark, not an Android macrobenchmark. */
class WeatherReliabilityPerformanceTest {
@Volatile private var sink: Any? = null
@Test fun measureIdenticalForecastWorkloads() {
 if (System.getenv("METEOCOMPARE_RELIABILITY_PERF") != "1") return
 val date=LocalDate.of(2026,6,20); val start=date.atStartOfDay(ZoneOffset.UTC).toInstant(); val dates=List(10){date.plusDays(it.toLong())}; val times=List(241){start.plusSeconds(it*3600L)}
 val models=listOf(WeatherModel.GFS,WeatherModel.ECMWF,WeatherModel.ICON_GLOBAL,WeatherModel.ICON_EU,WeatherModel.ARPEGE_EUROPE)
 val f=CityForecast(City("fixture","Fixture",country="FR",latitude=48.8,longitude=2.3,timezone="UTC"),models.mapIndexed{m,model -> model to ForecastSeries(model,HourlyForecast(times,List(241){20.0+m},List(241){if((it+m)%5==0)1.0 else 0.0},List(241){10.0},weatherCode=List(241){if((it+m)%5==0)61 else 3},cloudCover=List(241){(it*7+m*10)%101},sunshineDuration=List(241){if(it%3==0)1800.0 else null},directNormalIrradiance=List(241){300.0},precipitationProbability=List(241){if((it+m)%5==0)80 else 10}),DailyForecast(dates,List(10){25.0},List(10){15.0},List(10){3.0},List(10){15.0},sunrise=dates.map{it.atTime(6,30).toInstant(ZoneOffset.UTC)},sunset=dates.map{it.atTime(18,30).toInstant(ZoneOffset.UTC)}))}.toMap())
 val bean=ManagementFactory.getThreadMXBean() as ThreadMXBean
 bean.isThreadAllocatedMemoryEnabled=true
 val workloads=listOf("solar_10d" to {dates.map { estimatedSunshineHours(f,it) }},"conditions_24h" to {ForecastAggregates.next24h(f,start,includeConditions=true)},"timeline_10d" to {buildSimplifiedTimeline(f,DisplayMode.DAILY,start,dailyHorizonDays=10)})
 for ((name,op) in workloads) {
  val batch=if(name=="timeline_10d") 10 else 40
  repeat(10){repeat(batch){sink=op()}}
  repeat(12){i-> val b=bean.currentThreadAllocatedBytes; val n=measureNanoTime { repeat(batch){sink=op()} }; val a=bean.currentThreadAllocatedBytes-b; println("$name\t$i\t$batch\t$n\t$a") }
 }
}
}
