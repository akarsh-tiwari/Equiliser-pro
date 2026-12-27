package com.equiliser.dsp.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.equiliser.dsp.model.OutputDeviceProfile
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens

@Composable
fun OutputPresetCards(
    activePresetId: String?,
    onSelectPreset: (String) -> Unit,
    onOpenAutoEq: () -> Unit,
    onOpenBluetooth: () -> Unit,
    connectedOutputProfile: OutputDeviceProfile? = null,
    activeAutoEqProfileId: String? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalEquiliserTokens.current
    val speakerPresets = listOf(
        "speaker_unified" to ("SPEAKER" to "Full DSP all-around"),
        "speaker_home_theater" to ("HOME THEATER" to "Soundbar / cinema"),
        "speaker_party" to ("PARTY SPEAKER" to "Large / DJ system"),
        "speaker_small_clarity" to ("SMALL SPEAKER" to "Built-in clarity")
    )

    Surface(
        modifier = modifier,
        color = tokens.cardSurface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, tokens.borderSubtle)
    ) {
        Column(modifier = Modifier.padding(vertical = 10.dp)) {
            Text(
                text = "OUTPUT PRESETS",
                color = tokens.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
            )
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                speakerPresets.forEach { (id, labels) ->
                    OutputPresetCard(
                        title = labels.first,
                        subtitle = labels.second,
                        selected = activePresetId == id,
                        onClick = { onSelectPreset(id) }
                    )
                }
                val isSpeakerPresetSelected = speakerPresets.any { it.first == activePresetId }
                val isAutoEqActive = !activeAutoEqProfileId.isNullOrBlank() ||
                    (!isSpeakerPresetSelected && connectedOutputProfile == OutputDeviceProfile.WIRED_HEADPHONES)
                val isBluetoothActive = !isSpeakerPresetSelected &&
                    connectedOutputProfile == OutputDeviceProfile.BLUETOOTH
                OutputPresetCard(
                    title = "AUTOEQ HEADPHONES",
                    subtitle = "50+ headphone profiles",
                    selected = isAutoEqActive,
                    onClick = onOpenAutoEq
                )
                OutputPresetCard(
                    title = "BLUETOOTH DEVICE",
                    subtitle = "Device auto-preset",
                    selected = isBluetoothActive,
                    onClick = onOpenBluetooth
                )
            }
        }
    }
}

@Composable
private fun OutputPresetCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val accent = tokens.accentPrimary
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        color = if (selected) accent.copy(alpha = 0.16f) else tokens.elevatedSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (selected) accent.copy(alpha = 0.85f) else tokens.borderSubtle
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
        ) {
            Text(
                title,
                color = if (selected) accent else tokens.textPrimary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
            Text(
                subtitle,
                color = tokens.textMuted,
                fontSize = 8.sp,
                maxLines = 1
            )
        }
    }
}
