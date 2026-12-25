package com.example

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LaunchCrashTest {

    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainActivityLaunchesNavigatesAndSwitchesLanguageToPersian() {
        rule.waitForIdle()
        rule.onNodeWithTag("tab_system").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("tab_installed").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("nav_extracted").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("nav_settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("lang_fa").performClick()
        rule.waitUntil(timeoutMillis = 5000) {
            rule.onAllNodesWithText("تنظیمات").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("nav_apps").performClick()
        rule.waitUntil(timeoutMillis = 5000) {
            rule.onAllNodesWithText("مدیریت APK").fetchSemanticsNodes().isNotEmpty()
        }
    }
}
