package com.cnife.listenreader.ui

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.core.ErrorKind
import com.cnife.listenreader.core.UiError
import com.cnife.listenreader.model.ClipStatus
import com.cnife.listenreader.model.SegmentKind
import com.cnife.listenreader.model.SourceKind
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.AudioTrackInfo
import com.cnife.listenreader.service.PlayerSegment
import com.cnife.listenreader.service.PlayerState
import com.cnife.listenreader.service.ReadingService
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.testing.FakeReadingService
import com.cnife.listenreader.ui.player.PlayerScreen
import com.cnife.listenreader.ui.theme.ListenReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class PlayerScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun playerState() = PlayerState(
        resourceId = "r1",
        title = "测试文章",
        sourceKind = SourceKind.TEXT,
        sourceLabel = "粘贴文本",
        segments = listOf(
            PlayerSegment(0, "第一句朗读文字。", SegmentKind.PARAGRAPH, 1_200L, ClipStatus.READY),
            PlayerSegment(1, "第二句朗读文字。", SegmentKind.PARAGRAPH, 1_000L, ClipStatus.READY),
            PlayerSegment(2, "第三句朗读文字。", SegmentKind.PARAGRAPH, 0L, ClipStatus.SYNTHESIZING),
        ),
        currentIndex = 1,
        positionInSegmentMs = 300L,
        totalDurationMs = 3_400L,
        isPlaying = false,
        activeTrack = AudioTrackInfo("t1", TtsModels.MINI, Voices.WENROU),
    )

    private fun setPlayerScreen(
        service: ReadingService,
        onOpenSettings: () -> Unit = {},
    ) {
        composeRule.setContent {
            ListenReaderTheme {
                PlayerScreen(
                    service = service,
                    resourceId = "r1",
                    onBack = {},
                    onOpenSettings = onOpenSettings,
                )
            }
        }
    }

    private fun longPlayerState(currentIndex: Int, follow: Boolean = true) = PlayerState(
        resourceId = "r1",
        title = "长文章",
        sourceKind = SourceKind.TEXT,
        sourceLabel = "粘贴文本",
        segments = (0 until 60).map {
            PlayerSegment(it, "第${it + 1}句朗读文字。", SegmentKind.PARAGRAPH, 1_000L, ClipStatus.READY)
        },
        currentIndex = currentIndex,
        totalDurationMs = 60_000L,
        activeTrack = AudioTrackInfo("t1", TtsModels.MINI, Voices.WENROU),
        follow = follow,
    )

    private fun scrollToSegment(index: Int) {
        composeRule.onNodeWithTag("player-lyrics")
            .performScrollToNode(hasTestTag("player-segment-$index"))
        composeRule.waitForIdle()
    }

    @Test
    fun `title and lyrics render with the current segment highlighted`() {
        val service = FakeReadingService(initialPlayer = playerState())
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-lyrics")
            .performScrollToNode(hasTestTag("player-title"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player-title").assertTextContains("测试文章")
        composeRule.onNodeWithText("粘贴文本").assertIsDisplayed()
        scrollToSegment(0)
        scrollToSegment(1)
        composeRule.onNodeWithTag("player-segment-1").assertIsSelected()
        composeRule.onNodeWithTag("player-segment-0").assertIsNotSelected()
        composeRule.onNodeWithText("第二句朗读文字。").assertIsDisplayed()
    }

    @Test
    fun `tapping a lyric row seeks to that segment`() {
        val service = FakeReadingService(initialPlayer = playerState())
        setPlayerScreen(service)

        scrollToSegment(2)
        composeRule.onNodeWithTag("player-segment-2").performClick()
        composeRule.waitForIdle()

        assertEquals(2, service.lastSeekIndex)
        composeRule.onNodeWithTag("player-segment-2").assertIsSelected()
    }

    @Test
    fun `play button toggles playback`() {
        val service = FakeReadingService(initialPlayer = playerState())
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-hero-play").performClick()
        composeRule.waitForIdle()

        assertTrue(service.player.value.isPlaying)
        composeRule.onNodeWithContentDescription("暂停").assertExists()

        composeRule.onNodeWithTag("player-hero-play").performClick()
        composeRule.waitForIdle()
        assertEquals(false, service.player.value.isPlaying)
    }

    @Test
    fun `speed chip opens slider sheet and updates speed live`() {
        val service = FakeReadingService(initialPlayer = playerState())
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-speed").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("speed-sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("speed-value").assertTextContains("1.0×")
        composeRule.onNodeWithTag("speed-slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { it(1.5f) }
        composeRule.waitForIdle()

        assertEquals(1.5f, service.speedChanges.last(), 0.001f)
        composeRule.onNodeWithTag("speed-value").assertTextContains("1.5×")
        composeRule.onNodeWithTag("speed-reset").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1.0f, service.speedChanges.last(), 0.001f)
        composeRule.onNodeWithTag("speed-value").assertTextContains("1.0×")
    }

    @Test
    fun `no key error offers a settings shortcut`() {
        var openedSettings = false
        val state = playerState().copy(
            segments = playerState().segments.map { it.copy(status = ClipStatus.PENDING) },
            error = UiError("尚未配置 StepFun Key，请到设置填写后再播放", ErrorKind.NO_KEY),
        )
        val service = FakeReadingService(initialPlayer = state)
        setPlayerScreen(service, onOpenSettings = { openedSettings = true })

        composeRule.onNodeWithTag("player-lyrics")
            .performScrollToNode(hasTestTag("player-error"))
        composeRule.onNodeWithTag("player-error").assertIsDisplayed()
        composeRule.onNodeWithText("去设置").performClick()
        composeRule.waitForIdle()

        assertTrue(openedSettings)
    }

    @Test
    fun `voice entry opens the voice sheet`() {
        val service = FakeReadingService(
            initialPlayer = playerState(),
            initialSettings = SettingsState(ttsModel = TtsModels.MINI, voice = Voices.WENROU),
        )
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-voice").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice-sheet").assertIsDisplayed()
        composeRule.onNodeWithText("音色").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-option-${Voices.WENROU}").assertIsSelected()
    }

    @Test
    fun `voice sheet selects a voice from another vendor atomically`() {
        val service = FakeReadingService(
            initialPlayer = playerState(),
            initialSettings = SettingsState(
                ttsModel = TtsModels.MINI,
                voice = Voices.WENROU,
                qwenKeyConfigured = true,
            ),
        )
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-voice").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice-vendor-QWEN")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice-option-${Voices.LOONGJOHN}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice-sheet").assertDoesNotExist()
        assertEquals(listOf(TtsModels.QWEN_FLASH to Voices.LOONGJOHN), service.selectedVoices)
        assertEquals(TtsModels.QWEN_FLASH, service.settings.value.ttsModel)
        assertEquals(Voices.LOONGJOHN, service.settings.value.voice)
    }

    @Test
    fun `voice sheet key warning closes the sheet and opens settings`() {
        var openedSettings = false
        val service = FakeReadingService(
            initialPlayer = playerState(),
            initialSettings = SettingsState(ttsModel = TtsModels.MINI, voice = Voices.WENROU),
        )
        setPlayerScreen(service, onOpenSettings = { openedSettings = true })

        composeRule.onNodeWithTag("player-voice").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice-key-warning").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-go-settings")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice-sheet").assertDoesNotExist()
        assertTrue(openedSettings)
    }

    @Test
    fun `top bar shows progress badge instead of static title at document top`() {
        val service = FakeReadingService(initialPlayer = playerState())
        setPlayerScreen(service)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player-progress-badge").assertIsDisplayed()
        composeRule.onNodeWithTag("player-topbar-title").assertDoesNotExist()
        composeRule.onNodeWithText("正在朗读").assertDoesNotExist()
        composeRule.onNodeWithTag("player-settings").assertIsDisplayed()
    }

    @Test
    fun `top bar fades in article title and segment progress after title scrolls away`() {
        val service = FakeReadingService(initialPlayer = longPlayerState(currentIndex = 20))
        setPlayerScreen(service)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player-topbar-title").assertIsDisplayed()
        composeRule.onNodeWithTag("player-topbar-title").assertTextContains("长文章")
        composeRule.onNodeWithTag("player-topbar-progress").assertTextContains("21 / 60 段")
        composeRule.onNodeWithTag("player-progress-badge").assertDoesNotExist()
    }

    @Test
    fun `progress bar click seeks to the target segment`() {
        val service = FakeReadingService(initialPlayer = playerState())
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-progress").performTouchInput {
            click(Offset(width * 0.75f, height / 2f))
        }
        composeRule.waitForIdle()

        assertEquals(2, service.lastSeekIndex)
    }

    @Test
    fun `progress bar click maps uncached segments using estimated durations`() {
        val state = playerState().copy(
            segments = listOf(
                PlayerSegment(0, "一二", SegmentKind.PARAGRAPH, 0L, ClipStatus.PENDING),
                PlayerSegment(1, "三四", SegmentKind.PARAGRAPH, 0L, ClipStatus.PENDING),
                PlayerSegment(2, "五六", SegmentKind.PARAGRAPH, 0L, ClipStatus.PENDING),
            ),
            currentIndex = 0,
            totalDurationMs = 1_500L,
        )
        val service = FakeReadingService(initialPlayer = state)
        setPlayerScreen(service)

        composeRule.onNodeWithTag("player-progress").performTouchInput {
            click(Offset(width * 0.5f, height / 2f))
        }
        composeRule.waitForIdle()

        assertEquals(1, service.lastSeekIndex)
    }

    @Test
    fun `error segment offers a retry action`() {
        val state = playerState().copy(
            segments = playerState().segments.map {
                if (it.index == 1) it.copy(status = ClipStatus.ERROR) else it
            },
        )
        val service = FakeReadingService(initialPlayer = state)
        setPlayerScreen(service)

        scrollToSegment(1)
        composeRule.onNodeWithTag("player-retry-1").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(1), service.retriedSegments)
    }

    @Test
    fun `follow mode scrolls to the current segment`() {
        val service = FakeReadingService(initialPlayer = longPlayerState(currentIndex = 20))
        setPlayerScreen(service)

        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player-segment-20").assertIsDisplayed()
    }

    @Test
    fun `follow mode keeps the current segment anchored as the reading advances`() {
        val service = FakeReadingService(initialPlayer = longPlayerState(currentIndex = 20))
        setPlayerScreen(service)
        composeRule.waitForIdle()
        val anchorY = composeRule.onNodeWithTag("player-segment-20")
            .fetchSemanticsNode().positionInRoot.y

        repeat(5) { service.nextSegment() }
        composeRule.waitForIdle()

        assertEquals(25, service.player.value.currentIndex)
        val advancedY = composeRule.onNodeWithTag("player-segment-25")
            .fetchSemanticsNode().positionInRoot.y
        assertEquals(anchorY, advancedY, 10f)
    }

    @Test
    fun `follow anchor realigns when a header hint appears mid playback`() {
        val service = FakeReadingService(initialPlayer = longPlayerState(currentIndex = 20))
        setPlayerScreen(service)
        composeRule.waitForIdle()
        val anchorY = composeRule.onNodeWithTag("player-segment-20")
            .fetchSemanticsNode().positionInRoot.y

        service.updatePlayer {
            it.copy(error = UiError("合成失败，请稍后重试", ErrorKind.SERVER))
        }
        composeRule.waitForIdle()

        composeRule.waitForIdle()
        val realignedY = composeRule.onNodeWithTag("player-segment-20")
            .fetchSemanticsNode().positionInRoot.y
        assertEquals(anchorY, realignedY, 10f)
    }

    @Test
    fun `free browsing does not auto scroll`() {
        val service = FakeReadingService(
            initialPlayer = longPlayerState(currentIndex = 20, follow = false),
        )
        setPlayerScreen(service)

        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player-segment-20").assertDoesNotExist()
    }

    @Test
    fun `switching back to follow scrolls to the current segment`() {
        val service = FakeReadingService(
            initialPlayer = longPlayerState(currentIndex = 20, follow = false),
        )
        setPlayerScreen(service)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player-segment-20").assertDoesNotExist()

        service.setFollow(true)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player-segment-20").assertIsDisplayed()
    }

    @Test
    fun `free browsing shows recall capsule that returns to current segment and re-enables follow`() {
        val service = FakeReadingService(
            initialPlayer = longPlayerState(currentIndex = 20, follow = false),
        )
        setPlayerScreen(service)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("player-recall").assertIsDisplayed()
        composeRule.onNodeWithText("回到第 21 段").assertIsDisplayed()
        composeRule.onNodeWithTag("player-recall").performClick()
        composeRule.waitForIdle()

        assertTrue(service.player.value.follow)
        composeRule.onNodeWithTag("player-segment-20").assertIsDisplayed()
    }

    @Test
    fun `dragging in follow mode switches to free browsing and later advancement stays put`() {
        val service = FakeReadingService(initialPlayer = longPlayerState(currentIndex = 20))
        setPlayerScreen(service)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("player-segment-20").assertIsDisplayed()

        composeRule.onNodeWithTag("player-lyrics").performTouchInput {
            swipeUp(durationMillis = 1500)
        }
        composeRule.waitForIdle()

        assertFalse(service.player.value.follow)

        repeat(15) { service.nextSegment() }
        composeRule.waitForIdle()

        assertEquals(35, service.player.value.currentIndex)
        composeRule.onNodeWithTag("player-segment-35").assertDoesNotExist()
    }
}
