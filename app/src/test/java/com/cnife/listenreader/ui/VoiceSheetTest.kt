package com.cnife.listenreader.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.service.StorageUsage
import com.cnife.listenreader.ui.player.VoiceSheetContent
import com.cnife.listenreader.ui.theme.ListenReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class VoiceSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setContent(
        state: SettingsState = SettingsState(),
        selectedVoice: String = Voices.DEFAULT,
        selectedModel: String = state.ttsModel,
        showVendorTabs: Boolean = true,
        onOpenSettings: (() -> Unit)? = null,
    ): Pair<MutableList<Pair<String, String>>, MutableList<Pair<String, String>>> {
        val selected = mutableListOf<Pair<String, String>>()
        val previewed = mutableListOf<Pair<String, String>>()
        composeRule.setContent {
            ListenReaderTheme {
                VoiceSheetContent(
                    selectedVoice = selectedVoice,
                    selectedModel = selectedModel,
                    state = state,
                    showVendorTabs = showVendorTabs,
                    onSelect = { model, voice -> selected += model to voice },
                    onPreview = { model, voice -> previewed += model to voice },
                    onOpenSettings = onOpenSettings,
                )
            }
        }
        return selected to previewed
    }

    @Test
    fun `mili voices render with linxi selected by default and vendor tabs visible`() {
        setContent()

        assertEquals(3, Voices.entriesForModel(TtsModels.MILI_ZH_EN_V03).size)
        composeRule.onNodeWithTag("voice-option-${Voices.LINXI}").assertIsSelected()
        composeRule.onNodeWithText("林溪").assertIsDisplayed()
        composeRule.onNodeWithText("苏晴").assertIsDisplayed()
        composeRule.onNodeWithText("陆川").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-vendor-MILI").assertIsSelected()
        composeRule.onNodeWithTag("voice-vendor-STEPFUN").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-vendor-QWEN").assertIsDisplayed()
    }

    @Test
    fun `step-tts-mini voices render with the current one selected and support scrolling to all 27 voices`() {
        setContent(
            state = SettingsState(ttsModel = TtsModels.MINI, voice = Voices.WENROU),
            selectedVoice = Voices.WENROU,
        )

        assertEquals(27, Voices.entriesForModel(TtsModels.MINI).size)
        composeRule.onNodeWithTag("voice-option-${Voices.WENROU}").assertIsSelected()
        composeRule.onNodeWithText("磁性男声").assertIsDisplayed()
        composeRule.onNodeWithText("元气少女").assertIsDisplayed()
        composeRule.onNodeWithText("邻家姐姐").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-vendor-STEPFUN").assertIsSelected()
        composeRule.onNodeWithTag("voice-option-zhixingjiejie").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `qwen-audio-3-0-tts-flash renders all 12 official system voices`() {
        setContent(
            state = SettingsState(ttsModel = TtsModels.QWEN_FLASH, voice = Voices.LONGANHUAN),
            selectedVoice = Voices.LONGANHUAN,
        )

        assertEquals(12, Voices.entriesForModel(TtsModels.QWEN_FLASH).size)
        composeRule.onNodeWithTag("voice-vendor-QWEN").assertIsSelected()
        composeRule.onNodeWithText("龙安风悦").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-option-${Voices.LONGANHUAN}")
            .performScrollTo()
            .assertIsSelected()
        composeRule.onNodeWithTag("voice-option-${Voices.LOONGJOHN}").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `selecting a voice and previewing it invoke the callbacks with the browsed model`() {
        val (selected, previewed) = setContent(
            state = SettingsState(ttsModel = TtsModels.MINI, voice = Voices.WENROU),
            selectedVoice = Voices.WENROU,
        )

        composeRule.onNodeWithTag("voice-option-${Voices.LINJIA}").performClick()
        composeRule.onNodeWithTag("voice-preview-${Voices.YUANQI}").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(TtsModels.MINI to Voices.LINJIA), selected)
        assertEquals(listOf(TtsModels.MINI to Voices.YUANQI), previewed)
    }

    @Test
    fun `switching vendor tab browses another provider and previews with that model`() {
        val (selected, previewed) = setContent()

        composeRule.onNodeWithTag("voice-vendor-QWEN").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice-option-${Voices.LINXI}").assertDoesNotExist()
        composeRule.onNodeWithText("龙安风悦").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-option-${Voices.LONGANFENGYUE}").assertIsNotSelected()
        composeRule.onNodeWithTag("voice-preview-${Voices.LONGANFENGYUE}").performClick()
        composeRule.waitForIdle()

        assertTrue(selected.isEmpty())
        assertEquals(listOf(TtsModels.QWEN_FLASH to Voices.LONGANFENGYUE), previewed)

        composeRule.onNodeWithTag("voice-option-${Voices.LONGANFENGYUE}").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(TtsModels.QWEN_FLASH to Voices.LONGANFENGYUE), selected)
    }

    @Test
    fun `unconfigured cloud vendor shows a key warning with a settings shortcut`() {
        var openedSettings = false
        setContent(onOpenSettings = { openedSettings = true })

        composeRule.onNodeWithTag("voice-vendor-STEPFUN").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice-key-warning").assertIsDisplayed()
        composeRule.onNodeWithText("StepFun 尚未配置 Key").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-go-settings").performClick()
        composeRule.waitForIdle()

        assertTrue(openedSettings)
    }

    @Test
    fun `configured cloud vendor shows no key warning`() {
        setContent(
            state = SettingsState(
                ttsModel = TtsModels.MILI_ZH_EN_V03,
                voice = Voices.LINXI,
                stepFunKeyConfigured = true,
            ),
        )

        composeRule.onNodeWithTag("voice-vendor-STEPFUN").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice-key-warning").assertDoesNotExist()
        composeRule.onNodeWithText("温柔女声").assertIsDisplayed()
    }

    @Test
    fun `settings reuse hides the vendor tabs`() {
        setContent(showVendorTabs = false)

        composeRule.onNodeWithTag("voice-vendor-MILI").assertDoesNotExist()
        composeRule.onNodeWithTag("voice-option-${Voices.LINXI}").assertIsSelected()
    }

    @Test
    fun `audition error and progress are shown`() {
        setContent(
            state = SettingsState(
                ttsModel = TtsModels.MINI,
                voice = Voices.CIXING,
                stepFunKeyConfigured = true,
                isAuditioning = true,
                auditionVoice = Voices.CIXING,
                auditionError = "需要联网合成，请联网后重试",
                storage = StorageUsage(0, 0),
            ),
        )

        composeRule.onNodeWithTag("voice-option-${Voices.CIXING}").performScrollTo()
        composeRule.onNodeWithText("合成中").assertIsDisplayed()
        composeRule.onNodeWithTag("voice-audition-error").assertExists()
        composeRule.onNodeWithText("需要联网合成", substring = true).assertIsDisplayed()
    }
}
