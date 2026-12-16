package com.zipper.phoneagent

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneAgentSmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun homeScreenShowsSetupAndByokControls() {
        composeRule.onNodeWithText("Zipper Phone Agent").assertIsDisplayed()
        composeRule.onNodeWithText("Share screen").assertIsDisplayed()
        composeRule.onNodeWithText("Model & BYOK").assertExists()
        composeRule.onNodeWithText("Speak task").assertExists()
    }

    @Test
    fun apiKeyIsEncryptedAtRestAndCanBeForgotten() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val secret = "github-actions-test-key-not-real"
        AgentPreferences.clearApiKey(context)
        AgentPreferences.saveApiKey(context, secret)
        assertTrue(AgentPreferences.hasApiKey(context))
        val storedValues = context.getSharedPreferences("phone_agent_config", 0).all.values
        assertFalse(storedValues.any { it == secret || it.toString().contains(secret) })
        AgentPreferences.clearApiKey(context)
        assertFalse(AgentPreferences.hasApiKey(context))
    }
}
