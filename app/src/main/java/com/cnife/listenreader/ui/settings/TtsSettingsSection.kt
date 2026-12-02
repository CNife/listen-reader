package com.cnife.listenreader.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cnife.listenreader.model.SelfDefaults
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.ui.components.CardDivider
import com.cnife.listenreader.ui.components.LrCard
import com.cnife.listenreader.ui.components.QuietAction
import com.cnife.listenreader.ui.components.SegmentedControl
import com.cnife.listenreader.ui.components.StatusDot
import com.cnife.listenreader.ui.player.VoiceSheetContent
import com.cnife.listenreader.ui.player.VoiceSheetHandle
import com.cnife.listenreader.ui.theme.Ink
import com.cnife.listenreader.ui.theme.LrSheetShape
import com.cnife.listenreader.ui.theme.LrUtilityShape
import com.cnife.listenreader.ui.theme.Meta
import com.cnife.listenreader.ui.theme.RuleStrong
import com.cnife.listenreader.ui.theme.Scrim
import com.cnife.listenreader.ui.theme.StickerOrange
import com.cnife.listenreader.ui.theme.Sunken
import com.cnife.listenreader.ui.theme.Surface

@Composable
fun TtsSettingsSection(service: ReadingService) {
    val state by service.settings.collectAsStateWithLifecycle()
    TtsSettingsContent(
        state = state,
        onModelChange = service::setModel,
        onSaveStepFunKey = service::saveStepFunKey,
        onSaveQwenKey = service::saveQwenKey,
        onSaveSelfConfig = service::saveSelfConfig,
        onClearCredential = service::clearTtsCredential,
        onTestStepFun = service::testStepFun,
        onTestQwen = service::testQwen,
        onTestSelf = service::testSelf,
        onVoiceChange = service::setVoice,
        onPreviewVoice = service::previewVoice,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TtsSettingsContent(
    state: SettingsState,
    onModelChange: (String) -> Unit,
    onSaveStepFunKey: (String) -> Unit,
    onSaveQwenKey: (String) -> Unit,
    onSaveSelfConfig: (String, String) -> Unit,
    onClearCredential: (TtsVendor) -> Unit,
    onTestStepFun: () -> Unit,
    onTestQwen: () -> Unit,
    onTestSelf: () -> Unit,
    onVoiceChange: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
) {
    var stepFunKeyInput by rememberSaveable { mutableStateOf("") }
    var qwenKeyInput by rememberSaveable { mutableStateOf("") }
    var selfKeyInput by rememberSaveable { mutableStateOf("") }
    var selfEndpointInput by rememberSaveable(state.selfEndpoint) { mutableStateOf(state.selfEndpoint) }
    var showVoiceSheet by rememberSaveable { mutableStateOf(false) }

    val vendor = TtsModels.vendorOf(state.ttsModel)
    val configured = state.activeTtsKeyConfigured
    val missingText = if (vendor == TtsVendor.SELF) "缺少地址" else "缺少 Key"

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LrCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tts-section"),
            padding = PaddingValues(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.activeVendorName,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = Ink,
                        modifier = Modifier.testTag("tts-active-vendor"),
                    )
                    Text(
                        text = state.ttsModel,
                        style = MaterialTheme.typography.bodySmall,
                        color = Meta,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .testTag("tts-active-model"),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(color = if (configured) RuleStrong else StickerOrange)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (configured) "已配置" else missingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (configured) Meta else Ink,
                        modifier = Modifier.testTag("tts-status"),
                    )
                }
            }

            if (!configured) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .background(Sunken, LrUtilityShape)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("tts-warning"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(color = StickerOrange)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "所选服务$missingText，朗读无法开始。填入并保存后立即生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Ink,
                    )
                }
            }

            SegmentedControl(
                options = TtsVendor.entries.map { it.name to it.displayName },
                selectedKey = vendor.name,
                onSelect = { key ->
                    TtsVendor.entries.firstOrNull { it.name == key }?.let { selected ->
                        onModelChange(TtsModels.modelFor(selected))
                    }
                },
                modifier = Modifier.padding(top = 14.dp),
                tagPrefix = "tts-service",
            )
            Text(
                text = "切换服务后，打开中的资源会用新服务重新合成音轨。",
                style = MaterialTheme.typography.bodySmall,
                color = Meta,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .testTag("tts-switch-hint"),
            )

            when (vendor) {
                TtsVendor.STEPFUN -> CredentialEditor(
                    fields = listOf(
                        CredentialField(
                            value = stepFunKeyInput,
                            onValueChange = { stepFunKeyInput = it },
                            label = "StepFun API Key",
                            testTag = "tts-key",
                            placeholder = "sk-…",
                            masked = true,
                            supportingText = if (state.stepFunKeyConfigured) "留空保存不会改动已存 Key。" else null,
                        ),
                    ),
                    canSave = stepFunKeyInput.isNotBlank(),
                    test = state.stepFunTest,
                    showClear = state.stepFunKeyConfigured,
                    onSave = {
                        onSaveStepFunKey(stepFunKeyInput)
                        stepFunKeyInput = ""
                    },
                    onTest = onTestStepFun,
                    onClear = { onClearCredential(TtsVendor.STEPFUN) },
                    saveTag = "tts-save",
                    testTag = "tts-test",
                    testStatusTag = "tts-test-status",
                    clearTag = "tts-clear-key",
                    clearTitle = "清除 StepFun Key？",
                    clearBody = "清除后需要重新填写 Key 才能继续朗读。",
                    clearConfirmTag = "tts-clear-confirm",
                    clearCancelTag = "tts-clear-cancel",
                )

                TtsVendor.QWEN -> CredentialEditor(
                    fields = listOf(
                        CredentialField(
                            value = qwenKeyInput,
                            onValueChange = { qwenKeyInput = it },
                            label = "千问 API Key",
                            testTag = "tts-key",
                            placeholder = "sk-…",
                            masked = true,
                            supportingText = if (state.qwenKeyConfigured) "留空保存不会改动已存 Key。" else null,
                        ),
                    ),
                    canSave = qwenKeyInput.isNotBlank(),
                    test = state.qwenTest,
                    showClear = state.qwenKeyConfigured,
                    onSave = {
                        onSaveQwenKey(qwenKeyInput)
                        qwenKeyInput = ""
                    },
                    onTest = onTestQwen,
                    onClear = { onClearCredential(TtsVendor.QWEN) },
                    saveTag = "tts-save",
                    testTag = "tts-test",
                    testStatusTag = "tts-test-status",
                    clearTag = "tts-clear-key",
                    clearTitle = "清除千问 Key？",
                    clearBody = "清除后需要重新填写 Key 才能继续朗读。",
                    clearConfirmTag = "tts-clear-confirm",
                    clearCancelTag = "tts-clear-cancel",
                )

                TtsVendor.SELF -> CredentialEditor(
                    fields = listOf(
                        CredentialField(
                            value = selfEndpointInput,
                            onValueChange = { selfEndpointInput = it },
                            label = "服务地址",
                            testTag = "tts-endpoint",
                            placeholder = SelfDefaults.BASE_URL,
                        ),
                        CredentialField(
                            value = selfKeyInput,
                            onValueChange = { selfKeyInput = it },
                            label = "服务 Key（可选）",
                            testTag = "tts-key",
                            placeholder = "服务端未开启鉴权时留空",
                            masked = true,
                            supportingText = if (state.selfKeyConfigured) "留空保存不会改动已存 Key。" else "服务端未开启鉴权时可留空。",
                        ),
                    ),
                    canSave = selfEndpointInput.isNotBlank(),
                    test = state.selfTest,
                    showClear = state.selfKeyConfigured,
                    onSave = {
                        onSaveSelfConfig(selfEndpointInput, selfKeyInput)
                        selfKeyInput = ""
                    },
                    onTest = onTestSelf,
                    onClear = { onClearCredential(TtsVendor.SELF) },
                    saveTag = "tts-save",
                    testTag = "tts-test",
                    testStatusTag = "tts-test-status",
                    clearTag = "tts-clear-key",
                    clearTitle = "清除自建服务 Key？",
                    clearBody = "清除后需要重新填写 Key 才能继续朗读。",
                    clearConfirmTag = "tts-clear-confirm",
                    clearCancelTag = "tts-clear-cancel",
                )
            }

            state.ttsMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = Meta,
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag("tts-message"),
                )
            }

            Spacer(Modifier.height(16.dp))
            CardDivider()
            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "音色",
                        style = MaterialTheme.typography.bodySmall,
                        color = Meta,
                    )
                    Text(
                        text = Voices.DISPLAY[state.voice] ?: state.voice,
                        style = MaterialTheme.typography.titleMedium,
                        color = Ink,
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .testTag("tts-current-voice"),
                    )
                }
                QuietAction(
                    text = "切换",
                    onClick = { showVoiceSheet = true },
                    testTag = "tts-voice-button",
                )
            }
        }
    }

    if (showVoiceSheet) {
        ModalBottomSheet(
            onDismissRequest = { showVoiceSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = Surface,
            scrimColor = Scrim,
            tonalElevation = 0.dp,
            shape = LrSheetShape,
            dragHandle = { VoiceSheetHandle() },
        ) {
            VoiceSheetContent(
                selectedVoice = state.voice,
                state = state,
                onSelect = { voice ->
                    onVoiceChange(voice)
                    showVoiceSheet = false
                },
                onPreview = onPreviewVoice,
                onDone = { showVoiceSheet = false },
            )
        }
    }
}
