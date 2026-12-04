package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.AlarmOff
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.FocusScheduleEntity
import com.example.service.FocusWindowEngine
import com.example.ui.components.NeuDepth
import com.example.ui.components.PrayerFocusCallbacks
import com.example.ui.components.PrayerFocusCard
import com.example.ui.components.PrayerSettingsModal
import com.example.ui.components.TimeLockNoticeBanner
import com.example.ui.components.VesperToggleSwitch
import com.example.ui.components.neuPressed
import com.example.ui.components.neuRaised
import com.example.ui.state.VesperUiState
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerHigh
import com.example.ui.theme.VesperSurfaceContainerLow
import com.example.ui.theme.VesperSurfaceContainerLowest

private val DayLetters = listOf("M", "T", "W", "T", "F", "S", "S")
private val DurationOptions = listOf(15, 30, 45, 60, 90, 120)

@Composable
fun SchedulesAndTimersScreen(
    uiState: VesperUiState,
    onToggleSchedule: (FocusScheduleEntity) -> Unit,
    onSaveSchedule: (id: Long, label: String, hour24: Int, minute: Int, durationMinutes: Int, daysMask: String, isEnabled: Boolean) -> Unit,
    onDeleteSchedule: (Long) -> Unit,
    onStartSchedule: (FocusScheduleEntity) -> Unit,
    onDismissTimeLockNotice: () -> Unit = {},
    onRequestExactAlarmPermission: () -> Unit = {},
    prayerCallbacks: PrayerFocusCallbacks = PrayerFocusCallbacks(),
    modifier: Modifier = Modifier,
) {
    var editingSchedule by remember { mutableStateOf<FocusScheduleEntity?>(null) }
    var showModal by remember { mutableStateOf(false) }
    var showPrayerSettingsModal by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isWide = maxWidth >= 720.dp

        if (isWide) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 960.dp)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                SchedulesHeader(
                    onAddClick = {
                        editingSchedule = null
                        showModal = true
                    },
                )
                if (uiState.timeLockNotice != null) {
                    TimeLockNoticeBanner(
                        message = uiState.timeLockNotice,
                        onDismiss = onDismissTimeLockNotice,
                    )
                }
                if (!uiState.hasExactAlarmPermission) {
                    ExactAlarmBanner(onEnableClick = onRequestExactAlarmPermission)
                }
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        PrayerFocusCard(
                            settings = uiState.prayerSettings,
                            slots = uiState.prayerSlots,
                            onToggleEnabled = prayerCallbacks.onToggleEnabled,
                            onOpenSettings = { showPrayerSettingsModal = true },
                        )
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (uiState.schedules.isEmpty()) {
                            item(key = "empty_schedules") {
                                EmptySchedulesCard()
                            }
                        } else {
                            items(uiState.schedules, key = { it.id }) { schedule ->
                                ScheduleCard(
                                    schedule = schedule,
                                    isLockedByTimeLock = uiState.isTimeLockActive && schedule.isEnabled,
                                    onToggle = { onToggleSchedule(schedule) },
                                    onEdit = {
                                        editingSchedule = schedule
                                        showModal = true
                                    },
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 480.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "schedules_header") {
                    SchedulesHeader(
                        onAddClick = {
                            editingSchedule = null
                            showModal = true
                        },
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }

                if (uiState.timeLockNotice != null) {
                    item(key = "plan_time_lock_notice") {
                        TimeLockNoticeBanner(
                            message = uiState.timeLockNotice,
                            onDismiss = onDismissTimeLockNotice,
                        )
                    }
                }

                if (!uiState.hasExactAlarmPermission) {
                    item(key = "plan_exact_alarm_banner") {
                        ExactAlarmBanner(onEnableClick = onRequestExactAlarmPermission)
                    }
                }

                item(key = "prayer_focus_card") {
                    PrayerFocusCard(
                        settings = uiState.prayerSettings,
                        slots = uiState.prayerSlots,
                        onToggleEnabled = prayerCallbacks.onToggleEnabled,
                        onOpenSettings = { showPrayerSettingsModal = true },
                    )
                }

                if (uiState.schedules.isEmpty()) {
                    item(key = "empty_schedules") {
                        EmptySchedulesCard()
                    }
                } else {
                    items(
                        items = uiState.schedules,
                        key = { it.id },
                    ) { schedule ->
                        ScheduleCard(
                            schedule = schedule,
                            isLockedByTimeLock = uiState.isTimeLockActive && schedule.isEnabled,
                            onToggle = { onToggleSchedule(schedule) },
                            onEdit = {
                                editingSchedule = schedule
                                showModal = true
                            },
                        )
                    }
                }
            }
        }
    }

    if (showModal) {
        ScheduleEditorModal(
            existing = editingSchedule,
            onDismiss = { showModal = false },
            onSave = { label, hour24, minute, durationMinutes, daysMask ->
                onSaveSchedule(
                    editingSchedule?.id ?: 0L,
                    label,
                    hour24,
                    minute,
                    durationMinutes,
                    daysMask,
                    editingSchedule?.isEnabled ?: true,
                )
                showModal = false
            },
            onDelete = editingSchedule?.let { existing ->
                {
                    onDeleteSchedule(existing.id)
                    showModal = false
                }
            },
            onStartNow = editingSchedule?.let { existing ->
                {
                    showModal = false
                    onStartSchedule(existing)
                }
            },
        )
    }

    if (showPrayerSettingsModal) {
        PrayerSettingsModal(
            settings = uiState.prayerSettings,
            slots = uiState.prayerSlots,
            locationMessage = uiState.prayerLocationMessage,
            callbacks = prayerCallbacks,
            onDismiss = {
                prayerCallbacks.onClearLocationMessage()
                showPrayerSettingsModal = false
            },
        )
    }
}

@Composable
private fun SchedulesHeader(onAddClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(
                text = stringResource(R.string.plan_title),
                style = MaterialTheme.typography.headlineMedium,
                color = VesperOnSurface,
            )
            Text(
                text = stringResource(R.string.plan_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurfaceVariant,
            )
        }

        Box(
            modifier = Modifier
                .testTag("create_schedule_button")
                .size(48.dp)
                .padding(2.dp)
                .neuRaised(
                    backgroundColor = VesperPrimary,
                    depth = NeuDepth.RaisedSmall,
                    isCircle = true,
                )
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(color = VesperOnPrimary),
                    role = Role.Button,
                    onClick = onAddClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Add,
                contentDescription = stringResource(R.string.cd_create_schedule),
                tint = VesperOnPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun ScheduleCard(
    schedule: FocusScheduleEntity,
    isLockedByTimeLock: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
) {
    val activeDays = schedule.activeDays
    val cardAlpha = if (schedule.isEnabled) 1f else 0.8f
    val shape = RoundedCornerShape(20.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(cardAlpha)
            .testTag("schedule_card_${schedule.id}")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.Raised,
            )
            .clip(shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(color = VesperPrimary),
                role = Role.Button,
                onClick = onEdit,
            )
            .padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = schedule.formattedTime12,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                        fontFeatureSettings = "tnum",
                    ),
                    color = VesperOnSurface,
                )
                Text(
                    text = schedule.amPm,
                    style = MaterialTheme.typography.labelSmall,
                    color = VesperOnSurfaceVariant,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
                Text(
                    text = "${schedule.durationMinutes}m",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (schedule.isEnabled) VesperPrimary else VesperOnSurfaceVariant,
                    modifier = Modifier.padding(start = 2.dp, bottom = 2.dp),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = schedule.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (schedule.isEnabled) VesperOnSurface else VesperOnSurfaceVariant,
                )
                if (isLockedByTimeLock) {
                    Icon(
                        imageVector = Icons.Filled.Lock,
                        contentDescription = stringResource(R.string.time_lock_locked_cd),
                        tint = VesperPrimary,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            if (schedule.isOneTime) {
                Text(
                    text = stringResource(R.string.schedule_once_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (schedule.isEnabled) VesperPrimary else VesperOnSurfaceVariant,
                )
            } else if (schedule.isEveryDay) {
                Text(
                    text = stringResource(R.string.schedule_every_day),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (schedule.isEnabled) VesperPrimary else VesperOnSurfaceVariant,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayLetters.forEachIndexed { index, letter ->
                        val isDayActive = index in activeDays
                        Text(
                            text = letter,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDayActive && schedule.isEnabled) {
                                VesperPrimary
                            } else {
                                VesperOnSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        VesperToggleSwitch(
            checked = schedule.isEnabled,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("schedule_toggle_${schedule.id}"),
        )
    }
}

@Composable
private fun EmptySchedulesCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.Raised,
            )
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.AlarmOff,
            contentDescription = null,
            tint = VesperOnSurfaceVariant,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = stringResource(R.string.schedules_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = VesperOnSurface,
        )
        Text(
            text = stringResource(R.string.schedules_empty_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = VesperOnSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ExactAlarmBanner(
    onEnableClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("plan_exact_alarm_banner")
            .neuRaised(
                cornerRadius = 20.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.RaisedSmall,
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = stringResource(R.string.rules_exact_alarm_title),
                style = MaterialTheme.typography.bodyMedium,
                color = VesperOnSurface,
            )
            Text(
                text = stringResource(R.string.rules_exact_alarm_needed),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
            )
        }
        Box(
            modifier = Modifier
                .testTag("plan_enable_exact_alarm_button")
                .minimumInteractiveComponentSize()
                .neuRaised(
                    cornerRadius = 999.dp,
                    backgroundColor = VesperPrimary,
                    depth = NeuDepth.RaisedSmall,
                )
                .clip(CircleShape)
                .clickable(onClick = onEnableClick)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.rules_guard_enable_cta),
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnPrimary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleEditorModal(
    existing: FocusScheduleEntity?,
    onDismiss: () -> Unit,
    onSave: (label: String, hour24: Int, minute: Int, durationMinutes: Int, daysMask: String) -> Unit,
    onDelete: (() -> Unit)?,
    onStartNow: (() -> Unit)?,
) {
    val defaultLabel = stringResource(R.string.modal_default_label)
    val initialHour24 = existing?.hour24 ?: 15
    val initialMinute = existing?.minute ?: 0
    val initialHour12 = if (initialHour24 % 12 == 0) 12 else initialHour24 % 12

    var label by remember(existing) { mutableStateOf(existing?.label ?: defaultLabel) }
    var hour12Text by remember(existing) { mutableStateOf("%02d".format(initialHour12)) }
    var minuteText by remember(existing) { mutableStateOf("%02d".format(initialMinute)) }
    var isPm by remember(existing) { mutableStateOf(initialHour24 >= 12) }
    var durationText by remember(existing) {
        mutableStateOf((existing?.durationMinutes ?: 45).toString())
    }
    // New schedules default to no repeat (one-time) so they run once and do not repeat next week.
    var selectedDays by remember(existing) {
        mutableStateOf(existing?.activeDays ?: emptySet())
    }

    fun resolvedHour12(): Int = hour12Text.toIntOrNull()?.coerceIn(1, 12) ?: 12
    fun resolvedMinute(): Int = minuteText.toIntOrNull()?.coerceIn(0, 59) ?: 0
    fun resolvedHour24(): Int {
        val h12 = resolvedHour12()
        return when {
            isPm && h12 == 12 -> 12
            isPm -> h12 + 12
            !isPm && h12 == 12 -> 0
            else -> h12
        }
    }
    fun resolvedDuration(): Int =
        durationText.toIntOrNull()?.coerceIn(1, FocusWindowEngine.MAX_WINDOW_MINUTES) ?: 45

    fun applyTotalMinutes(totalMinutes: Int) {
        val normalized = ((totalMinutes % 1440) + 1440) % 1440
        val h24 = normalized / 60
        val m = normalized % 60
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        hour12Text = "%02d".format(h12)
        minuteText = "%02d".format(m)
        isPm = h24 >= 12
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VesperSurfaceContainerLowest.copy(alpha = 0.84f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .imePadding()
            .padding(16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .neuRaised(
                    cornerRadius = 28.dp,
                    backgroundColor = VesperSurfaceContainer,
                    depth = NeuDepth.Raised,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        if (existing == null) R.string.modal_new_schedule else R.string.modal_edit_schedule
                    ),
                    style = MaterialTheme.typography.headlineMedium,
                    color = VesperOnSurface,
                )
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .neuRaised(
                            backgroundColor = VesperSurfaceContainerHigh,
                            depth = NeuDepth.RaisedSmall,
                            isCircle = true,
                        )
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.modal_close),
                        tint = VesperOnSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Session label
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.modal_session_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    BasicTextField(
                        value = label,
                        onValueChange = { label = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = VesperOnSurface),
                        cursorBrush = SolidColor(VesperPrimary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("modal_schedule_label_input"),
                    )
                }
            }

            // Exact-minute Start Time editor (direct numeric typing + 1-hour / 1-minute steppers + AM/PM)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.modal_start_time),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Hour controls
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .testTag("modal_start_hour_dec")
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    applyTotalMinutes(resolvedHour24() * 60 + resolvedMinute() - 60)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("−", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
                        }
                        BasicTextField(
                            value = hour12Text,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(2)
                                val parsed = digits.toIntOrNull()
                                hour12Text = if (parsed != null && parsed > 12) "12" else digits
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                fontFeatureSettings = "tnum",
                                textAlign = TextAlign.Center,
                                color = VesperOnSurface,
                            ),
                            cursorBrush = SolidColor(VesperPrimary),
                            modifier = Modifier
                                .width(36.dp)
                                .testTag("modal_start_hour_input"),
                        )
                        Box(
                            modifier = Modifier
                                .testTag("modal_start_hour_inc")
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    applyTotalMinutes(resolvedHour24() * 60 + resolvedMinute() + 60)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
                        }
                    }

                    Text(
                        text = ":",
                        style = MaterialTheme.typography.titleMedium,
                        color = VesperOnSurfaceVariant,
                    )

                    // Minute controls (exact 1-minute precision)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .testTag("modal_start_minute_dec")
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    applyTotalMinutes(resolvedHour24() * 60 + resolvedMinute() - 1)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("−", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
                        }
                        BasicTextField(
                            value = minuteText,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(2)
                                val parsed = digits.toIntOrNull()
                                minuteText = if (parsed != null && parsed > 59) "59" else digits
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                fontFeatureSettings = "tnum",
                                textAlign = TextAlign.Center,
                                color = VesperOnSurface,
                            ),
                            cursorBrush = SolidColor(VesperPrimary),
                            modifier = Modifier
                                .width(36.dp)
                                .testTag("modal_start_minute_input"),
                        )
                        Box(
                            modifier = Modifier
                                .testTag("modal_start_minute_inc")
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable {
                                    applyTotalMinutes(resolvedHour24() * 60 + resolvedMinute() + 1)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
                        }
                    }

                    // AM / PM toggle pill
                    Box(
                        modifier = Modifier
                            .testTag("modal_start_ampm_toggle")
                            .neuRaised(
                                cornerRadius = 10.dp,
                                backgroundColor = VesperSurfaceContainerHigh,
                                depth = NeuDepth.RaisedSmall,
                            )
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { isPm = !isPm }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (isPm) "PM" else "AM",
                            style = MaterialTheme.typography.labelMedium,
                            color = VesperPrimary,
                        )
                    }
                }
            }

            // Fully customizable Duration editor (1..1440 min) + quick chips
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.modal_duration),
                        style = MaterialTheme.typography.labelMedium,
                        color = VesperOnSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.modal_duration_range_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperOnSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .neuPressed(
                            cornerRadius = 16.dp,
                            backgroundColor = VesperSurfaceContainerLow,
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .testTag("modal_duration_dec")
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable {
                                val current = resolvedDuration()
                                val step = if (current <= 15) 1 else 5
                                durationText = (current - step).coerceAtLeast(1).toString()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("−", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BasicTextField(
                            value = durationText,
                            onValueChange = { raw ->
                                val digits = raw.filter { it.isDigit() }.take(4)
                                val parsed = digits.toIntOrNull()
                                durationText = if (parsed != null && parsed > FocusWindowEngine.MAX_WINDOW_MINUTES) {
                                    FocusWindowEngine.MAX_WINDOW_MINUTES.toString()
                                } else {
                                    digits
                                }
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                fontFeatureSettings = "tnum",
                                textAlign = TextAlign.End,
                                color = VesperPrimary,
                            ),
                            cursorBrush = SolidColor(VesperPrimary),
                            modifier = Modifier
                                .width(56.dp)
                                .testTag("modal_duration_input"),
                        )
                        Text(
                            text = stringResource(R.string.modal_minutes_unit),
                            style = MaterialTheme.typography.bodyMedium,
                            color = VesperOnSurfaceVariant,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .testTag("modal_duration_inc")
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable {
                                val current = resolvedDuration()
                                val step = if (current < 15) 1 else 5
                                durationText = (current + step)
                                    .coerceAtMost(FocusWindowEngine.MAX_WINDOW_MINUTES)
                                    .toString()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
                    }
                }

                val currentDuration = durationText.toIntOrNull()
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DurationOptions.forEach { preset ->
                        val selected = currentDuration == preset
                        Box(
                            modifier = Modifier
                                .testTag("modal_duration_preset_$preset")
                                .then(
                                    if (selected) {
                                        Modifier.neuPressed(
                                            cornerRadius = 999.dp,
                                            backgroundColor = VesperSurfaceContainerLow,
                                        )
                                    } else {
                                        Modifier.neuRaised(
                                            cornerRadius = 999.dp,
                                            backgroundColor = VesperSurfaceContainerHigh,
                                            depth = NeuDepth.RaisedSmall,
                                        )
                                    }
                                )
                                .clip(CircleShape)
                                .clickable { durationText = preset.toString() }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "${preset}m",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Optional Repeat days — clearing all days makes it a one-time schedule
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.modal_repeat_days),
                        style = MaterialTheme.typography.labelMedium,
                        color = VesperOnSurfaceVariant,
                    )
                    if (selectedDays.isEmpty()) {
                        Text(
                            text = stringResource(R.string.schedule_once_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperPrimary,
                            modifier = Modifier.testTag("modal_repeat_once_badge"),
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.modal_repeat_clear_once),
                            style = MaterialTheme.typography.labelSmall,
                            color = VesperPrimary,
                            modifier = Modifier
                                .testTag("modal_repeat_clear_button")
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedDays = emptySet() }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DayLetters.forEachIndexed { idx, letter ->
                        val active = idx in selectedDays
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .testTag("modal_day_chip_$idx")
                                .then(
                                    if (active) {
                                        Modifier.neuPressed(
                                            cornerRadius = 10.dp,
                                            backgroundColor = VesperSurfaceContainerLow,
                                        )
                                    } else {
                                        Modifier.neuRaised(
                                            cornerRadius = 10.dp,
                                            backgroundColor = VesperSurfaceContainerHigh,
                                            depth = NeuDepth.RaisedSmall,
                                        )
                                    }
                                )
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selectedDays = if (active) {
                                        selectedDays - idx
                                    } else {
                                        selectedDays + idx
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = letter,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) VesperPrimary else VesperOnSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_schedule_button")
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperPrimary,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable {
                        val mask = selectedDays.sorted().joinToString(",")
                        onSave(
                            label,
                            resolvedHour24(),
                            resolvedMinute(),
                            resolvedDuration(),
                            mask,
                        )
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.modal_save_schedule),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnPrimary,
                )
            }

            if (onStartNow != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("start_schedule_now_button")
                        .minimumInteractiveComponentSize()
                        .neuRaised(
                            cornerRadius = 999.dp,
                            backgroundColor = VesperSurfaceContainerHigh,
                            depth = NeuDepth.RaisedSmall,
                        )
                        .clip(CircleShape)
                        .clickable(onClick = onStartNow)
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.schedule_start_now),
                        style = MaterialTheme.typography.labelMedium,
                        color = VesperPrimary,
                    )
                }
            }

            if (onDelete != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onDelete)
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = VesperError,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = stringResource(R.string.modal_delete_schedule),
                        style = MaterialTheme.typography.labelMedium,
                        color = VesperError,
                    )
                }
            }
        }
    }
}
