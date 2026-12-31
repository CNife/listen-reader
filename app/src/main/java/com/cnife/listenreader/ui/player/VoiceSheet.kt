package com.cnife.listenreader.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.model.VoiceCatalogEntry
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.ui.components.CardDivider
import com.cnife.listenreader.ui.components.PillAction
import com.cnife.listenreader.ui.components.QuietAction
import com.cnife.listenreader.ui.components.SegmentedControl
import com.cnife.listenreader.ui.components.StatusLine
import com.cnife.listenreader.ui.theme.Ink
import com.cnife.listenreader.ui.theme.LrSheetShape
import com.cnife.listenreader.ui.theme.Meta
import com.cnife.listenreader.ui.theme.Primary
import com.cnife.listenreader.ui.theme.RuleStrong
import com.cnife.listenreader.ui.theme.Scrim
import com.cnife.listenreader.ui.theme.Selected
import com.cnife.listenreader.ui.theme.StickerOrange
import com.cnife.listenreader.ui.theme.Surface as CardSurface

private val VoiceVendorTabs = listOf(TtsVendor.MILI, TtsVendor.STEPFUN, TtsVendor.QWEN)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSheet(
    service: ReadingService,
    selectedVoice: String?,
    onDismiss: () -> Unit,
    selectedModel: String? = null,
    onOpenSettings: (() -> Unit)? = null,
) {
    val settings by service.settings.collectAsStateWithLifecycle()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = CardSurface,
        contentColor = Ink,
        scrimColor = Scrim,
        tonalElevation = 0.dp,
        shape = LrSheetShape,
        dragHandle = { VoiceSheetHandle() },
    ) {
        VoiceSheetContent(
            selectedVoice = selectedVoice ?: settings.voice,
            selectedModel = selectedModel ?: settings.ttsModel,
            state = settings,
            showVendorTabs = true,
            onSelect = { model, voice ->
                service.selectVoice(model, voice)
                onDismiss()
            },
            onPreview = { model, voice -> service.previewVoice(voice, model) },
            onOpenSettings = onOpenSettings,
            onDone = onDismiss,
        )
    }
}

@Composable
internal fun VoiceSheetHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(32.dp)
                .height(4.dp)
                .background(RuleStrong, RoundedCornerShape(2.dp)),
        )
    }
}

@Composable
internal fun VoiceSheetContent(
    selectedVoice: String,
    state: SettingsState,
    onSelect: (String, String) -> Unit,
    onPreview: (String, String) -> Unit,
    onDone: (() -> Unit)? = null,
    selectedModel: String = state.ttsModel,
    showVendorTabs: Boolean = false,
    onOpenSettings: (() -> Unit)? = null,
) {
    val initialModel = TtsModels.normalize(selectedModel)
    var browsedModel by rememberSaveable { mutableStateOf(initialModel) }
    val effectiveModel = if (showVendorTabs) browsedModel else initialModel
    val browsedVendor = TtsModels.vendorOf(effectiveModel)
    val activeVendor = TtsModels.vendorOf(TtsModels.normalize(state.ttsModel))
    val entries = Voices.entriesForModel(effectiveModel)
    val activeDotColor = Primary
    val warnDotColor = StickerOrange
    val optionDots = if (showVendorTabs) {
        VoiceVendorTabs.mapNotNull { vendor ->
            when {
                vendor == activeVendor -> vendor.name to activeDotColor
                vendor != TtsVendor.MILI && !state.keyConfiguredFor(vendor) -> vendor.name to warnDotColor
                else -> null
            }
        }.toMap()
    } else {
        emptyMap()
    }
    val selectedRowModel = TtsModels.normalize(selectedModel)
    val keyConfigured = state.keyConfiguredFor(browsedVendor)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 16.dp)
            .testTag("voice-sheet"),
    ) {
        Text("音色", style = MaterialTheme.typography.headlineSmall, color = Ink)
        if (showVendorTabs) {
            SegmentedControl(
                options = VoiceVendorTabs.map { it.name to it.displayName },
                selectedKey = browsedVendor.name,
                onSelect = { key ->
                    TtsVendor.entries.firstOrNull { it.name == key }?.let { vendor ->
                        browsedModel = TtsModels.modelFor(vendor)
                    }
                },
                modifier = Modifier.padding(top = 10.dp),
                tagPrefix = "voice-vendor",
                optionDots = optionDots,
            )
        }
        state.auditionError?.let { error ->
            StatusLine(
                title = "试听失败",
                description = error,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .testTag("voice-audition-error"),
            )
        }
        if (!keyConfigured) {
            StatusLine(
                title = "${browsedVendor.displayName} 尚未配置 Key",
                description = "配置后才能试听和朗读该服务的音色。",
                actionLabel = if (onOpenSettings != null) "去设置" else null,
                onAction = onOpenSettings,
                actionTag = "voice-go-settings",
                modifier = Modifier
                    .padding(top = 10.dp)
                    .testTag("voice-key-warning"),
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .testTag("voice-sheet-list"),
        ) {
            entries.forEachIndexed { index, entry ->
                VoiceSheetRow(
                    entry = entry,
                    selected = selectedRowModel == effectiveModel && selectedVoice == entry.id,
                    isAuditioning = state.isAuditioning && state.auditionVoice == entry.id,
                    onSelect = { voice -> onSelect(effectiveModel, voice) },
                    onPreview = { voice -> onPreview(effectiveModel, voice) },
                )
                if (index != entries.lastIndex) {
                    CardDivider(startIndent = 30.dp)
                }
            }
        }
        if (onDone != null) {
            Spacer(Modifier.height(12.dp))
            PillAction(
                text = "完成",
                onClick = onDone,
                modifier = Modifier.fillMaxWidth(),
                testTag = "voice-done",
            )
        }
    }
}

@Composable
private fun VoiceSheetRow(
    entry: VoiceCatalogEntry,
    selected: Boolean,
    isAuditioning: Boolean,
    onSelect: (String) -> Unit,
    onPreview: (String) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .testTag("voice-option-${entry.id}")
            .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(entry.id) })
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .border(1.5.dp, if (selected) Selected else RuleStrong, CircleShape)
                .padding(3.dp)
                .background(if (selected) Selected else CardSurface.copy(alpha = 0f), CircleShape),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.titleMedium,
                color = Ink,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            if (entry.subtitle.isNotBlank()) {
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Meta,
                )
            }
        }
        if (isAuditioning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(12.dp)
                        .testTag("voice-audition-progress"),
                    color = Meta,
                    strokeWidth = 1.5.dp,
                )
                Text(
                    text = "合成中",
                    style = MaterialTheme.typography.bodySmall,
                    color = Meta,
                )
            }
        } else {
            QuietAction(
                text = "试听",
                onClick = { onPreview(entry.id) },
                testTag = "voice-preview-${entry.id}",
            )
        }
    }
}
