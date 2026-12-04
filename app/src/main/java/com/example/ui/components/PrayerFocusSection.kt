package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.NightsStay
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.prayer.CuratedPrayerCities
import com.example.prayer.PrayerAsrMadhab
import com.example.prayer.PrayerCalcMethod
import com.example.prayer.PrayerCity
import com.example.prayer.PrayerName
import com.example.prayer.PrayerSettings
import com.example.prayer.PrayerTimeSlot
import com.example.ui.theme.VesperError
import com.example.ui.theme.VesperOnPrimary
import com.example.ui.theme.VesperOnSurface
import com.example.ui.theme.VesperOnSurfaceVariant
import com.example.ui.theme.VesperPrimary
import com.example.ui.theme.VesperSurfaceContainer
import com.example.ui.theme.VesperSurfaceContainerHigh
import com.example.ui.theme.VesperSurfaceContainerLow
import com.example.ui.theme.VesperSurfaceContainerLowest

data class PrayerFocusCallbacks(
    val onToggleEnabled: () -> Unit = {},
    val onRequestGpsLocation: () -> Unit = {},
    val onSelectCity: (PrayerCity) -> Unit = {},
    val onSelectMethod: (PrayerCalcMethod) -> Unit = {},
    val onSelectMadhab: (PrayerAsrMadhab) -> Unit = {},
    val onChangeOffset: (Int) -> Unit = {},
    val onChangeJumuahDuration: (Int) -> Unit = {},
    val onTogglePrayer: (PrayerName) -> Unit = {},
    val onChangePrayerDuration: (PrayerName, Int) -> Unit = { _, _ -> },
    val onStartPrayerNow: (PrayerTimeSlot) -> Unit = {},
    val onClearLocationMessage: () -> Unit = {},
)

@Composable
fun PrayerFocusCard(
    settings: PrayerSettings,
    slots: List<PrayerTimeSlot>,
    onToggleEnabled: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nextSlot = remember(slots) { slots.firstOrNull { it.isNextUpcoming } }
    val offsetLabel = formatOffsetShort(settings.offsetMinutes, stringResource(R.string.prayer_offset_at_adhan))

    val subtitleText = if (settings.enabled && nextSlot != null) {
        "${settings.locationName} · ${nextSlot.displayTitle} ${nextSlot.formattedAdhan12} ${nextSlot.amPm}"
    } else if (settings.enabled) {
        "${settings.locationName} · ${settings.calcMethod.shortLabel}"
    } else {
        stringResource(R.string.prayer_section_off_subtitle)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("prayer_focus_card")
            .neuRaised(
                cornerRadius = 22.dp,
                backgroundColor = VesperSurfaceContainer,
                depth = NeuDepth.Raised,
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .neuPressed(
                            backgroundColor = VesperSurfaceContainerLow,
                            isCircle = true,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.NightsStay,
                        contentDescription = null,
                        tint = if (settings.enabled) VesperPrimary else VesperOnSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.prayer_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = VesperOnSurface,
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (settings.enabled) VesperPrimary else VesperOnSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            VesperToggleSwitch(
                checked = settings.enabled,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("prayer_master_toggle"),
            )
        }

        if (slots.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (settings.enabled) 1f else 0.72f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                slots.forEach { slot ->
                    val highlighted = settings.enabled && slot.isNextUpcoming && slot.isEnabled
                    val slotAlpha = if (slot.isEnabled) 1f else 0.45f
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .alpha(slotAlpha)
                            .then(
                                if (highlighted) {
                                    Modifier.neuPressed(
                                        cornerRadius = 14.dp,
                                        backgroundColor = VesperSurfaceContainerLow,
                                    )
                                } else {
                                    Modifier.neuRaised(
                                        cornerRadius = 14.dp,
                                        backgroundColor = VesperSurfaceContainerHigh,
                                        depth = NeuDepth.RaisedSmall,
                                    )
                                }
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = VesperPrimary),
                                role = Role.Button,
                                onClick = onOpenSettings,
                            )
                            .padding(horizontal = 4.dp, vertical = 9.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (slot.isFridayJumuah) "Jumu'ah" else slot.prayer.shortName,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (highlighted) VesperPrimary else VesperOnSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = slot.formattedAdhan12,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                fontFeatureSettings = "tnum",
                            ),
                            color = VesperOnSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = "${slot.durationMinutes}m",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (highlighted) VesperPrimary else VesperOnSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${settings.calcMethod.shortLabel} · $offsetLabel",
                style = MaterialTheme.typography.labelSmall,
                color = VesperOnSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            Row(
                modifier = Modifier
                    .testTag("configure_prayers_button")
                    .minimumInteractiveComponentSize()
                    .neuRaised(
                        cornerRadius = 999.dp,
                        backgroundColor = VesperSurfaceContainerHigh,
                        depth = NeuDepth.RaisedSmall,
                    )
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(color = VesperPrimary),
                        role = Role.Button,
                        onClick = onOpenSettings,
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = VesperPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.prayer_configure_cta),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurface,
                )
            }
        }
    }
}

@Composable
fun PrayerSettingsModal(
    settings: PrayerSettings,
    slots: List<PrayerTimeSlot>,
    locationMessage: String?,
    callbacks: PrayerFocusCallbacks,
    onDismiss: () -> Unit,
) {
    var showCityPicker by remember { mutableStateOf(false) }
    var cityQuery by remember { mutableStateOf("") }

    val filteredCities = remember(cityQuery) {
        val q = cityQuery.trim()
        if (q.isEmpty()) {
            CuratedPrayerCities.take(10)
        } else {
            CuratedPrayerCities.filter {
                it.name.contains(q, ignoreCase = true) || it.country.contains(q, ignoreCase = true)
            }.take(12)
        }
    }

    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(onBack = onDismiss)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VesperSurfaceContainerLowest.copy(alpha = 0.86f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .imePadding()
            .padding(14.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
                .heightIn(max = 680.dp)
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
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.prayer_sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = VesperOnSurface,
                )
                Box(
                    modifier = Modifier
                        .testTag("close_prayer_settings_button")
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

            // Location block
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.prayer_location_label),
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
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = settings.locationName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = VesperOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "%.2f, %.2f".format(settings.latitude, settings.longitude),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                            fontFeatureSettings = "tnum",
                        ),
                        color = VesperOnSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("prayer_use_gps_button")
                            .minimumInteractiveComponentSize()
                            .neuRaised(
                                cornerRadius = 14.dp,
                                backgroundColor = VesperSurfaceContainerHigh,
                                depth = NeuDepth.RaisedSmall,
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = callbacks.onRequestGpsLocation)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MyLocation,
                            contentDescription = null,
                            tint = VesperPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = stringResource(R.string.prayer_use_gps),
                            style = MaterialTheme.typography.labelMedium,
                            color = VesperOnSurface,
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .testTag("prayer_pick_city_button")
                            .minimumInteractiveComponentSize()
                            .then(
                                if (showCityPicker) {
                                    Modifier.neuPressed(
                                        cornerRadius = 14.dp,
                                        backgroundColor = VesperSurfaceContainerLow,
                                    )
                                } else {
                                    Modifier.neuRaised(
                                        cornerRadius = 14.dp,
                                        backgroundColor = VesperSurfaceContainerHigh,
                                        depth = NeuDepth.RaisedSmall,
                                    )
                                }
                            )
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                showCityPicker = !showCityPicker
                                callbacks.onClearLocationMessage()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocationCity,
                            contentDescription = null,
                            tint = if (showCityPicker) VesperPrimary else VesperOnSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = stringResource(R.string.prayer_pick_city),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (showCityPicker) VesperPrimary else VesperOnSurface,
                        )
                    }
                }

                if (!locationMessage.isNullOrBlank()) {
                    Text(
                        text = locationMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = VesperError,
                    )
                }

                AnimatedVisibility(visible = showCityPicker) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(VesperSurfaceContainer, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = VesperOnSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Box(modifier = Modifier.weight(1f)) {
                                if (cityQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.prayer_city_search_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = VesperOnSurfaceVariant,
                                    )
                                }
                                BasicTextField(
                                    value = cityQuery,
                                    onValueChange = { cityQuery = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(color = VesperOnSurface),
                                    cursorBrush = SolidColor(VesperPrimary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("prayer_city_search_input"),
                                )
                            }
                        }

                        filteredCities.forEach { city ->
                            val isSelected = settings.locationName == city.displayLabel
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) VesperSurfaceContainerHigh else VesperSurfaceContainerLow
                                    )
                                    .clickable {
                                        callbacks.onSelectCity(city)
                                        showCityPicker = false
                                        cityQuery = ""
                                    }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = city.displayLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isSelected) VesperPrimary else VesperOnSurface,
                                )
                                Text(
                                    text = city.defaultMethod.shortLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = VesperOnSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Calculation Method
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.prayer_method_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PrayerCalcMethod.entries.forEach { method ->
                        val selected = settings.calcMethod == method
                        Box(
                            modifier = Modifier
                                .testTag("prayer_method_${method.name.lowercase()}")
                                .then(
                                    if (selected) {
                                        Modifier.neuPressed(
                                            cornerRadius = 12.dp,
                                            backgroundColor = VesperSurfaceContainerLow,
                                        )
                                    } else {
                                        Modifier.neuRaised(
                                            cornerRadius = 12.dp,
                                            backgroundColor = VesperSurfaceContainerHigh,
                                            depth = NeuDepth.RaisedSmall,
                                        )
                                    }
                                )
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { callbacks.onSelectMethod(method) }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = method.shortLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Asr Juristic School
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.prayer_madhab_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val madhabItems = listOf(
                        PrayerAsrMadhab.STANDARD to stringResource(R.string.prayer_madhab_standard),
                        PrayerAsrMadhab.HANAFI to stringResource(R.string.prayer_madhab_hanafi),
                    )
                    madhabItems.forEach { (madhab, label) ->
                        val selected = settings.asrMadhab == madhab
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .testTag("prayer_madhab_${madhab.name.lowercase()}")
                                .then(
                                    if (selected) {
                                        Modifier.neuPressed(
                                            cornerRadius = 14.dp,
                                            backgroundColor = VesperSurfaceContainerLow,
                                        )
                                    } else {
                                        Modifier.neuRaised(
                                            cornerRadius = 14.dp,
                                            backgroundColor = VesperSurfaceContainerHigh,
                                            depth = NeuDepth.RaisedSmall,
                                        )
                                    }
                                )
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { callbacks.onSelectMadhab(madhab) }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) VesperPrimary else VesperOnSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }

            // Offset + Friday Jumu'ah duration steppers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PrayerStepperField(
                    label = stringResource(R.string.prayer_offset_label),
                    valueText = formatOffsetShort(
                        settings.offsetMinutes,
                        stringResource(R.string.prayer_offset_at_adhan),
                    ),
                    onDecrement = {
                        callbacks.onChangeOffset((settings.offsetMinutes - 5).coerceAtLeast(-15))
                    },
                    onIncrement = {
                        callbacks.onChangeOffset((settings.offsetMinutes + 5).coerceAtMost(15))
                    },
                    modifier = Modifier.weight(1f),
                )

                PrayerStepperField(
                    label = stringResource(R.string.prayer_jumuah_label),
                    valueText = "${settings.jumuahDurationMinutes}m",
                    onDecrement = {
                        callbacks.onChangeJumuahDuration((settings.jumuahDurationMinutes - 5).coerceAtLeast(15))
                    },
                    onIncrement = {
                        callbacks.onChangeJumuahDuration((settings.jumuahDurationMinutes + 5).coerceAtMost(90))
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // 5 Daily Prayers list
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.prayer_daily_prayers_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = VesperOnSurfaceVariant,
                )

                slots.forEach { slot ->
                    val baseDuration = settings.baseDurationFor(slot.prayer)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(
                                cornerRadius = 16.dp,
                                backgroundColor = VesperSurfaceContainerLow,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = slot.displayTitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (slot.isEnabled) VesperOnSurface else VesperOnSurfaceVariant,
                            )
                            Text(
                                text = "${slot.formattedAdhan12} ${slot.amPm}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = if (slot.isNextUpcoming && slot.isEnabled) VesperPrimary else VesperOnSurfaceVariant,
                            )
                        }

                        // Compact duration stepper
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(VesperSurfaceContainerHigh)
                                    .clickable {
                                        callbacks.onChangePrayerDuration(
                                            slot.prayer,
                                            (baseDuration - 5).coerceAtLeast(5),
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("−", style = MaterialTheme.typography.labelMedium, color = VesperPrimary)
                            }
                            Text(
                                text = "${slot.durationMinutes}m",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = VesperOnSurface,
                                modifier = Modifier.widthIn(min = 32.dp),
                                textAlign = TextAlign.Center,
                            )
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(VesperSurfaceContainerHigh)
                                    .clickable {
                                        callbacks.onChangePrayerDuration(
                                            slot.prayer,
                                            (baseDuration + 5).coerceAtMost(60),
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("+", style = MaterialTheme.typography.labelMedium, color = VesperPrimary)
                            }
                        }

                        Spacer(modifier = Modifier.size(6.dp))

                        // Quick Start button
                        Box(
                            modifier = Modifier
                                .testTag("prayer_start_now_${slot.prayer.name.lowercase()}")
                                .size(34.dp)
                                .neuRaised(
                                    backgroundColor = VesperPrimary,
                                    depth = NeuDepth.RaisedSmall,
                                    isCircle = true,
                                )
                                .clip(CircleShape)
                                .clickable {
                                    onDismiss()
                                    callbacks.onStartPrayerNow(slot)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PlayArrow,
                                contentDescription = stringResource(R.string.prayer_start_now),
                                tint = VesperOnPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        Spacer(modifier = Modifier.size(4.dp))

                        VesperToggleSwitch(
                            checked = slot.isEnabled,
                            onCheckedChange = { callbacks.onTogglePrayer(slot.prayer) },
                            modifier = Modifier.testTag("prayer_toggle_${slot.prayer.name.lowercase()}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PrayerStepperField(
    label: String,
    valueText: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = VesperOnSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .neuPressed(
                    cornerRadius = 14.dp,
                    backgroundColor = VesperSurfaceContainerLow,
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDecrement),
                contentAlignment = Alignment.Center,
            ) {
                Text("−", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = MaterialTheme.typography.displayMedium.fontFamily,
                    fontFeatureSettings = "tnum",
                ),
                color = VesperOnSurface,
                maxLines = 1,
            )
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onIncrement),
                contentAlignment = Alignment.Center,
            ) {
                Text("+", style = MaterialTheme.typography.titleMedium, color = VesperPrimary)
            }
        }
    }
}

private fun formatOffsetShort(offsetMinutes: Int, atAdhanLabel: String): String = when {
    offsetMinutes == 0 -> atAdhanLabel
    offsetMinutes > 0 -> "+${offsetMinutes}m"
    else -> "${offsetMinutes}m"
}
