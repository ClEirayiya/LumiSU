package me.weishu.claudsu.screenshot

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RoboSmokeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun renders() {
        compose.setContent { Text("hello") }
        compose.onNodeWithText("hello").assertIsDisplayed()
    }
}
