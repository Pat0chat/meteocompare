package com.meteocompare.app.data.remote

import com.meteocompare.app.data.remote.dto.ElevationDto
import retrofit2.http.GET
import retrofit2.http.Query

/** Open-Meteo terrain elevation (Copernicus 90 m), used to pick a calibration station. */
interface ElevationApi {
    @GET("v1/elevation")
    suspend fun getElevation(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double
    ): ElevationDto
}
