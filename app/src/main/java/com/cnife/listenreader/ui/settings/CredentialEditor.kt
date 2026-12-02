package com.cnife.listenreader.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.cnife.listenreader.service.TestState
import com.cnife.listenreader.ui.components.LrDialog
import com.cnife.listenreader.ui.components.LrTextField
import com.cnife.listenreader.ui.components.PillAction
import com.cnife.listenreader.ui.components.QuietAction

internal data class CredentialField(
    val value: String,
    val onValueChange: (String) -> Unit,
    val label: String,
    val testTag: String,
    val placeholder: String? = null,
    val masked: Boolean = false,
    val supportingText: String? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CredentialEditor(
    fields: List<CredentialField>,
    canSave: Boolean,
    test: TestState,
    unsavedChanges: Boolean,
    unsavedHintTag: String,
    showClear: Boolean,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onClear: () -> Unit,
    saveTag: String,
    testTag: String,
    testStatusTag: String,
    clearTag: String,
    clearTitle: String,
    clearBody: String,
    clearConfirmTag: String,
    clearCancelTag: String,
) {
    var showClearDialog by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        fields.forEachIndexed { index, field ->
            LrTextField(
                value = field.value,
                onValueChange = field.onValueChange,
                label = field.label,
                placeholder = field.placeholder,
                visualTransformation = if (field.masked) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                supportingText = field.supportingText,
                modifier = Modifier.padding(top = if (index == 0) 12.dp else 8.dp),
                testTag = field.testTag,
            )
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PillAction(
                text = "保存",
                onClick = onSave,
                enabled = canSave,
                testTag = saveTag,
            )
            QuietAction(
                text = if (test is TestState.Running) "测试中…" else "测试连接",
                onClick = onTest,
                enabled = test !is TestState.Running && !unsavedChanges,
                testTag = testTag,
            )
            if (showClear) {
                QuietAction(
                    text = "清除 Key",
                    onClick = { showClearDialog = true },
                    testTag = clearTag,
                )
            }
            if (unsavedChanges && canSave) {
                Text(
                    text = "先保存再测试",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .testTag(unsavedHintTag),
                )
            }
        }
        TestStatus(test, testTag = testStatusTag)
    }

    if (showClearDialog) {
        LrDialog(
            title = clearTitle,
            body = clearBody,
            confirmLabel = "清除",
            onConfirm = {
                onClear()
                showClearDialog = false
            },
            onDismiss = { showClearDialog = false },
            confirmTag = clearConfirmTag,
            dismissTag = clearCancelTag,
        )
    }
}
