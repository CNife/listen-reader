package com.cnife.listenreader.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.ui.components.CardDivider
import com.cnife.listenreader.ui.components.LrCard
import com.cnife.listenreader.ui.components.openExternalUrl

@Composable
fun MaintenanceSection(service: ReadingService) {
    val state by service.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { service.refreshStorageUsage() }
    MaintenanceCard(
        state = state,
        onClear = service::clearOldAudioTracks,
        onAutoCheckChange = service::setAutoCheckUpdate,
        onCheck = service::checkForUpdate,
        onOpen = { url -> openExternalUrl(context, url) },
    )
}

@Composable
internal fun MaintenanceCard(
    state: SettingsState,
    onClear: () -> Unit,
    onAutoCheckChange: (Boolean) -> Unit,
    onCheck: () -> Unit,
    onOpen: (String) -> Unit,
) {
    LrCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("maintenance-section"),
        padding = PaddingValues(20.dp),
    ) {
        StorageBody(state = state, onClear = onClear)
        Spacer(Modifier.height(16.dp))
        CardDivider()
        Spacer(Modifier.height(16.dp))
        UpdateBody(
            update = state.update,
            onAutoCheckChange = onAutoCheckChange,
            onCheck = onCheck,
            onOpen = onOpen,
        )
    }
}
