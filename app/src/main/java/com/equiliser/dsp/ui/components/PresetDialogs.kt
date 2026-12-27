package com.equiliser.dsp.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.equiliser.dsp.R
import com.equiliser.dsp.community.CommunityPresetItem
import com.equiliser.dsp.model.AutoEqHeadphoneProfile
import com.equiliser.dsp.model.DspConstants
import com.equiliser.dsp.model.EqPreset
import com.equiliser.dsp.model.PersistedDspConfig
import com.equiliser.dsp.preset.AutoEqDatabase
import com.equiliser.dsp.preset.BuiltInPresets
import com.equiliser.dsp.preset.PresetShareHelper
import com.equiliser.dsp.ui.theme.AccentAmber
import com.equiliser.dsp.ui.theme.AccentCoralRed
import com.equiliser.dsp.ui.theme.AccentEmerald
import com.equiliser.dsp.ui.theme.AppIcons
import com.equiliser.dsp.ui.theme.LocalEquiliserTokens
import java.util.Locale
import kotlin.math.roundToInt

enum class PresetCategoryTab(val labelResId: Int) {
    ALL(R.string.tab_all),
    COMMUNITY(R.string.tab_community),
    AUTOEQ_HEADPHONES(R.string.tab_autoeq),
    GENRES(R.string.tab_genres),
    GAMING_PODCAST(R.string.tab_gaming_podcast),
    CUSTOM(R.string.tab_custom),
    FAVORITES(R.string.tab_favorites)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PresetManagerSheet(
    allPresets: List<EqPreset>,
    activePresetId: String,
    activeAutoEqProfileId: String?,
    favoritePresetIds: List<String>,
    communityPresets: List<CommunityPresetItem> = emptyList(),
    communityIsOnline: Boolean = false,
    initialTab: PresetCategoryTab = PresetCategoryTab.ALL,
    onDismiss: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSelectAutoEqProfile: (String?) -> Unit,
    onImportAutoEqAsPreset: (AutoEqHeadphoneProfile) -> Unit,
    onRefreshCommunity: () -> Unit = {},
    onToggleCommunityUpvote: (String) -> Unit = {},
    onApplyAndSaveCommunityPreset: (CommunityPresetItem) -> Unit = {},
    onOpenSubmitCommunityDialog: () -> Unit = {},
    onOpenSaveNewDialog: () -> Unit,
    onEditCustomPreset: (EqPreset) -> Unit,
    onDuplicatePreset: (String) -> Unit,
    onRequestDeletePreset: (EqPreset) -> Unit,
    onSharePreset: (EqPreset) -> Unit,
    onOpenImportEqProDialog: () -> Unit,
    onPickAutoEqFile: () -> Unit,
    onOpenPasteAutoEqDialog: () -> Unit,
    onExportBackupJson: () -> Unit,
    onShareBackupJson: () -> Unit,
    onImportBackupJson: () -> Unit,
    onCopyGraphicEqString: () -> String
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = LocalEquiliserTokens.current
    val context = LocalContext.current

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember(initialTab) { mutableStateOf(initialTab) }

    val favoriteSet = remember(favoritePresetIds) { favoritePresetIds.toSet() }

    val filteredPresets = remember(allPresets, searchQuery, selectedCategory, favoriteSet) {
        if (selectedCategory == PresetCategoryTab.AUTOEQ_HEADPHONES || selectedCategory == PresetCategoryTab.COMMUNITY) {
            emptyList()
        } else {
            val tokensList = searchQuery.trim().lowercase()
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }

            val byCat = when (selectedCategory) {
                PresetCategoryTab.ALL -> allPresets
                PresetCategoryTab.GENRES -> allPresets.filter { BuiltInPresets.isGenrePreset(it) }
                PresetCategoryTab.GAMING_PODCAST -> allPresets.filter { BuiltInPresets.isGamingOrPodcastPreset(it) }
                PresetCategoryTab.CUSTOM -> allPresets.filter { !it.isBuiltIn }
                PresetCategoryTab.FAVORITES -> allPresets.filter { it.id in favoriteSet }
                PresetCategoryTab.AUTOEQ_HEADPHONES,
                PresetCategoryTab.COMMUNITY -> emptyList()
            }

            val searched = if (tokensList.isEmpty()) {
                byCat
            } else {
                byCat.filter { preset ->
                    val haystack = "${preset.name} ${preset.subtitle} ${preset.category}".lowercase()
                    tokensList.all { haystack.contains(it) }
                }
            }

            if (selectedCategory == PresetCategoryTab.ALL) {
                searched.sortedByDescending { it.id in favoriteSet }
            } else {
                searched
            }
        }
    }

    val filteredCommunityPresets = remember(communityPresets, searchQuery, selectedCategory) {
        if (selectedCategory != PresetCategoryTab.COMMUNITY) {
            emptyList()
        } else {
            val qTokens = searchQuery.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (qTokens.isEmpty()) {
                communityPresets
            } else {
                communityPresets.filter { item ->
                    val hay = "${item.name} ${item.author} ${item.description} ${item.tags.joinToString(" ")}".lowercase()
                    qTokens.all { hay.contains(it) }
                }
            }
        }
    }

    val filteredAutoEqProfiles = remember(searchQuery, selectedCategory) {
        when (selectedCategory) {
            PresetCategoryTab.AUTOEQ_HEADPHONES -> AutoEqDatabase.search(searchQuery)
            PresetCategoryTab.ALL -> {
                if (searchQuery.isNotBlank()) AutoEqDatabase.search(searchQuery) else AutoEqDatabase.profiles
            }
            else -> emptyList()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.title_preset_manager),
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.subtitle_preset_manager),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
                Button(
                    onClick = onOpenSaveNewDialog,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = if (tokens.isLight) Color.White else Color.Black
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.btn_save_custom), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Real-time Instant Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.hint_search_presets),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = AppIcons.Search,
                        contentDescription = "Search presets",
                        tint = tokens.accentPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = AppIcons.Close,
                                contentDescription = "Clear search",
                                tint = tokens.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(13.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Categorized Filter Chips: All, Community, AutoEq Headphones, Genres, Gaming/Podcast, Custom, Favorites
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PresetCategoryTab.entries.forEach { tab ->
                    val isSelected = selectedCategory == tab
                    val countSuffix = when (tab) {
                        PresetCategoryTab.ALL -> " (${allPresets.size + AutoEqDatabase.profiles.size})"
                        PresetCategoryTab.COMMUNITY -> " (${communityPresets.size})"
                        PresetCategoryTab.AUTOEQ_HEADPHONES -> " (${AutoEqDatabase.profiles.size})"
                        PresetCategoryTab.GENRES -> " (${allPresets.count { BuiltInPresets.isGenrePreset(it) }})"
                        PresetCategoryTab.GAMING_PODCAST -> " (${allPresets.count { BuiltInPresets.isGamingOrPodcastPreset(it) }})"
                        PresetCategoryTab.CUSTOM -> " (${allPresets.count { !it.isBuiltIn }})"
                        PresetCategoryTab.FAVORITES -> " (${favoritePresetIds.size})"
                    }
                    FilterChip(
                        selected = isSelected,
                        onClick = { selectedCategory = tab },
                        label = {
                            Text(
                                text = stringResource(tab.labelResId) + countSuffix,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = when (tab) {
                                PresetCategoryTab.AUTOEQ_HEADPHONES, PresetCategoryTab.FAVORITES -> AccentAmber.copy(alpha = 0.20f)
                                PresetCategoryTab.COMMUNITY -> AccentEmerald.copy(alpha = 0.20f)
                                else -> tokens.accentPrimary.copy(alpha = 0.18f)
                            },
                            selectedLabelColor = when (tab) {
                                PresetCategoryTab.AUTOEQ_HEADPHONES, PresetCategoryTab.FAVORITES -> AccentAmber
                                PresetCategoryTab.COMMUNITY -> AccentEmerald
                                else -> tokens.accentPrimary
                            },
                            containerColor = tokens.elevatedSurface,
                            labelColor = tokens.textSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Share / Import / Backup Quick Toolbar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenImportEqProDialog,
                    border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.65f))
                ) {
                    Icon(AppIcons.FileUpload, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Import .eqpro / Code", style = MaterialTheme.typography.labelSmall, color = tokens.accentSecondary)
                }

                OutlinedButton(
                    onClick = onExportBackupJson,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Icon(AppIcons.FileDownload, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Export Full Backup", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                }

                OutlinedButton(
                    onClick = onImportBackupJson,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text("Restore Backup", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                }

                OutlinedButton(
                    onClick = onShareBackupJson,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Icon(AppIcons.Share, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Share Backup", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                }

                OutlinedButton(
                    onClick = onPickAutoEqFile,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text("Import AutoEQ .txt", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                }

                OutlinedButton(
                    onClick = onOpenPasteAutoEqDialog,
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text("Paste GraphicEQ", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                }

                OutlinedButton(
                    onClick = {
                        val txt = onCopyGraphicEqString()
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("GraphicEQ", txt))
                    },
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Icon(AppIcons.ContentCopy, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Copy GraphicEQ", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selectedCategory == PresetCategoryTab.COMMUNITY) {
                    item(key = "community_hub_header") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = AccentEmerald.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.50f))
                        ) {
                            Column(
                                modifier = Modifier.padding(11.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.community_header),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = AccentEmerald,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = stringResource(
                                                if (communityIsOnline) R.string.community_status_online
                                                else R.string.community_status_offline
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.textSecondary
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(
                                            onClick = onRefreshCommunity,
                                            border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.6f))
                                        ) {
                                            Icon(AppIcons.Refresh, contentDescription = null, tint = AccentEmerald, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.btn_refresh), style = MaterialTheme.typography.labelSmall, color = AccentEmerald)
                                        }
                                        Button(
                                            onClick = onOpenSubmitCommunityDialog,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = AccentEmerald,
                                                contentColor = Color.Black
                                            ),
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(AppIcons.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.btn_submit_preset), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(filteredCommunityPresets, key = { "community_${it.id}" }) { item ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, tokens.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = tokens.textPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${item.author} • ${item.tags.joinToString(" • ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = tokens.accentPrimary
                                        )
                                    }
                                    Surface(
                                        color = if (item.isUpvotedByUser) AccentAmber.copy(alpha = 0.22f) else tokens.cardSurface,
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(
                                            1.dp,
                                            if (item.isUpvotedByUser) AccentAmber else tokens.borderSubtle
                                        ),
                                        modifier = Modifier.clickable { onToggleCommunityUpvote(item.id) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = if (item.isUpvotedByUser) AppIcons.Star else AppIcons.StarOutline,
                                                contentDescription = null,
                                                tint = if (item.isUpvotedByUser) AccentAmber else tokens.textSecondary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = "${item.upvotes}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (item.isUpvotedByUser) AccentAmber else tokens.textSecondary,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                Text(
                                    text = item.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.label_downloads, item.downloads) +
                                            String.format(Locale.US, " • Bass %.0f%% • Pre %+.1f dB", item.bassBoostPercent, item.preampDb),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textMuted
                                    )
                                    Button(
                                        onClick = {
                                            onApplyAndSaveCommunityPreset(item)
                                            onDismiss()
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = tokens.accentPrimary,
                                            contentColor = if (tokens.isLight) Color.White else Color.Black
                                        ),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.btn_apply_and_save),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredPresets.isEmpty() && filteredAutoEqProfiles.isEmpty() && filteredCommunityPresets.isEmpty()) {
                    item(key = "empty_state") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = tokens.elevatedSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, tokens.borderSubtle)
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (selectedCategory == PresetCategoryTab.CUSTOM && searchQuery.isBlank()) {
                                        "No custom presets saved yet"
                                    } else {
                                        "No presets match \"$searchQuery\""
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = tokens.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Adjust your 10-band EQ, Bass Boost & Preamp, then tap 'Save Custom' or import a .eqpro file.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textMuted
                                )
                            }
                        }
                    }
                }

                items(filteredPresets, key = { "preset_${it.id}" }) { preset ->
                    val isSelected = preset.id == activePresetId
                    val isPinned = preset.id in favoriteSet
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectPreset(preset.id)
                                onDismiss()
                            },
                        color = if (isSelected) tokens.elevatedSurface else tokens.cardSurface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = when {
                                isSelected -> tokens.accentPrimary
                                isPinned -> AccentAmber.copy(alpha = 0.45f)
                                else -> tokens.borderSubtle
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 11.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = AppIcons.Check,
                                            contentDescription = null,
                                            tint = tokens.accentPrimary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isSelected) tokens.accentPrimary else tokens.textPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = preset.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textMuted,
                                    maxLines = 2
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "%s • Bass %.0f%% • Virt %.0f%% • Preamp %+.1f dB",
                                        if (preset.isBuiltIn) preset.category else "Custom",
                                        preset.bassBoostPercent,
                                        preset.virtualizerPercent,
                                        preset.preampDb
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.accentSecondary.copy(alpha = 0.85f)
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onToggleFavorite(preset.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isPinned) AppIcons.Star else AppIcons.StarOutline,
                                        contentDescription = if (isPinned) "Unpin Favorite" else "Pin Favorite",
                                        tint = if (isPinned) AccentAmber else tokens.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onSharePreset(preset) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.Share,
                                        contentDescription = "Share Preset (.eqpro)",
                                        tint = tokens.accentSecondary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDuplicatePreset(preset.id) },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = AppIcons.ContentCopy,
                                        contentDescription = "Duplicate",
                                        tint = tokens.textSecondary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                if (!preset.isBuiltIn) {
                                    IconButton(
                                        onClick = { onEditCustomPreset(preset) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Edit,
                                            contentDescription = "Edit Custom Preset",
                                            tint = tokens.accentPrimary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRequestDeletePreset(preset) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.DeleteOutline,
                                            contentDescription = "Delete Custom Preset",
                                            tint = AccentCoralRed,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (filteredAutoEqProfiles.isNotEmpty()) {
                    item(key = "autoeq_section_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "AUTOEQ HEADPHONE MODELS (${filteredAutoEqProfiles.size})",
                                style = MaterialTheme.typography.labelSmall,
                                color = AccentAmber,
                                fontWeight = FontWeight.Bold
                            )
                            if (activeAutoEqProfileId != null) {
                                TextButton(onClick = { onSelectAutoEqProfile(null) }) {
                                    Text("Clear AutoEQ", color = AccentCoralRed, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    items(filteredAutoEqProfiles, key = { "autoeq_${it.id}" }) { profile ->
                        val isCalActive = profile.id == activeAutoEqProfileId
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelectAutoEqProfile(profile.id)
                                    onDismiss()
                                },
                            color = if (isCalActive) tokens.elevatedSurface else tokens.cardSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isCalActive) AccentAmber else tokens.borderSubtle
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (isCalActive) AppIcons.Check else AppIcons.Headphones,
                                            contentDescription = null,
                                            tint = AccentAmber,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = "${profile.brand} ${profile.model}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isCalActive) AccentAmber else tokens.textPrimary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "AutoEq ${profile.category} • Preamp ${String.format(Locale.US, "%+.1f dB", profile.preampDb)} • Harman Target",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textMuted
                                    )
                                }
                                TextButton(
                                    onClick = {
                                        onImportAutoEqAsPreset(profile)
                                        onDismiss()
                                    }
                                ) {
                                    Text(
                                        text = "As EQ",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.accentPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CreateCustomPresetDialog(
    initialName: String,
    currentConfig: PersistedDspConfig,
    onDismiss: () -> Unit,
    onConfirmCreate: (name: String, subtitle: String, pinAsFavorite: Boolean) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var name by remember(initialName) { mutableStateOf(initialName) }
    var subtitle by remember {
        mutableStateOf(
            String.format(
                Locale.US,
                "Custom 10-band EQ • Bass %.0f%% • Virt %.0f%% • Preamp %+.1f dB",
                currentConfig.bassBoostPercent,
                currentConfig.virtualizerPercent,
                currentConfig.preampDb
            )
        )
    }
    var pinFavorite by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        title = {
            Text(
                text = "Save Custom Preset",
                color = tokens.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = tokens.elevatedSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, tokens.borderSubtle)
                ) {
                    Text(
                        text = String.format(
                            Locale.US,
                            "Captures 10-Band EQ + Q, Bass %.0f%%, Virtualizer %.0f%%, Preamp %+.1f dB (%s) & Spatial DSP.",
                            currentConfig.bassBoostPercent,
                            currentConfig.virtualizerPercent,
                            currentConfig.preampDb,
                            if (currentConfig.autoPreamp) "Auto" else "Manual"
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accentSecondary,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Custom Preset Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it },
                    label = { Text("Notes / Description") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pin to ★ Favorites",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Adds to Home Widget & Quick Settings Tile cycle",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                    }
                    Switch(
                        checked = pinFavorite,
                        onCheckedChange = { pinFavorite = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = AccentAmber)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onConfirmCreate(name.trim(), subtitle.trim(), pinFavorite)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Save Preset", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun EditCustomPresetDialog(
    preset: EqPreset,
    isCurrentlyActivePreset: Boolean,
    isLiveCurveModified: Boolean,
    isPinnedFavorite: Boolean,
    currentConfig: PersistedDspConfig,
    onDismiss: () -> Unit,
    onConfirmEdit: (
        newName: String,
        newSubtitle: String,
        overwriteWithCurrentDspState: Boolean,
        pinAsFavorite: Boolean,
        preampDb: Float,
        bassBoostPercent: Float,
        virtualizerPercent: Float
    ) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var name by remember(preset.id) { mutableStateOf(preset.name) }
    var subtitle by remember(preset.id) { mutableStateOf(preset.subtitle) }
    var pinFavorite by remember(preset.id, isPinnedFavorite) { mutableStateOf(isPinnedFavorite) }
    var overwriteCurve by remember(preset.id) {
        mutableStateOf(isCurrentlyActivePreset && isLiveCurveModified)
    }
    var bassPercent by remember(preset.id) {
        mutableFloatStateOf(if (isCurrentlyActivePreset && isLiveCurveModified) currentConfig.bassBoostPercent else preset.bassBoostPercent)
    }
    var virtPercent by remember(preset.id) {
        mutableFloatStateOf(if (isCurrentlyActivePreset && isLiveCurveModified) currentConfig.virtualizerPercent else preset.virtualizerPercent)
    }
    var preampDb by remember(preset.id) {
        mutableFloatStateOf(if (isCurrentlyActivePreset && isLiveCurveModified) currentConfig.preampDb else preset.preampDb)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        title = {
            Text(
                text = "Edit Custom Preset",
                color = tokens.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Preset Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it },
                    label = { Text("Description / Notes") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Pin to ★ Favorites",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Switch(
                        checked = pinFavorite,
                        onCheckedChange = { pinFavorite = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = AccentAmber)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Update 10-Band Curve from Live EQ",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Overwrites stored bands & spatial stages with current sliders",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textMuted
                        )
                    }
                    Switch(
                        checked = overwriteCurve,
                        onCheckedChange = { checked ->
                            overwriteCurve = checked
                            if (checked) {
                                bassPercent = currentConfig.bassBoostPercent
                                virtPercent = currentConfig.virtualizerPercent
                                preampDb = currentConfig.preampDb
                            }
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = tokens.accentPrimary)
                    )
                }

                Text(
                    text = "Bass Boost: ${bassPercent.roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.accentPrimary
                )
                Slider(
                    value = bassPercent,
                    onValueChange = { bassPercent = it.roundToInt().toFloat() },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = tokens.accentPrimary, activeTrackColor = tokens.accentPrimary)
                )

                Text(
                    text = "Virtualizer: ${virtPercent.roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.accentSecondary
                )
                Slider(
                    value = virtPercent,
                    onValueChange = { virtPercent = it.roundToInt().toFloat() },
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(thumbColor = tokens.accentSecondary, activeTrackColor = tokens.accentSecondary)
                )

                Text(
                    text = String.format(Locale.US, "Preamp Gain: %+.1f dB", preampDb),
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.accentSecondary
                )
                Slider(
                    value = preampDb,
                    onValueChange = { preampDb = ((it * 10f).roundToInt()) / 10f },
                    valueRange = DspConstants.MIN_PREAMP_DB..DspConstants.MAX_PREAMP_DB,
                    colors = SliderDefaults.colors(thumbColor = tokens.accentSecondary, activeTrackColor = tokens.accentSecondary)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onConfirmEdit(
                            name.trim(),
                            subtitle.trim(),
                            overwriteCurve,
                            pinFavorite,
                            preampDb,
                            bassPercent,
                            virtPercent
                        )
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Save Changes", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun DeletePresetConfirmDialog(
    preset: EqPreset,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        icon = {
            Icon(
                imageVector = AppIcons.DeleteOutline,
                contentDescription = null,
                tint = AccentCoralRed
            )
        },
        title = {
            Text(
                text = "Delete Custom Preset?",
                color = tokens.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Text(
                text = "Are you sure you want to permanently delete \"${preset.name}\"? Any Bluetooth or per-app rules bound to this preset will revert to the default profile.",
                color = tokens.textSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmDelete()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentCoralRed,
                    contentColor = Color.White
                )
            ) {
                Text("Delete", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun SharePresetDialog(
    preset: EqPreset,
    onShareEqProFile: (EqPreset) -> Unit,
    onShareDeepLinkText: (EqPreset) -> Unit,
    onCopiedCode: () -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    val context = LocalContext.current
    val deepLink = remember(preset) { PresetShareHelper.encodeToDeepLink(preset) }
    val qrPayload = remember(preset) { com.equiliser.dsp.ecosystem.QrEqProCodec.encodePresetToQrString(preset) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        icon = {
            Icon(
                imageVector = AppIcons.Share,
                contentDescription = null,
                tint = tokens.accentPrimary
            )
        },
        title = {
            Text(
                text = "Share \"${preset.name}\"",
                color = tokens.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = String.format(
                        Locale.US,
                        "10-Band EQ • Bass %.0f%% • Virtualizer %.0f%% • Preamp %+.1f dB",
                        preset.bassBoostPercent,
                        preset.virtualizerPercent,
                        preset.preampDb
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.accentSecondary
                )

                // Instant phone-to-phone / phone-to-Mac/Windows QR preset transfer (.eqpro v2)
                QrCodeMatrixCanvas(
                    payload = qrPayload,
                    modifier = Modifier.size(188.dp)
                )
                Text(
                    text = "Scan QR from another phone, Mac, or Windows Equiliser Pro",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )

                Button(
                    onClick = {
                        onShareEqProFile(preset)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = if (tokens.isLight) Color.White else Color.Black
                    ),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Icon(AppIcons.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share .eqpro File", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        onShareDeepLinkText(preset)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, tokens.accentSecondary.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Text("Share Deep-Link / Code", color = tokens.accentSecondary, fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Equiliser Pro QR Preset", qrPayload))
                        onCopiedCode()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Icon(AppIcons.ContentCopy, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy QR Code (EQQR2:)", color = tokens.textSecondary)
                }

                OutlinedButton(
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Equiliser Pro Preset", deepLink))
                        onCopiedCode()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, tokens.borderSubtle),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Icon(AppIcons.ContentCopy, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Copy Share Link (eqpro://)", color = tokens.textSecondary)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun ImportEqProOrCodeDialog(
    onPickEqProFile: () -> Unit,
    onImportCodeOrJson: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var rawCode by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        title = {
            Text(
                text = "Import .eqpro File or Share Code",
                color = tokens.textPrimary,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        onDismiss()
                        onPickEqProFile()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = if (tokens.isLight) Color.White else Color.Black
                    ),
                    shape = RoundedCornerShape(11.dp)
                ) {
                    Icon(AppIcons.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Choose .eqpro / JSON File", fontWeight = FontWeight.Bold)
                }

                Text(
                    text = "Or paste a scanned EQQR2: QR code, eqpro://preset?data=... link, or .eqpro JSON below:",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textMuted
                )

                OutlinedTextField(
                    value = rawCode,
                    onValueChange = { rawCode = it },
                    label = { Text("EQQR2: code, eqpro:// link, or .eqpro JSON") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (rawCode.isNotBlank()) {
                        onImportCodeOrJson(rawCode.trim())
                        onDismiss()
                    }
                },
                enabled = rawCode.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentSecondary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Import Code", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = tokens.textSecondary)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoEqCatalogSheet(
    activeProfileId: String?,
    onDismiss: () -> Unit,
    onSelectProfile: (String?) -> Unit,
    onImportAsPreset: (AutoEqHeadphoneProfile) -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tokens = LocalEquiliserTokens.current
    var query by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf("All") }

    val results = remember(query, categoryFilter) {
        val searched = AutoEqDatabase.search(query)
        if (categoryFilter == "All") searched
        else searched.filter { it.category.equals(categoryFilter, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = tokens.cardSurface,
        contentColor = tokens.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AutoEQ Headphone Calibration (${AutoEqDatabase.profiles.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = tokens.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Applied in series before your creative 10-band EQ & remembered per device.",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textMuted
                    )
                }
                if (activeProfileId != null) {
                    TextButton(onClick = {
                        onSelectProfile(null)
                        onDismiss()
                    }) {
                        Text("Bypass", color = AccentCoralRed, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search Apple, Sony, Bose, Sennheiser, Samsung, IEM...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf("All", "TWS", "Over-Ear", "IEM", "Neckband", "In-Ear").forEach { cat ->
                    val sel = categoryFilter == cat
                    FilterChip(
                        selected = sel,
                        onClick = { categoryFilter = cat },
                        label = { Text(cat, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AccentAmber.copy(alpha = 0.2f),
                            selectedLabelColor = AccentAmber,
                            containerColor = tokens.elevatedSurface,
                            labelColor = tokens.textSecondary
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(results, key = { it.id }) { profile ->
                    val isSelected = profile.id == activeProfileId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSelectProfile(profile.id)
                                onDismiss()
                            },
                        color = if (isSelected) tokens.elevatedSurface else tokens.cardSurface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) AccentAmber else tokens.borderSubtle
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = AppIcons.Check,
                                            contentDescription = null,
                                            tint = AccentAmber,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        text = "${profile.brand} ${profile.model}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isSelected) AccentAmber else tokens.textPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "${profile.category} • Preamp ${String.format(Locale.US, "%+.1f dB", profile.preampDb)} • Parametric AutoEQ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textMuted
                                )
                            }
                            TextButton(
                                onClick = {
                                    onImportAsPreset(profile)
                                    onDismiss()
                                }
                            ) {
                                Text(
                                    text = "As EQ",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.accentPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SaveOrRenamePresetDialog(
    title: String,
    initialName: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var name by remember(initialName) { mutableStateOf(initialName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        title = {
            Text(text = title, color = tokens.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Preset Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isNotBlank()) {
                        onConfirm(name.trim())
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentPrimary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text(confirmText, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = tokens.textSecondary)
            }
        }
    )
}

@Composable
fun PasteAutoEqDialog(
    onDismiss: () -> Unit,
    onImport: (name: String, content: String) -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var presetName by remember { mutableStateOf("AutoEQ Headphone Profile") }
    var eqText by remember {
        mutableStateOf("GraphicEQ: 31 3.5; 62 3.0; 125 0.5; 250 -1.5; 500 -0.5; 1000 0.8; 2000 2.6; 4000 2.8; 8000 1.2; 16000 1.8")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tokens.cardSurface,
        title = {
            Text(
                text = "Import AutoEQ (.txt / GraphicEQ)",
                color = tokens.textPrimary,
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Paste any 10-band or 127-band 'GraphicEQ:' curve or Parametric filter list from AutoEq:",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text("Profile Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = eqText,
                    onValueChange = { eqText = it },
                    label = { Text("GraphicEQ: or Filter lines") },
                    minLines = 4,
                    maxLines = 7,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (eqText.isNotBlank()) {
                        onImport(presetName.trim().ifEmpty { "AutoEQ Import" }, eqText)
                        onDismiss()
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accentSecondary,
                    contentColor = if (tokens.isLight) Color.White else Color.Black
                )
            ) {
                Text("Import Curve", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = tokens.textSecondary)
            }
        }
    )
}

private data class QuickGuideTopic(
    val badge: String,
    val title: String,
    val summary: String,
    val tip: String,
    val isPrivacy: Boolean = false
)

@Composable
fun QuickGuideDialog(
    onGotIt: () -> Unit
) {
    val tokens = LocalEquiliserTokens.current
    var expandedIndex by remember { mutableIntStateOf(0) }

    val topics = remember {
        listOf(
            QuickGuideTopic(
                badge = "01",
                title = "Home Widget & Quick Settings Tile",
                summary = "Toggle Equiliser Pro ON/OFF and switch favorite presets directly from your Home Screen or Notification Shade.",
                tip = "Pin ★ any preset in the Preset Selector to customize your Widget buttons and Quick Settings Tile cycle."
            ),
            QuickGuideTopic(
                badge = "02",
                title = "Quick Bass & Preamp + Sleep Timer",
                summary = "Instant Bass Boost and Preamp Gain sliders on the main dashboard plus a smooth 15-second fade-out Sleep Timer.",
                tip = "Tap 'Sleep Timer' for 15m, 30m, 60m, or custom minutes — audio preamp fades out smoothly before shutting off DSP."
            ),
            QuickGuideTopic(
                badge = "03",
                title = "Smart Auto Preset Mode",
                summary = "Real-time 8-genre spectral matching across Hip-Hop/808, EDM, Rock, Podcast, Classical/Acoustic, Bollywood, Lo-Fi, and Cinema.",
                tip = "Tap 'Smart Auto-Adaptive' in Presets. Uses de-biased 5-band FFT + crest features with 2-tick dwell hysteresis."
            ),
            QuickGuideTopic(
                badge = "04",
                title = "3D Binaural Surround & 8D Orbit",
                summary = "Head-related spatial room staging and smooth 360-degree L/R orbital panning.",
                tip = "Open Spatial & Dynamics to tune Binaural Room Size, Surround Intensity, or toggle 8D Orbit."
            ),
            QuickGuideTopic(
                badge = "05",
                title = "AutoEQ Headphone Profiles & .eqpro Share",
                summary = "${AutoEqDatabase.profiles.size} built-in Harman-target headphone curves plus .eqpro preset sharing and full JSON backup.",
                tip = "Share any preset via .eqpro file or eqpro:// link, or export a full backup including Bluetooth & Per-App rules."
            ),
            QuickGuideTopic(
                badge = "06",
                title = "Per-App / Dynamics & Limiter",
                summary = "Global Mix or per-app audio session DSP, 4-band Multi-Band Compressor, and -0.1 dBFS brickwall limiter.",
                tip = "Auto-Preamp + Limiter prevent digital clipping even with heavy +7.5 dB sub-bass boosts."
            ),
            QuickGuideTopic(
                badge = "07",
                title = "Reactive Edge Glow",
                summary = "4-sided bass, vocal, or full-spectrum screen-edge lighting inside Equiliser Pro or over other apps.",
                tip = "Customize thickness, corner radius, glow blur, and 3-stop or bass-vs-vocal split colors."
            ),
            QuickGuideTopic(
                badge = "100% LOCAL",
                title = "On-Device Privacy Guarantee",
                summary = "Zero microphone voice recording, zero audio saved to disk, and zero network telemetry.",
                tip = "Equiliser Pro does not even request the INTERNET permission. All FFT visualization and DSP run 100% locally on your device.",
                isPrivacy = true
            )
        )
    }

    Dialog(
        onDismissRequest = onGotIt,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.93f)
                .heightIn(max = 640.dp),
            color = tokens.cardSurface,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "WELCOME TO EQUILISER PRO",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.accentPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Interactive Quick Guide",
                            style = MaterialTheme.typography.titleLarge,
                            color = tokens.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        color = AccentEmerald.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, AccentEmerald.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = AppIcons.Shield,
                                contentDescription = null,
                                tint = AccentEmerald,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "100% Local",
                                style = MaterialTheme.typography.labelSmall,
                                color = AccentEmerald,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Tap any feature below to inspect tips. Re-open anytime via ? Quick Guide in the top bar.",
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary
                )

                Spacer(modifier = Modifier.height(10.dp))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    topics.forEachIndexed { idx, topic ->
                        val isExpanded = expandedIndex == idx
                        val accent = if (topic.isPrivacy) AccentEmerald else tokens.accentPrimary
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { expandedIndex = if (isExpanded) -1 else idx },
                            color = if (isExpanded) accent.copy(alpha = 0.10f) else tokens.elevatedSurface,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isExpanded) accent.copy(alpha = 0.7f) else tokens.borderSubtle
                            )
                        ) {
                            Column(modifier = Modifier.padding(11.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Surface(
                                        color = accent.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = topic.badge,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = accent,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Text(
                                        text = topic.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = tokens.textPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = topic.summary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                                if (isExpanded) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = "Tip: ${topic.tip}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = onGotIt,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accentPrimary,
                        contentColor = if (tokens.isLight) Color.White else Color.Black
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = AppIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Got It", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
