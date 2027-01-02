package com.gamso.wakely.presentation.events

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gamso.wakely.domain.model.AlarmSound
import com.gamso.wakely.domain.model.CalendarCategory
import com.gamso.wakely.domain.model.CalendarEvent
import com.gamso.wakely.domain.model.CalendarFilter
import com.gamso.wakely.domain.model.DeviceCalendar
import com.gamso.wakely.domain.model.EventAlarm
import com.gamso.wakely.domain.model.EventRing
import com.gamso.wakely.domain.model.parseKeywords
import com.gamso.wakely.domain.repository.CalendarRepository
import com.gamso.wakely.domain.repository.EventAlarmRepository
import com.gamso.wakely.domain.repository.SettingsRepository
import com.gamso.wakely.domain.repository.TimeProvider
import com.gamso.wakely.domain.usecase.AlarmKeywords
import com.gamso.wakely.domain.usecase.CalendarLogic
import com.gamso.wakely.domain.usecase.DeleteEventAlarmUseCase
import com.gamso.wakely.domain.usecase.GetRuleEventsUseCase
import com.gamso.wakely.domain.usecase.SaveEventAlarmUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EventAlarmEditUiState(
    val alarm: EventAlarm = EventAlarm(),
    val isNew: Boolean = true,
    val loaded: Boolean = false,
    /** True from the first tap on Save. */
    val saving: Boolean = false,
    val done: Boolean = false,
    val calendars: List<DeviceCalendar> = emptyList(),
    /** Calendars of the "events" category, used when the rule selects none. */
    val eventCategoryKeys: Set<String> = emptySet(),
    /** Keywords of the calendars the rule watches (and its own), to tick in a list instead of retyping them. */
    val keywordOptions: List<String> = emptyList(),
    /** Next rings of the rule as currently edited. */
    val upcoming: List<EventRing> = emptyList(),
)

class EventAlarmEditViewModel(
    private val alarmId: Long?,
    private val repository: EventAlarmRepository,
    private val calendarRepository: CalendarRepository,
    private val settingsRepository: SettingsRepository,
    private val saveEventAlarm: SaveEventAlarmUseCase,
    private val deleteEventAlarm: DeleteEventAlarmUseCase,
    private val time: TimeProvider,
    /** Sound used when the rule has none selected. */
    val defaultSound: AlarmSound,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EventAlarmEditUiState())
    val uiState: StateFlow<EventAlarmEditUiState> = _uiState.asStateFlow()

    private var events: List<CalendarEvent> = emptyList()
    private var eventFilters: List<CalendarFilter> = emptyList()
    private var recomputeJob: Job? = null

    init {
        viewModelScope.launch {
            val alarm = alarmId?.let { repository.getEventAlarm(it) }
            val calendars = calendarRepository.getCalendars()
            eventFilters = settingsRepository.getCalendarFilters().filter { it.category == CalendarCategory.EVENTS }
            events = runCatching {
                val today = time.now().toLocalDate()
                // A rule only watches calendars used for events: the others are not read.
                calendarRepository.getEvents(
                    eventFilters.map { it.sourceKey }.toSet(),
                    today,
                    today.plusDays(GetRuleEventsUseCase.EVENT_HORIZON_DAYS.toLong()),
                )
            }.getOrDefault(emptyList())
            _uiState.value = EventAlarmEditUiState(
                alarm = alarm ?: EventAlarm(),
                isNew = alarm == null,
                loaded = true,
                calendars = calendars,
                eventCategoryKeys = eventFilters.map { it.sourceKey }.toSet(),
            )
            recompute()
        }
    }

    private fun edit(block: (EventAlarm) -> EventAlarm) {
        val before = _uiState.value.alarm
        val after = block(before)
        _uiState.update { it.copy(alarm = after) }
        // The label, the sound... do not change which events match.
        if (after.minutesBefore != before.minutesBefore ||
            after.sourceKeys != before.sourceKeys ||
            after.keywords != before.keywords
        ) {
            recompute()
        }
    }

    /** Matches every event again, off the main thread; a newer edit replaces a computation still running. */
    private fun recompute() {
        val rule = _uiState.value.alarm
        recomputeJob?.cancel()
        recomputeJob = viewModelScope.launch {
            val (options, upcoming) = withContext(Dispatchers.Default) {
                AlarmKeywords.options(rule, eventFilters) to
                    CalendarLogic.upcomingEventRings(rule, time.now(), events, eventFilters).take(PREVIEW_COUNT)
            }
            _uiState.update { it.copy(keywordOptions = options, upcoming = upcoming) }
        }
    }

    fun setLabel(label: String) = edit { it.copy(label = label) }
    fun setMinutesBefore(minutes: Int) = edit { it.copy(minutesBefore = minutes.coerceIn(0, MAX_MINUTES)) }
    fun toggleSource(key: String) = edit {
        it.copy(sourceKeys = if (key in it.sourceKeys) it.sourceKeys - key else it.sourceKeys + key)
    }
    fun setKeywords(keywords: String) = edit { it.copy(keywords = keywords) }
    fun toggleKeyword(word: String) = edit { it.copy(keywords = AlarmKeywords.toggle(it.keywords, word)) }
    fun setSound(sound: AlarmSound) = edit { it.copy(sound = sound) }
    fun setSnoozeMinutes(minutes: Int) = edit { it.copy(snoozeMinutes = minutes) }
    fun setVolumeRamp(seconds: Int) = edit { it.copy(volumeRampSeconds = seconds) }
    fun setVibrate(vibrate: Boolean) = edit { it.copy(vibrate = vibrate) }

    /** A second tap while the alarm is being saved does nothing: it would create a new alarm twice. */
    fun save() {
        if (_uiState.value.saving) return
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            saveEventAlarm(_uiState.value.alarm.copy(enabled = true))
            _uiState.update { it.copy(done = true) }
        }
    }

    fun delete() = viewModelScope.launch {
        if (alarmId != null) deleteEventAlarm(alarmId)
        _uiState.update { it.copy(done = true) }
    }

    private companion object {
        const val PREVIEW_COUNT = 5
        const val MAX_MINUTES = 24 * 60
    }
}
