package com.meteocompare.app.data.remote

import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Worldwide METAR archive of the Iowa Environmental Mesonet (Iowa State
 * University), free and keyless. Only the station's ICAO identifier is sent,
 * never the city's position.
 *
 * CSV response `station,valid,tmpc` in UTC; `report_type=3` keeps routine
 * reports only, like the test bench (`scripts/backtest/sources.py`).
 */
interface MetarArchiveApi {
    @GET("cgi-bin/request/asos.py?data=tmpc&tz=Etc/UTC&format=onlycomma&latlon=no&missing=M&trace=T&report_type=3")
    suspend fun hourly(
        @Query("station") station: String,
        @Query("year1") startYear: Int,
        @Query("month1") startMonth: Int,
        @Query("day1") startDay: Int,
        /** End bound, excluded by IEM. */
        @Query("year2") endYear: Int,
        @Query("month2") endMonth: Int,
        @Query("day2") endDay: Int
    ): ResponseBody
}
