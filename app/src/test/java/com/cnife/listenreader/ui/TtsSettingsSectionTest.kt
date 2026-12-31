package com.cnife.listenreader.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.model.TtsModels
import com.cnife.listenreader.model.TtsVendor
import com.cnife.listenreader.model.Voices
import com.cnife.listenreader.service.SettingsState
import com.cnife.listenreader.service.TestState
import com.cnife.listenreader.testing.FakeReadingService
import com.cnife.listenreader.ui.settings.SettingsScreen
import com.cnife.listenreader.ui.settings.TtsSettingsSection
import com.cnife.listenreader.ui.theme.ListenReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TtsSettingsSectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setSection(service: FakeReadingService) {
        composeRule.setContent {
            ListenReaderTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TtsSettingsSection(service = service)
                }
            }
        }
    }

    @Test
    fun `summary and form follow the selected service`() {
        val service = FakeReadingService()
        setSection(service)

        composeRule.onNodeWithTag("tts-active-vendor").assertTextContains("本地 mili-tts")
        composeRule.onNodeWithTag("tts-active-model").assertTextContains(TtsModels.MILI_ZH_EN_V03)
        composeRule.onNodeWithTag("tts-status").assertTextContains("本地离线 · 无需 Key")
        composeRule.onNodeWithTag("tts-mili-offline").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-warning").assertDoesNotExist()
        composeRule.onNodeWithTag("tts-key").assertDoesNotExist()
        composeRule.onNodeWithTag("tts-clear-key").assertDoesNotExist()
        composeRule.onNodeWithText("测试本地合成").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("林溪")

        composeRule.onNodeWithTag("tts-service-QWEN").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(TtsModels.QWEN_FLASH, service.settings.value.ttsModel)
        assertEquals(Voices.LONGANHUAN, service.settings.value.voice)
        composeRule.onNodeWithTag("tts-active-vendor").assertTextContains("千问")
        composeRule.onNodeWithTag("tts-active-model").assertTextContains(TtsModels.QWEN_FLASH)
        composeRule.onNodeWithTag("tts-status").assertTextContains("缺少 Key")
        composeRule.onNodeWithTag("tts-warning").assertIsDisplayed()
        composeRule.onNodeWithText("千问 API Key").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("龙安欢")
        composeRule.onNodeWithText("自建").assertDoesNotExist()

        composeRule.onNodeWithTag("tts-service-STEPFUN").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(TtsModels.MINI, service.settings.value.ttsModel)
        assertEquals(Voices.WENROU, service.settings.value.voice)
        composeRule.onNodeWithText("StepFun API Key").assertIsDisplayed()

        composeRule.onNodeWithTag("tts-service-MILI").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(TtsModels.MILI_ZH_EN_V03, service.settings.value.ttsModel)
        assertEquals(Voices.LINXI, service.settings.value.voice)
        composeRule.onNodeWithTag("tts-key").assertDoesNotExist()
    }

    @Test
    fun `saving keys updates the summary and empty input keeps save disabled`() {
        val service = FakeReadingService()
        setSection(service)

        composeRule.onNodeWithTag("tts-service-STEPFUN").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tts-save").assertIsNotEnabled()
        composeRule.onNodeWithTag("tts-key").performTextInput("sk-stepfun-test")
        composeRule.onNodeWithTag("tts-save").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals("sk-stepfun-test", service.lastSavedStepFunKey)
        composeRule.onNodeWithTag("tts-status").assertTextContains("已配置")
        composeRule.onNodeWithTag("tts-warning").assertDoesNotExist()
        composeRule.onNodeWithTag("tts-message").assertTextContains("已保存 StepFun Key")

        composeRule.onNodeWithTag("tts-service-QWEN").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tts-key").performScrollTo().performTextInput("sk-qwen-test")
        composeRule.onNodeWithTag("tts-save").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("sk-qwen-test", service.lastSavedQwenKey)
        composeRule.onNodeWithTag("tts-status").assertTextContains("已配置")
    }

    @Test
    fun `clearing a credential asks for confirmation and resets the summary`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(
                ttsModel = TtsModels.MINI,
                voice = Voices.WENROU,
                stepFunKeyConfigured = true,
            ),
        )
        setSection(service)

        composeRule.onNodeWithTag("tts-clear-key").performScrollTo().performClick()
        composeRule.onNodeWithTag("tts-clear-confirm").performClick()
        composeRule.waitForIdle()

        assertEquals(TtsVendor.STEPFUN, service.lastClearedTtsVendor)
        assertFalse(service.settings.value.stepFunKeyConfigured)
        composeRule.onNodeWithTag("tts-status").assertTextContains("缺少 Key")
        composeRule.onNodeWithTag("tts-clear-key").assertDoesNotExist()
    }

    @Test
    fun `voice sheet opens for the current service and applies a selection`() {
        val service = FakeReadingService()
        setSection(service)

        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("林溪")
        composeRule.onNodeWithTag("tts-voice-button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice-vendor-MILI").assertDoesNotExist()
        composeRule.onNodeWithTag("voice-option-${Voices.SUQING}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(Voices.SUQING, service.settings.value.voice)
        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("苏晴")
    }

    @Test
    fun `local synthesis test button shows success and failure states`() {
        val service = FakeReadingService()
        setSection(service)

        service.miliTestResult = TestState.Success("本地合成成功（1.2 秒）")
        composeRule.onNodeWithTag("tts-test").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tts-test-status")
            .assertTextContains("本地合成成功", substring = true)

        service.miliTestResult = TestState.Failure("加载本地语音模型失败")
        composeRule.onNodeWithTag("tts-test").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tts-test-status")
            .assertTextContains("加载本地语音模型失败", substring = true)
    }

    @Test
    fun `test connection shows success and failure states`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(
                ttsModel = TtsModels.MINI,
                voice = Voices.WENROU,
                stepFunKeyConfigured = true,
            ),
        )
        setSection(service)

        service.stepFunTestResult = TestState.Success("连接成功，已合成试听音频")
        composeRule.onNodeWithTag("tts-test").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tts-test-status")
            .assertTextContains("连接成功", substring = true)

        service.stepFunTestResult = TestState.Failure("StepFun Key 无效或已过期")
        composeRule.onNodeWithTag("tts-test").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tts-test-status")
            .assertTextContains("无效", substring = true)
    }

    @Test
    fun `settings screen exposes the four sections`() {
        val service = FakeReadingService()
        composeRule.setContent {
            ListenReaderTheme {
                SettingsScreen(service = service, onBack = {})
            }
        }

        composeRule.onNodeWithText("朗读").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-section").assertIsDisplayed()
        composeRule.onNodeWithTag("playback-section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("清洗").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("llm-settings-section").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("外观").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("维护").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("maintenance-section").performScrollTo().assertIsDisplayed()
    }
}
