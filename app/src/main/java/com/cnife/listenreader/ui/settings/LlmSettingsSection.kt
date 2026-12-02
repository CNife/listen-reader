package com.cnife.listenreader.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cnife.listenreader.model.LlmDefaults
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.ui.components.LrCard
import com.cnife.listenreader.ui.theme.Meta

@Composable
fun LlmSettingsSection(
    state: SettingsState,
    onSave: (endpoint: String, key: String, model: String) -> Unit,
    onTest: () -> Unit,
    onClearKey: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var endpoint by rememberSaveable(state.llmEndpoint) { mutableStateOf(state.llmEndpoint) }
    var model by rememberSaveable(state.llmModel) { mutableStateOf(state.llmModel) }
    var key by rememberSaveable { mutableStateOf("") }

    LrCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("llm-settings-section"),
        padding = PaddingValues(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingsSectionTitle("LLM 清洗", modifier = Modifier.weight(1f))
            Text(
                text = if (state.llmKeyConfigured) "已配置" else "未配置",
                style = MaterialTheme.typography.bodySmall,
                color = Meta,
                modifier = Modifier.testTag("llm-key-state"),
            )
        }
        Text(
            text = if (state.llmKeyConfigured) {
                "Key 已加密保存。留空 Key 输入框不会改动它。"
            } else {
                "还没有配置 LLM，分段会按规则进行。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Meta,
            modifier = Modifier
                .padding(top = 4.dp)
                .testTag("llm-key-hint"),
        )
        CredentialEditor(
            fields = listOf(
                CredentialField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = "端点",
                    testTag = "llm-endpoint",
                    placeholder = "https://openrouter.ai/api/v1",
                ),
                CredentialField(
                    value = model,
                    onValueChange = { model = it },
                    label = "模型",
                    testTag = "llm-model",
                    placeholder = "openai/gpt-4.1-mini",
                ),
                CredentialField(
                    value = key,
                    onValueChange = { key = it },
                    label = "API Key",
                    testTag = "llm-key",
                    placeholder = if (state.llmKeyConfigured) "留空表示保留已保存的 Key" else "sk-…",
                    masked = true,
                ),
            ),
            canSave = endpoint.isNotBlank() || model.isNotBlank() || key.isNotBlank(),
            test = state.llmTest,
            unsavedChanges = endpoint.trim().ifBlank { LlmDefaults.ENDPOINT } !=
                state.llmEndpoint.trim().ifBlank { LlmDefaults.ENDPOINT } ||
                model.trim().ifBlank { LlmDefaults.MODEL } !=
                state.llmModel.trim().ifBlank { LlmDefaults.MODEL } ||
                key.isNotBlank(),
            unsavedHintTag = "llm-unsaved",
            showClear = state.llmKeyConfigured,
            onSave = {
                onSave(endpoint, key, model)
                key = ""
            },
            onTest = onTest,
            onClear = onClearKey,
            saveTag = "llm-save",
            testTag = "llm-test",
            testStatusTag = "llm-test-status",
            clearTag = "llm-clear-key",
            clearTitle = "清除 LLM Key？",
            clearBody = "清除后分段会回退为规则分段，需要重新填写 Key 才能启用 LLM 清洗。",
            clearConfirmTag = "llm-clear-confirm",
            clearCancelTag = "llm-clear-cancel",
        )
        state.llmMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = Meta,
                modifier = Modifier
                    .padding(top = 8.dp)
                    .testTag("llm-message"),
            )
        }
    }
}
