package com.cnife.listenreader.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cnife.listenreader.core.ErrorKind
import com.cnife.listenreader.model.ClipStatus
import com.cnife.listenreader.service.PlayerSegment
import com.cnife.listenreader.service.PlayerState
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.ui.components.CardDivider
import com.cnife.listenreader.ui.components.LrCard
import com.cnife.listenreader.ui.components.PillAction
import com.cnife.listenreader.ui.components.StatusDot
import com.cnife.listenreader.ui.components.StatusLine
import com.cnife.listenreader.ui.theme.Canvas
import com.cnife.listenreader.ui.theme.CurrentBg
import com.cnife.listenreader.ui.theme.Hairline
import com.cnife.listenreader.ui.theme.Ink
import com.cnife.listenreader.ui.theme.Link
import com.cnife.listenreader.ui.theme.LrPillShape
import com.cnife.listenreader.ui.theme.Meta
import com.cnife.listenreader.ui.theme.MetaOnCanvas
import com.cnife.listenreader.ui.theme.Muted
import com.cnife.listenreader.ui.theme.ReadingTextStyle
import com.cnife.listenreader.ui.theme.StickerSky
import com.cnife.listenreader.ui.theme.Sunken
import kotlinx.coroutines.flow.first

@Composable
fun PlayerScreen(
    service: ReadingService,
    resourceId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by service.player.collectAsStateWithLifecycle()
    val notificationPermission = rememberNotificationPermission()
    var showVoiceSheet by remember { mutableStateOf(false) }
    var showSpeedSheet by remember { mutableStateOf(false) }
    val showPermissionHint = notificationPermission.required && !notificationPermission.granted
    val showNoAudioHint = !state.isPreparing && !state.segments.any { it.status == ClipStatus.READY }
    val headerCount = 1 +
        (if (showPermissionHint) 1 else 0) +
        (if (state.error != null) 1 else 0) +
        (if (showNoAudioHint) 1 else 0)
    val listState = rememberLazyListState()
    val titleScrolledOut by remember {
        derivedStateOf {
            val visible = listState.layoutInfo.visibleItemsInfo
            visible.isNotEmpty() && visible.none { it.index == 0 && it.offset + it.size > 0 }
        }
    }
    val topBarCollapsed = state.resourceId != null && titleScrolledOut
    val panelAlpha by animateFloatAsState(
        targetValue = if (topBarCollapsed) 1f else 0f,
        animationSpec = tween(160),
        label = "topbar-panel",
    )
    var scrolledResourceId by remember { mutableStateOf<String?>(null) }
    val follow by rememberUpdatedState(state.follow)

    LaunchedEffect(resourceId) {
        if (resourceId.isNotBlank() && state.resourceId != resourceId) {
            service.openResource(resourceId)
        }
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start && follow) service.setFollow(false)
        }
    }
    LaunchedEffect(state.resourceId, state.currentIndex, state.follow, state.segments.size, headerCount) {
        if (state.segments.isEmpty()) return@LaunchedEffect
        val fresh = scrolledResourceId != state.resourceId
        if (!state.follow) {
            scrolledResourceId = state.resourceId
            return@LaunchedEffect
        }
        val segmentOffset = state.segments.indexOfFirst { it.index == state.currentIndex }
        if (segmentOffset < 0) return@LaunchedEffect
        val targetIndex = if (state.currentIndex == 0) 0 else segmentOffset + headerCount
        val offset = if (state.currentIndex == 0) {
            0
        } else {
            val viewportHeight = listState.layoutInfo.viewportSize.height
            val height = if (viewportHeight > 0) {
                viewportHeight
            } else {
                snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
            }
            -(height / 3)
        }
        if (fresh) {
            listState.scrollToItem(targetIndex, offset)
        } else {
            listState.animateScrollToItem(targetIndex, offset)
        }
        scrolledResourceId = state.resourceId
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Canvas),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            PlayerTopBar(
                state = state,
                collapsed = topBarCollapsed,
                panelAlpha = panelAlpha,
                onBack = onBack,
                onOpenSettings = onOpenSettings,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (state.resourceId == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Canvas)
                            .padding(20.dp),
                    ) {
                        LrCard(
                            modifier = Modifier.fillMaxWidth(),
                            padding = PaddingValues(24.dp),
                        ) {
                            Text(
                                text = "没有正在播放的内容",
                                style = MaterialTheme.typography.headlineMedium,
                                color = Ink,
                            )
                            Text(
                                text = "从资料库选择一篇内容，或先保存一段文本。",
                                modifier = Modifier.padding(top = 8.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Muted,
                            )
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Canvas)
                                .testTag("player-lyrics"),
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 8.dp,
                                end = 8.dp,
                                top = 4.dp,
                                bottom = 40.dp,
                            ),
                        ) {
                            item {
                                TitleBlock(
                                    state = state,
                                    modifier = Modifier
                                        .padding(horizontal = 12.dp)
                                        .padding(top = 8.dp, bottom = 12.dp),
                                )
                                CardDivider(modifier = Modifier.padding(horizontal = 12.dp))
                            }
                            if (showPermissionHint) {
                                item {
                                    NotificationPermissionHint(
                                        state = notificationPermission,
                                        modifier = Modifier
                                            .padding(start = 12.dp, end = 12.dp, top = 12.dp),
                                    )
                                }
                            }
                            if (state.error != null) {
                                item {
                                    ErrorLine(
                                        errorMessage = state.error?.message.orEmpty(),
                                        errorKind = state.error?.kind,
                                        service = service,
                                        currentIndex = state.currentIndex,
                                        onOpenSettings = onOpenSettings,
                                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp),
                                    )
                                }
                            }
                            if (showNoAudioHint) {
                                item {
                                    StatusLine(
                                        title = "还没有音频",
                                        description = "播放时会合成音频，并缓存在本机。",
                                        actionLabel = "设置",
                                        onAction = onOpenSettings,
                                        modifier = Modifier
                                            .padding(start = 12.dp, end = 12.dp, top = 12.dp)
                                            .testTag("player-no-cache"),
                                    )
                                }
                            }
                            items(state.segments, key = { it.index }) { segment ->
                                SegmentRow(
                                    segment = segment,
                                    isCurrent = segment.index == state.currentIndex,
                                    isPast = segment.index < state.currentIndex,
                                    onClick = { service.seekToSegment(segment.index) },
                                    onRetry = { service.retrySegment(segment.index) },
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .height(18.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Canvas.copy(alpha = panelAlpha), Canvas.copy(alpha = 0f)),
                                    ),
                                ),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(28.dp)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(Canvas.copy(alpha = 0f), Canvas),
                                    ),
                                ),
                        )
                        PlayerRecallCapsule(
                            visible = !state.follow && state.segments.isNotEmpty(),
                            label = "回到第 ${state.currentIndex + 1} 段",
                            onClick = { service.setFollow(true) },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 16.dp, bottom = 14.dp),
                        )
                    }
                }
            }
            if (state.resourceId != null) {
                state.skippedSegment?.let { index ->
                    Text(
                        text = "第 ${index + 1} 段朗读失败，已跳过",
                        style = MaterialTheme.typography.bodySmall,
                        color = MetaOnCanvas,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                    )
                }
                PlayerDock(
                    state = state,
                    onPlayPause = service::togglePlay,
                    onPrevious = service::previousSegment,
                    onNext = service::nextSegment,
                    onSpeedClick = { showSpeedSheet = true },
                    onToggleFollow = service::toggleFollow,
                    onSleepTimer = service::setSleepTimer,
                    onVoiceClick = { showVoiceSheet = true },
                    onSeekSegment = service::seekToSegment,
                )
            }
        }
    }

    if (showVoiceSheet) {
        VoiceSheet(
            service = service,
            selectedVoice = state.activeTrack?.voice,
            selectedModel = state.activeTrack?.model,
            onOpenSettings = {
                showVoiceSheet = false
                onOpenSettings()
            },
            onDismiss = { showVoiceSheet = false },
        )
    }
    if (showSpeedSheet) {
        SpeedSheet(
            speed = state.speed,
            onSpeedChange = service::setSpeed,
            onDismiss = { showSpeedSheet = false },
        )
    }
}

@Composable
private fun PlayerTopBar(
    state: PlayerState,
    collapsed: Boolean,
    panelAlpha: Float,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Canvas)
                .windowInsetsPadding(WindowInsets.statusBars),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = Ink,
                    )
                }
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    PlayerTopBarTitle(state = state, visible = collapsed)
                    PlayerTopBarBadge(
                        currentIndex = state.currentIndex,
                        total = state.segments.size,
                        visible = !collapsed && state.segments.isNotEmpty(),
                    )
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("player-settings"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "设置",
                        tint = Ink,
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Hairline.copy(alpha = panelAlpha)),
        )
    }
}

@Composable
private fun PlayerTopBarTitle(
    state: PlayerState,
    visible: Boolean,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(120)),
    ) {
        Column(modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleMedium,
                color = Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("player-topbar-title"),
            )
            Text(
                text = "${state.currentIndex + 1} / ${state.segments.size} 段",
                style = MaterialTheme.typography.bodySmall,
                color = MetaOnCanvas,
                maxLines = 1,
                modifier = Modifier.testTag("player-topbar-progress"),
            )
        }
    }
}

@Composable
private fun PlayerTopBarBadge(
    currentIndex: Int,
    total: Int,
    visible: Boolean,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(120)),
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .background(Sunken, LrPillShape)
                .padding(horizontal = 10.dp, vertical = 3.dp)
                .testTag("player-progress-badge"),
        ) {
            Text(
                text = "${currentIndex + 1} / $total",
                style = MaterialTheme.typography.labelMedium,
                color = MetaOnCanvas,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PlayerRecallCapsule(
    visible: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.92f),
        exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.92f),
        modifier = modifier,
    ) {
        PillAction(
            text = label,
            onClick = onClick,
            testTag = "player-recall",
        )
    }
}

@Composable
private fun TitleBlock(
    state: PlayerState,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color = StickerSky, size = 6.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = state.sourceLabel.ifBlank { "内容" },
                style = MaterialTheme.typography.labelSmall,
                color = MetaOnCanvas,
            )
        }
        Text(
            text = state.title,
            modifier = Modifier
                .padding(top = 8.dp)
                .testTag("player-title"),
            style = MaterialTheme.typography.displayMedium,
            color = Ink,
        )
        Text(
            text = playerMeta(state),
            modifier = Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MetaOnCanvas,
        )
    }
}

private fun playerMeta(state: PlayerState): String {
    val segments = state.segments.size
    val minutes = ((state.totalDurationMs + 59_999L) / 60_000L).toInt()
    val percent = if (segments > 0) {
        ((state.currentIndex + 1) * 100 / segments).coerceIn(0, 100)
    } else {
        0
    }
    return buildString {
        if (segments > 0) append("$segments 段")
        if (minutes > 0) {
            if (isNotEmpty()) append(" · ")
            append("约 $minutes 分钟")
        }
        if (segments > 0) {
            if (isNotEmpty()) append(" · ")
            append("已听 $percent%")
        }
    }
}

@Composable
private fun ErrorLine(
    errorMessage: String,
    errorKind: ErrorKind?,
    service: ReadingService,
    currentIndex: Int,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    StatusLine(
        title = "出错",
        description = errorMessage,
        actionLabel = if (errorKind == ErrorKind.NO_KEY) "去设置" else "重试这句",
        onAction = {
            if (errorKind == ErrorKind.NO_KEY) onOpenSettings() else service.retrySegment(currentIndex)
        },
        modifier = modifier.testTag("player-error"),
    )
}

@Composable
private fun SegmentRow(
    segment: PlayerSegment,
    isCurrent: Boolean,
    isPast: Boolean,
    onClick: () -> Unit,
    onRetry: () -> Unit,
) {
    val textColor = if (isPast && !isCurrent) Muted else Ink
    val backgroundColor by animateColorAsState(
        targetValue = if (isCurrent) CurrentBg else CurrentBg.copy(alpha = 0f),
        animationSpec = tween(150),
        label = "segment-bg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("player-segment-${segment.index}")
            .semantics { selected = isCurrent }
            .clip(RoundedCornerShape(10.dp))
            .background(backgroundColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = segment.text,
            style = ReadingTextStyle.copy(
                color = textColor,
                fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
            ),
            modifier = Modifier.weight(1f),
        )
        if (segment.status == ClipStatus.SYNTHESIZING && isCurrent) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(12.dp)
                    .testTag("player-segment-${segment.index}-synthesizing"),
                color = Meta,
                strokeWidth = 1.5.dp,
            )
        }
        if (segment.status == ClipStatus.ERROR) {
            TextButton(
                onClick = onRetry,
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .testTag("player-retry-${segment.index}"),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                Text(
                    text = "重试",
                    style = MaterialTheme.typography.labelMedium,
                    color = Link,
                )
            }
        }
    }
}
