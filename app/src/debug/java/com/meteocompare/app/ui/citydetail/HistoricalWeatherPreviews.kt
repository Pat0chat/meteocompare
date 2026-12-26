package com.meteocompare.app.ui.citydetail

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.LocalDate

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HistoricalDayPreview() {
    MeteoCompareTheme(dynamicColor = false) {
        val date = LocalDate.of(2026, 12, 10)
        HistoricalDayColumn(date, HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE,
            12.0, 7.0, 2.0, 20.0, 30.0, 7200.0, 61), 92.dp, today = date.plusDays(1)) {}
    }
}

@Preview(showBackground = true)
@Preview(showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HistoricalVerificationPreview() {
    MeteoCompareTheme(dynamicColor = false) {
        val date = LocalDate.of(2026, 12, 10)
        val day = HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, 12.0, 7.0, 2.0)
        val report = HistoricalDayReport(date.toString(), day, listOf(HistoricalPair("GFS", "TEMPERATURE", date.toString(), 1,
            14.0, 12.0, 0, referenceSource = HistoricalSource.ARCHIVE_REFERENCE),
            HistoricalPair("ECMWF_IFS", "TEMPERATURE", date.toString(), 1, 10.5, 12.0, 0,
                referenceSource = HistoricalSource.ARCHIVE_REFERENCE)),
            listOf(HistoricalSnapshot("GFS", "TEMPERATURE", date.toString(), 0, 15.0),
                HistoricalSnapshot("GFS", "TEMPERATURE", date.toString(), 86400000L, 14.0)),
            listOf(HistoricalAccuracy("GFS", "TEMPERATURE", 5, 1.2, 0.3)), emptyList(), 1)
        HistoricalVerificationDialog(HistoryUiState(days = listOf(day), selected = date, report = report), {}, {}, {}, {}, "Europe/Paris")
    }
}
