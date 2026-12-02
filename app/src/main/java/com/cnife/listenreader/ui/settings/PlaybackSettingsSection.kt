package com.cnife.listenreader.ui.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.ui.components.LrCard
import com.cnife.listenreader.ui.components.SegmentedControl
import com.cnife.listenreader.ui.theme.Ink
import com.cnife.listenreader.ui.theme.Meta

@Composable
fun PlaybackSettingsSection(service: ReadingService) {
    val state by service.settings.collectAsStateWithLifecycle()
    PlaybackSettingsContent(state = state, onPrefetchChange = service::setPrefetchCount)
}

@Composable
internal fun PlaybackSettingsContent(
    state: SettingsState,
    onPrefetchChange: (Int) -> Unit,
) {
    LrCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("playback-section"),
        padding = PaddingValues(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingsSectionTitle("播放偏好", modifier = Modifier.weight(1f))
            Text(
                text = "对所有服务生效",
                style = MaterialTheme.typography.bodySmall,
                color = Meta,
                modifier = Modifier.testTag("prefetch-scope"),
            )
        }
        Text(
            text = "预取句数",
            style = MaterialTheme.typography.bodySmall,
            color = Meta,
            modifier = Modifier.padding(top = 16.dp),
        )
        SegmentedControl(
            options = listOf(
                "0" to "关闭",
                "2" to "2",
                "4" to "4",
                "6" to "6",
                "8" to "8",
            ),
            selectedKey = state.prefetchCount.toString(),
            onSelect = { key -> key.toIntOrNull()?.let(onPrefetchChange) },
            modifier = Modifier.padding(top = 8.dp),
            tagPrefix = "prefetch",
        )
        Text(
            text = if (state.prefetchCount == 0) {
                "预取已关闭。"
            } else {
                "播放当前句时预先合成后面 ${state.prefetchCount} 句，最多并行 2 句；与所选服务无关。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = Meta,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}
