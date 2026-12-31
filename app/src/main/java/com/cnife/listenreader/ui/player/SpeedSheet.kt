package com.cnife.listenreader.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cnife.listenreader.ui.components.QuietAction
import com.cnife.listenreader.ui.theme.Hairline
import com.cnife.listenreader.ui.theme.Ink
import com.cnife.listenreader.ui.theme.LrSheetShape
import com.cnife.listenreader.ui.theme.Meta
import com.cnife.listenreader.ui.theme.OnPrimary
import com.cnife.listenreader.ui.theme.Primary
import com.cnife.listenreader.ui.theme.Scrim
import com.cnife.listenreader.ui.theme.Sunken
import com.cnife.listenreader.ui.theme.Surface as CardSurface
import kotlin.math.round

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeedSheet(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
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
        SpeedSheetContent(
            speed = speed,
            onSpeedChange = onSpeedChange,
        )
    }
}

@Composable
internal fun SpeedSheetContent(
    speed: Float,
    onSpeedChange: (Float) -> Unit,
) {
    val current = snapSpeed(speed)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 4.dp, bottom = 20.dp)
            .testTag("speed-sheet"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${formatSpeed(current)}×",
                modifier = Modifier
                    .align(Alignment.Center)
                    .testTag("speed-value"),
                style = MaterialTheme.typography.displayLarge.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum",
                ),
                color = Ink,
            )
            QuietAction(
                text = "恢复 1×",
                onClick = { onSpeedChange(1.0f) },
                enabled = !isDefaultSpeed(current),
                modifier = Modifier.align(Alignment.TopEnd),
                testTag = "speed-reset",
            )
        }
        Slider(
            value = current,
            onValueChange = { onSpeedChange(snapSpeed(it)) },
            valueRange = 0.5f..2.0f,
            steps = 14,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .testTag("speed-slider"),
            colors = SliderDefaults.colors(
                thumbColor = Primary,
                activeTrackColor = Primary,
                inactiveTrackColor = Sunken,
                activeTickColor = OnPrimary,
                inactiveTickColor = Hairline,
            ),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            listOf("0.5×", "1.0×", "1.5×", "2.0×").forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = Meta,
                )
            }
        }
    }
}

internal fun snapSpeed(speed: Float): Float =
    (round(speed.coerceIn(0.5f, 2.0f) * 10f) / 10f).coerceIn(0.5f, 2.0f)
