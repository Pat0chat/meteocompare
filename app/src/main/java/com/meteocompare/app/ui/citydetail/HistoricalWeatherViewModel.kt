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

internal data class HistoryUiState(
    val count: Int = 5,
    val days: List<HistoricalDay> = emptyList(),
    val loading: Boolean = false,
    val selected: LocalDate? = null,
    val report: HistoricalDayReport? = null,
    val lead: Int = 1,
    val reportLoading: Boolean = false,
    val failed: Boolean = false
)

@HiltViewModel
class HistoricalWeatherViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: HistoricalWeatherRepository,
    private val preferences: UserPreferencesRepository
) : ViewModel() {
    private val settings = context.getSharedPreferences("weather_history_ui", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(HistoryUiState(count = settings.getInt("days", 5).takeIf { it in listOf(0, 3, 5) } ?: 5))
    internal val state = _state.asStateFlow()
    private var city: City? = null
    private var requestedDate: LocalDate? = null
    private var loadJob: Job? = null
    private var reportJob: Job? = null
    private var archiveJob: Job? = null
    private var reportContext: HistoricalWeatherRepository.ReportContext? = null
    private val reports = mutableMapOf<Int, HistoricalDayReport>()
    private var loadedAt: Long? = null
    private var loadedCount: Int? = null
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
        _state.value = _state.value.copy(loading = false, reportLoading = false, selected = null, report = null)
    }

    fun bind(value: City, today: LocalDate) {
        val old = city
        val sameLocation = old != null && old.id == value.id && old.latitude == value.latitude &&
            old.longitude == value.longitude && old.timezone == value.timezone
        if (sameLocation && requestedDate == today) { city = value; return }
        pause()
        city = value; requestedDate = today
        loadedAt = null; loadedCount = null
        _state.value = HistoryUiState(count = _state.value.count)
    }
    fun setCount(count: Int) {
        require(count in listOf(0, 3, 5))
        if (_state.value.count == count) return
        pause()
        settings.edit().putInt("days", count).apply()
        val dates = requestedDate?.let { historicalDates(it, count).map(LocalDate::toString).toSet() }.orEmpty()
        _state.value = HistoryUiState(count = count, days = _state.value.days.filter { it.date in dates })
        loadedAt = null; loadedCount = null
    }
    fun load(explicit: Boolean = false) {
        val target = city ?: return
        val count = _state.value.count
        if (count == 0 || loadJob?.isActive == true || archiveJob?.isActive == true) return
        // Scrolling across the boundary repeatedly must not reread disk and Room every time.
        if (!explicit && loadedCount == count && loadedAt?.let { SystemClock.elapsedRealtime() - it in 0 until 120_000L } == true) return
        explicitLoad = explicit
        loadJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, failed = false)
            try {
                val allow = explicit || preferences.observeRefreshInterval().first() != RefreshInterval.MANUAL
                val days = repository.days(target, count, allow)
                coroutineContext.ensureActive()
                val changed = explicit || days != _state.value.days
                loadedCount = count; loadedAt = SystemClock.elapsedRealtime()
                if (changed) invalidateReports()
                _state.value = _state.value.copy(days = days, loading = false, failed = days.isEmpty(), report = if (changed) null else _state.value.report)
                if (_state.value.selected != null && (changed || _state.value.report == null)) refreshReport()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                _state.value = _state.value.copy(loading = false, failed = true)
                if (_state.value.selected != null && _state.value.report == null) refreshReport()
            }
        }
    }
    fun select(date: LocalDate) {
        if (date !in historicalDates(requestedDate ?: return, _state.value.count) || _state.value.selected == date) return
        archiveJob?.cancel(); archiveJob = null
        invalidateReports()
        _state.value = _state.value.copy(selected = date, report = null, failed = false, reportLoading = false)
        // If a visibility-triggered load is already running, let it supply the common input first.
        if (loadJob?.isActive != true && _state.value.days.none { it.date == date.toString() }) load()
        if (loadJob?.isActive != true) refreshReport()
    }
    fun dismiss() {
        archiveJob?.cancel(); archiveJob = null
        invalidateReports()
        _state.value = _state.value.copy(selected = null, report = null, reportLoading = false)
        if (!historyVisible) hidden()
    }
    fun setLead(lead: Int) {
        if (lead !in 1..7 || lead == _state.value.lead) return
        _state.value = _state.value.copy(lead = lead, report = null)
        if (archiveJob?.isActive != true && loadJob?.isActive != true) refreshReport()
    }
    private fun refreshReport() {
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
        val target = city ?: return
        if (_state.value.selected == null || archiveJob?.isActive == true || loadJob?.isActive == true) return
        invalidateReports()
        archiveJob = viewModelScope.launch {
            _state.value = _state.value.copy(reportLoading = true, failed = false)
            try {
                repository.fetchArchived(target, preferences.observeEnabledModels().first(), days.coerceIn(7, 30))
                // The wider archive may also have completed the displayed reference.
                val display = repository.days(target, _state.value.count, allowNetwork = false)
                coroutineContext.ensureActive()
                _state.value = _state.value.copy(days = display)
                refreshReport()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(reportLoading = false, failed = true) }
        }
    }
}
