package com.meteocompare.app.ui.citydetail

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meteocompare.app.data.repository.HistoricalWeatherRepository
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.repository.UserPreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal enum class HistoryMode { HISTORICAL_WEATHER, PAST_FORECASTS }

internal data class HistoryUiState(
    val count: Int = 5,
    val days: List<HistoricalDay> = emptyList(),
    val loading: Boolean = false,
    val selected: LocalDate? = null,
    val report: HistoricalDayReport? = null,
    val lead: Int = 1,
    val reportLoading: Boolean = false,
    val failed: Boolean = false,
    val mode: HistoryMode = HistoryMode.HISTORICAL_WEATHER,
    val forecasts: List<PastForecastSnapshot> = emptyList(),
    val boundCity: City? = null,
    val boundDate: LocalDate? = null,
    val comparisonAttempted: Boolean = false,
    val comparisonFailed: Boolean = false
)

@HiltViewModel
class HistoricalWeatherViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: HistoricalWeatherRepository,
    private val preferences: UserPreferencesRepository
) : ViewModel() {
    private val settings = context.getSharedPreferences("weather_history_ui", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(HistoryUiState(count = settings.getInt("days", 5).takeIf { it in listOf(0, 3, 5) } ?: 5,
        mode = HistoryMode.entries.firstOrNull { it.name == settings.getString("mode", null) } ?: HistoryMode.HISTORICAL_WEATHER))
    internal val state = _state.asStateFlow()
    private var city: City? = null
    private var requestedDate: LocalDate? = null
    private var loadJob: Job? = null
    private var reportJob: Job? = null
    private var archiveJob: Job? = null
    private var reportContext: HistoricalWeatherRepository.ReportContext? = null
    private val reports = mutableMapOf<Int, HistoricalDayReport>()
    private val loadedAt = mutableMapOf<HistoryMode, Long>()
    private val loadedCount = mutableMapOf<HistoryMode, Int>()
    private var historyVisible = false
    private var explicitLoad = false

    private fun invalidateReports() {
        reportJob?.cancel()
        reportJob = null
        reportContext = null
        reports.clear()
    }

    /** Cancel UI-owned work when the daily timeline leaves composition or the app stops. */
    fun pause() {
        historyVisible = false
        stopWork()
    }

    fun onStop() = stopWork()
    fun onStart() { if (historyVisible) load() }
    fun visible() { historyVisible = true; load() }
    fun hidden() {
        historyVisible = false
        if (!explicitLoad && _state.value.selected == null && loadJob?.isActive == true) {
            loadJob?.cancel(); loadJob = null
            _state.value = _state.value.copy(loading = false)
        }
    }

    private fun stopWork() {
        loadJob?.cancel(); loadJob = null
        archiveJob?.cancel(); archiveJob = null
        invalidateReports()
        _state.value = _state.value.copy(loading = false, reportLoading = false, selected = null, report = null, comparisonAttempted = false, comparisonFailed = false)
    }

    fun bind(value: City, today: LocalDate) {
        val old = city
        val sameLocation = old != null && old.id == value.id && old.latitude == value.latitude &&
            old.longitude == value.longitude && old.timezone == value.timezone
        if (sameLocation && requestedDate == today) { city = value; _state.value = _state.value.copy(boundCity = value); return }
        stopWork()
        city = value; requestedDate = today
        loadedAt.clear(); loadedCount.clear()
        _state.value = HistoryUiState(count = _state.value.count, mode = _state.value.mode, boundCity = value, boundDate = today)
        if (historyVisible) load()
    }
    fun setCount(count: Int) {
        require(count in listOf(0, 3, 5))
        if (_state.value.count == count) return
        stopWork()
        settings.edit().putInt("days", count).apply()
        val dates = requestedDate?.let { historicalDates(it, count).toSet() }.orEmpty()
        val isoDates = dates.map(LocalDate::toString).toSet()
        _state.value = _state.value.copy(count = count, days = _state.value.days.filter { it.date in isoDates },
            forecasts = _state.value.forecasts.filter { it.point.date in dates }, failed = false)
        loadedAt.clear(); loadedCount.clear()
        // Changing the duration recreates the scroll state at Today. Let the
        // visibility observer decide whether history is actually needed.
        historyVisible = false
    }
    internal fun setMode(mode: HistoryMode) {
        if (_state.value.mode == mode) return
        stopWork()
        settings.edit().putString("mode", mode.name).apply()
        _state.value = _state.value.copy(mode = mode, failed = false)
        if (historyVisible) load()
    }
    fun load(explicit: Boolean = false) {
        val target = city ?: return
        val count = _state.value.count
        val mode = _state.value.mode
        val today = requestedDate ?: return
        if (count == 0 || loadJob?.isActive == true || archiveJob?.isActive == true) return
        // Scrolling across the boundary repeatedly must not reread disk and Room every time.
        if (!explicit && loadedCount[mode] == count && (mode == HistoryMode.PAST_FORECASTS ||
            loadedAt[mode]?.let { SystemClock.elapsedRealtime() - it in 0 until 120_000L } == true)) return
        explicitLoad = explicit
        loadJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, failed = false)
            try {
                if (mode == HistoryMode.PAST_FORECASTS) {
                    val snapshots = PastForecastStore.days(context, target, today, count)
                    coroutineContext.ensureActive()
                    loadedCount[mode] = count; loadedAt[mode] = SystemClock.elapsedRealtime()
                    _state.value = _state.value.copy(forecasts = snapshots, loading = false)
                    return@launch // strictly local: no weather repository or network access
                }
                val allow = explicit || preferences.observeRefreshInterval().first() != RefreshInterval.MANUAL
                val requested = historicalDates(today, count).map(LocalDate::toString).toSet()
                val days = repository.days(target, count, allow, boundToday = today).filter { it.date in requested }
                coroutineContext.ensureActive()
                val changed = explicit || days != _state.value.days
                loadedCount[mode] = count; loadedAt[mode] = SystemClock.elapsedRealtime()
                if (changed) invalidateReports()
                _state.value = _state.value.copy(days = days, loading = false, failed = days.isEmpty(), report = if (changed) null else _state.value.report)
                if (_state.value.selected != null && (changed || _state.value.report == null)) refreshReport()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                _state.value = _state.value.copy(loading = false, failed = true)
                if (mode == HistoryMode.HISTORICAL_WEATHER && _state.value.selected != null && _state.value.report == null) refreshReport()
            }
        }
    }
    fun select(date: LocalDate) {
        if (date !in historicalDates(requestedDate ?: return, _state.value.count) || _state.value.selected == date) return
        archiveJob?.cancel(); archiveJob = null
        invalidateReports()
        _state.value = _state.value.copy(selected = date, report = null, failed = if (_state.value.mode == HistoryMode.PAST_FORECASTS) _state.value.failed else false, reportLoading = false, comparisonAttempted = false, comparisonFailed = false)
        if (_state.value.mode == HistoryMode.PAST_FORECASTS) {
            load()
            return
        }
        // If a visibility-triggered load is already running, let it supply the common input first.
        if (loadJob?.isActive != true && _state.value.days.none { it.date == date.toString() }) load()
        if (loadJob?.isActive != true) refreshReport()
    }
    /** Explicit local comparison only: never fetch a reference while in Past forecasts. */
    fun compareCached() {
        val current = _state.value
        if (current.mode != HistoryMode.PAST_FORECASTS || current.selected == null || current.reportLoading || (current.comparisonAttempted && !current.comparisonFailed) ||
            current.forecasts.none { it.point.date == current.selected }) return
        val target = city ?: return
        val date = current.selected
        val today = requestedDate ?: return
        val requested = historicalDates(today, current.count).map(LocalDate::toString).toSet()
        reportJob?.cancel()
        reportJob = viewModelScope.launch {
            _state.value = _state.value.copy(reportLoading = true, comparisonFailed = false)
            try {
                val cached = repository.days(target, current.count, allowNetwork = false, boundToday = today).filter { it.date in requested && it.hasData }
                coroutineContext.ensureActive()
                if (_state.value.selected != date || _state.value.mode != HistoryMode.PAST_FORECASTS) return@launch
                _state.value = _state.value.copy(days = (cached + _state.value.days).distinctBy { it.date },
                    reportLoading = false, comparisonAttempted = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(reportLoading = false, comparisonAttempted = true, comparisonFailed = true) }
        }
    }
    fun dismiss() {
        archiveJob?.cancel(); archiveJob = null
        invalidateReports()
        _state.value = _state.value.copy(selected = null, report = null, reportLoading = false, comparisonAttempted = false, comparisonFailed = false)
        if (!historyVisible) hidden()
    }
    fun setLead(lead: Int) {
        if (lead !in 1..7 || lead == _state.value.lead) return
        _state.value = _state.value.copy(lead = lead, report = null)
        if (archiveJob?.isActive != true && loadJob?.isActive != true) refreshReport()
    }
    private fun refreshReport() {
        if (_state.value.mode != HistoryMode.HISTORICAL_WEATHER) return
        val target = city ?: return
        val date = _state.value.selected ?: return
        val lead = _state.value.lead
        reportJob?.cancel()
        reports[lead]?.let {
            _state.value = _state.value.copy(report = it, reportLoading = false)
            return
        }
        reportJob = viewModelScope.launch {
            _state.value = _state.value.copy(reportLoading = true)
            try {
                val input = reportContext ?: repository.prepareReport(target, date, _state.value.days.firstOrNull { it.date == date.toString() }).also {
                    coroutineContext.ensureActive()
                    reportContext = it
                }
                val report = repository.report(input, lead)
                coroutineContext.ensureActive()
                reports[lead] = report
                _state.value = _state.value.copy(report = report, reportLoading = false)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(reportLoading = false, failed = true) }
        }
    }
    /** Explicit archive request, reusing the existing calibration ingestion. */
    fun fetchArchived(days: Int) {
        if (_state.value.mode != HistoryMode.HISTORICAL_WEATHER) return
        val target = city ?: return
        if (_state.value.selected == null || archiveJob?.isActive == true || loadJob?.isActive == true) return
        invalidateReports()
        archiveJob = viewModelScope.launch {
            _state.value = _state.value.copy(reportLoading = true, failed = false)
            try {
                repository.fetchArchived(target, preferences.observeEnabledModels().first(), days.coerceIn(7, 30))
                // The wider archive may also have completed the displayed reference.
                val today = requestedDate ?: return@launch
                val requested = historicalDates(today, _state.value.count).map(LocalDate::toString).toSet()
                val display = repository.days(target, _state.value.count, allowNetwork = false, boundToday = today).filter { it.date in requested }
                coroutineContext.ensureActive()
                _state.value = _state.value.copy(days = display)
                refreshReport()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(reportLoading = false, failed = true) }
        }
    }
}
