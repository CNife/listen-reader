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
import androidx.compose.ui.test.performTextClearance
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
import org.junit.Assert.assertTrue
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

        composeRule.onNodeWithTag("tts-active-vendor").assertTextContains("StepFun")
        composeRule.onNodeWithTag("tts-active-model").assertTextContains(TtsModels.MINI)
        composeRule.onNodeWithTag("tts-status").assertTextContains("缺少 Key")
        composeRule.onNodeWithTag("tts-warning").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-save").assertIsNotEnabled()

        composeRule.onNodeWithTag("tts-service-QWEN").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(TtsModels.QWEN_FLASH, service.settings.value.ttsModel)
        assertEquals(Voices.LONGANHUAN, service.settings.value.voice)
        composeRule.onNodeWithTag("tts-active-vendor").assertTextContains("千问")
        composeRule.onNodeWithTag("tts-active-model").assertTextContains(TtsModels.QWEN_FLASH)
        composeRule.onNodeWithText("千问 API Key").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("龙安欢")

        composeRule.onNodeWithTag("tts-service-SELF").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(TtsModels.SELF, service.settings.value.ttsModel)
        assertEquals(Voices.SERENA, service.settings.value.voice)
        composeRule.onNodeWithTag("tts-endpoint").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("Serena")
    }

    @Test
    fun `self service without endpoint reports a missing address`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(ttsModel = TtsModels.SELF, selfEndpoint = ""),
        )
        setSection(service)

        composeRule.onNodeWithTag("tts-status").assertTextContains("缺少地址")
        composeRule.onNodeWithTag("tts-warning").assertIsDisplayed()
        composeRule.onNodeWithTag("tts-save").assertIsNotEnabled()
    }

    @Test
    fun `saving keys updates the summary and empty input keeps save disabled`() {
        val service = FakeReadingService()
        setSection(service)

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
    fun `self credential saves endpoint and key without touching the other service`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(
                ttsModel = TtsModels.SELF,
                selfEndpoint = "https://tts.example.test",
                stepFunKeyConfigured = true,
            ),
        )
        setSection(service)

        composeRule.onNodeWithTag("tts-endpoint").performScrollTo().assertTextContains("https://tts.example.test")
        composeRule.onNodeWithTag("tts-save").assertIsEnabled()
        composeRule.onNodeWithTag("tts-key").performScrollTo().performTextInput("self-secret")
        composeRule.onNodeWithTag("tts-save").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("https://tts.example.test" to "self-secret", service.lastSelfSave)
        composeRule.onNodeWithTag("tts-status").assertTextContains("已配置")
        assertTrue(service.settings.value.stepFunKeyConfigured)
    }

    @Test
    fun `saving an endpoint that normalizes to the saved value re-enables test`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(
                ttsModel = TtsModels.SELF,
                selfEndpoint = "https://tts.example.test",
            ),
        )
        setSection(service)

        composeRule.onNodeWithTag("tts-endpoint").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("tts-endpoint").performTextInput("https://tts.example.test/")
        composeRule.onNodeWithTag("tts-test").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithTag("tts-unsaved").assertDoesNotExist()

        composeRule.onNodeWithTag("tts-save").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("https://tts.example.test/" to "", service.lastSelfSave)
        assertEquals("https://tts.example.test", service.settings.value.selfEndpoint)
        composeRule.onNodeWithTag("tts-unsaved").assertDoesNotExist()
        composeRule.onNodeWithTag("tts-test").performScrollTo().assertIsEnabled()
    }

    @Test
    fun `blank self endpoint hides the unsaved guidance and clear dialog copy is accurate`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(
                ttsModel = TtsModels.SELF,
                selfEndpoint = "https://tts.example.test",
                selfKeyConfigured = true,
            ),
        )
        setSection(service)

        composeRule.onNodeWithTag("tts-endpoint").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("tts-save").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("tts-test").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("tts-unsaved").assertDoesNotExist()

        composeRule.onNodeWithTag("tts-clear-key").performScrollTo().performClick()
        composeRule.onNodeWithText("清除后，若服务端开启了鉴权，需要重新填写 Key 才能继续朗读。")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("tts-clear-cancel").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `clearing a credential asks for confirmation and resets the summary`() {
        val service = FakeReadingService(
            initialSettings = SettingsState(stepFunKeyConfigured = true),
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

        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("温柔女声")
        composeRule.onNodeWithTag("tts-voice-button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("voice-option-${Voices.LINJIA}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(Voices.LINJIA, service.settings.value.voice)
        composeRule.onNodeWithTag("tts-current-voice").assertTextContains("邻家姐姐")
    }

    @Test
    fun `test connection shows success and failure states`() {
        val service = FakeReadingService()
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
