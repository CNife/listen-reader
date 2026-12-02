package com.cnife.listenreader.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cnife.listenreader.testing.FakeReadingService
import com.cnife.listenreader.ui.settings.LlmSettingsSection
import com.cnife.listenreader.ui.theme.ListenReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LlmSettingsSectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setSection(service: FakeReadingService) {
        composeRule.setContent {
            ListenReaderTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val state by service.settings.collectAsStateWithLifecycle()
                    LlmSettingsSection(
                        state = state,
                        onSave = service::saveLlmConfig,
                        onTest = service::testLlm,
                        onClearKey = service::clearLlmKey,
                    )
                }
            }
        }
    }

    @Test
    fun `saving an endpoint that normalizes to the saved value re-enables test`() {
        val service = FakeReadingService()
        setSection(service)

        composeRule.onNodeWithTag("llm-endpoint").performScrollTo().performTextClearance()
        composeRule.onNodeWithTag("llm-endpoint").performTextInput("https://openrouter.ai/api/v1 ")
        composeRule.onNodeWithTag("llm-test").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithTag("llm-unsaved").assertDoesNotExist()

        composeRule.onNodeWithTag("llm-save").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(
            Triple("https://openrouter.ai/api/v1 ", "", "openai/gpt-4.1-mini"),
            service.lastLlmSave,
        )
        assertEquals("https://openrouter.ai/api/v1", service.settings.value.llmEndpoint)
        composeRule.onNodeWithTag("llm-unsaved").assertDoesNotExist()
        composeRule.onNodeWithTag("llm-test").performScrollTo().assertIsEnabled()
    }

    @Test
    fun `first time config requires save before test`() {
        val service = FakeReadingService()
        setSection(service)

        composeRule.onNodeWithTag("llm-unsaved").assertDoesNotExist()
        composeRule.onNodeWithTag("llm-test").assertIsEnabled()

        composeRule.onNodeWithTag("llm-key").performScrollTo().performTextInput("sk-llm-test")
        composeRule.onNodeWithTag("llm-test").performScrollTo().assertIsNotEnabled()
        composeRule.onNodeWithTag("llm-unsaved").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("llm-save").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(Triple(service.settings.value.llmEndpoint, "sk-llm-test", service.settings.value.llmModel), service.lastLlmSave)
        assertTrue(service.settings.value.llmKeyConfigured)
        composeRule.onNodeWithTag("llm-unsaved").assertDoesNotExist()
        composeRule.onNodeWithTag("llm-test").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("llm-test-status")
            .performScrollTo()
            .assertTextContains("LLM 连接正常", substring = true)
    }
}
