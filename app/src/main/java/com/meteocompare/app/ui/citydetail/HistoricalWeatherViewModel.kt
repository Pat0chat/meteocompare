package com.meteocompare.app.ui.citydetail

import android.content.Context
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
    @param:ApplicationContext context: Context,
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
    fun bind(value: City, today: LocalDate) {
        if (city == value && requestedDate == today) return
        loadJob?.cancel(); reportJob?.cancel(); archiveJob?.cancel()
        city = value; requestedDate = today
        _state.value = HistoryUiState(count = _state.value.count)
    }
    fun setCount(count: Int) {
        require(count in listOf(0, 3, 5))
        if (_state.value.count == count) return
        loadJob?.cancel(); reportJob?.cancel(); archiveJob?.cancel()
        settings.edit().putInt("days", count).apply()
        _state.value = HistoryUiState(count = count)
    }
    fun load(explicit: Boolean = false) {
        val target = city ?: return
        val count = _state.value.count
        if (count == 0 || loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            _state.value = _state.value.copy(loading = true, failed = false)
            try {
                val allow = explicit || preferences.observeRefreshInterval().first() != RefreshInterval.MANUAL
                val days = repository.days(target, count, allow)
                _state.value = _state.value.copy(days = days, loading = false, failed = days.isEmpty())
                if (_state.value.selected != null && archiveJob?.isActive != true) refreshReport()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(loading = false, failed = true) }
        }
    }
    fun select(date: LocalDate) {
        if (date !in historicalDates(requestedDate ?: return, _state.value.count)) return
        archiveJob?.cancel()
        _state.value = _state.value.copy(selected = date, report = null, failed = false)
        refreshReport()
        if (_state.value.days.none { it.date == date.toString() }) load()
    }
    fun dismiss() {
        reportJob?.cancel(); archiveJob?.cancel()
        _state.value = _state.value.copy(selected = null, report = null, reportLoading = false)
    }
    fun setLead(lead: Int) {
        if (lead !in 1..7 || lead == _state.value.lead) return
        _state.value = _state.value.copy(lead = lead, report = null)
        refreshReport()
    }
    private fun refreshReport() {
        val target = city ?: return
        val date = _state.value.selected ?: return
        val lead = _state.value.lead
        reportJob?.cancel()
        reportJob = viewModelScope.launch {
            _state.value = _state.value.copy(reportLoading = true)
            try {
                val report = repository.report(target, date, lead, _state.value.days.firstOrNull { it.date == date.toString() })
                _state.value = _state.value.copy(report = report, reportLoading = false)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(reportLoading = false, failed = true) }
        }
    }
    /** Explicit archive request, reusing the existing calibration ingestion. */
    fun fetchArchived(days: Int) {
        val target = city ?: return
        if (_state.value.selected == null || archiveJob?.isActive == true) return
        reportJob?.cancel()
        archiveJob = viewModelScope.launch {
            _state.value = _state.value.copy(reportLoading = true, failed = false)
            try {
                repository.fetchArchived(target, preferences.observeEnabledModels().first(), days.coerceIn(7, 30))
                refreshReport()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { _state.value = _state.value.copy(reportLoading = false, failed = true) }
        }
    }
}
