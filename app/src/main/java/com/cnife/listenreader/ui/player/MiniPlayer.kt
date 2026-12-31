package com.cnife.listenreader.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.PlayerSegment
import com.cnife.listenreader.service.PlayerState
import com.cnife.listenreader.ui.components.PlaybackProgress
import com.cnife.listenreader.ui.theme.CurrentBg
import com.cnife.listenreader.ui.theme.Hairline
import com.cnife.listenreader.ui.theme.Ink
import com.cnife.listenreader.ui.theme.Link
import com.cnife.listenreader.ui.theme.LrSheetShape
import com.cnife.listenreader.ui.theme.LrUtilityShape
import com.cnife.listenreader.ui.theme.Meta
import com.cnife.listenreader.ui.theme.OnPrimary
import com.cnife.listenreader.ui.theme.Primary
import com.cnife.listenreader.ui.theme.Scrim
import com.cnife.listenreader.ui.theme.Surface as CardSurface
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToLong

@Composable
fun PlayerDock(
    state: PlayerState,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSpeedClick: () -> Unit,
    onToggleFollow: () -> Unit,
    onSleepTimer: (Int?) -> Unit,
    onVoiceClick: () -> Unit,
    onSeekSegment: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = state.totalDurationMs
    val segmentStart = state.segments
        .take(state.currentIndex)
        .sumOf { segmentProgressMs(it) }
    val elapsed = segmentStart + state.positionInSegmentMs
    val progress = if (total > 0) (elapsed.toFloat() / total).coerceIn(0f, 1f) else 0f
    val seekable = total > 0 && state.segments.isNotEmpty()

    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 12.dp,
                shape = LrSheetShape,
                clip = false,
                ambientColor = Scrim,
                spotColor = Scrim,
            )
            .background(CardSurface, LrSheetShape)
            .testTag("mini-player"),
    ) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Hairline),
            )
            Column(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatTime(elapsed), style = tabularTime(), color = Meta)
                    Text(formatTime(total), style = tabularTime(), color = Meta)
                }
                PlaybackProgress(
                    progress = progress,
                    onSeek = if (seekable) {
                        { fraction -> onSeekSegment(seekSegmentIndex(state.segments, fraction, total)) }
                    } else {
                        null
                    },
                    seekLabel = if (seekable) {
                        { fraction ->
                            val targetMs = (total * fraction.coerceIn(0f, 1f)).roundToLong().coerceIn(0L, total)
                            val targetIndex = seekSegmentIndex(state.segments, fraction, total)
                            "${formatTime(targetMs)} · 第 ${targetIndex + 1} 段"
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.testTag("player-progress"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    IconButton(
                        onClick = onPrevious,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipPrevious,
                            contentDescription = "上一句",
                            tint = Ink,
                        )
                    }
                    Spacer(Modifier.width(18.dp))
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Primary, CircleShape)
                            .clickable(role = Role.Button, onClick = onPlayPause)
                            .testTag("player-hero-play"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.isPlaying) "暂停" else "播放",
                            tint = OnPrimary,
                        )
                    }
                    Spacer(Modifier.width(18.dp))
                    IconButton(
                        onClick = onNext,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SkipNext,
                            contentDescription = "下一句",
                            tint = Ink,
                        )
                    }
                }
                if (state.isPreparing) {
                    Text(
                        text = "正在合成…",
                        style = MaterialTheme.typography.bodySmall,
                        color = Meta,
                        modifier = Modifier.testTag("player-preparing"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DockTool(
                        value = "${formatSpeed(state.speed)}×",
                        label = "倍速",
                        active = !isDefaultSpeed(state.speed),
                        onClick = onSpeedClick,
                        testTag = "player-speed",
                        modifier = Modifier.weight(1f),
                    )
                    DockTool(
                        value = Voices.DISPLAY[state.activeTrack?.voice] ?: "音色",
                        label = state.activeTrack?.model?.let { vendorShortName(TtsModels.vendorOf(it)) } ?: "未选择",
                        active = false,
                        onClick = onVoiceClick,
                        testTag = "player-voice",
                        modifier = Modifier.weight(1f),
                    )
                    DockTool(
                        value = if (state.follow) "跟随朗读" else "自由浏览",
                        label = "跟随",
                        active = state.follow,
                        onClick = onToggleFollow,
                        testTag = "player-follow",
                        modifier = Modifier.weight(1f),
                    )
                    SleepTimerButton(
                        state = state,
                        onSelectMinutes = onSleepTimer,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DockTool(
    value: String,
    label: String,
    onClick: () -> Unit,
    active: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    valueTag: String? = null,
) {
    Column(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(LrUtilityShape)
            .then(
                if (active) {
                    Modifier.background(CurrentBg, LrUtilityShape)
                } else {
                    Modifier
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Link else Ink,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (active) Link else Meta,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun tabularTime(): TextStyle = MaterialTheme.typography.bodySmall.copy(
    fontSize = 12.5.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum",
    color = Meta,
)

private fun segmentProgressMs(segment: PlayerSegment): Long =
    if (segment.durationMs > 0) segment.durationMs else 0L

private fun seekSegmentIndex(
    segments: List<PlayerSegment>,
    fraction: Float,
    totalMs: Long,
): Int {
    if (segments.isEmpty()) return 0
    val target = (totalMs * fraction.coerceIn(0f, 1f)).roundToLong()
    var accumulated = 0L
    for (segment in segments) {
        val duration = segmentProgressMs(segment)
        if (duration > 0L && target < accumulated + duration) return segment.index
        accumulated += duration
    }
    return segments.last().index
}

internal fun vendorShortName(vendor: TtsVendor): String = when (vendor) {
    TtsVendor.MILI -> "本地"
    TtsVendor.STEPFUN -> "StepFun"
    TtsVendor.QWEN -> "千问"
}

internal fun isDefaultSpeed(speed: Float): Boolean = abs(speed - 1.0f) < 0.001f

internal fun formatTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0) / 1000).toInt()
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

internal fun formatSpeed(speed: Float): String =
    "%.1f".format(Locale.US, round(speed * 10f) / 10f)
