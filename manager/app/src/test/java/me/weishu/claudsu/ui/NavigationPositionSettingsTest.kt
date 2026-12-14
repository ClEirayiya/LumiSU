package me.weishu.claudsu.ui

import android.content.Context
import me.weishu.claudsu.data.repository.SettingsRepositoryImpl
import me.weishu.claudsu.ui.component.bottombar.NavigationPosition
import me.weishu.claudsu.ui.screen.settings.SettingsUiState
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import android.os.Looper
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class NavigationPositionSettingsTest {
    private val prefs get() = RuntimeEnvironment.getApplication().getSharedPreferences("navigation-test", Context.MODE_PRIVATE)

    @Before fun reset() { prefs.edit().clear().commit() }

    @Test fun anUpgradeWithNoNewKeyDefaultsToAutoWithoutChangingExistingSettings() {
        prefs.edit().putString("ui_skin", "glass").putString("interface_style", "studio")
            .putBoolean("enable_floating_bottom_bar", true).commit()
        val repository = SettingsRepositoryImpl(prefs)
        assertEquals("auto", repository.navigationPosition)
        assertEquals(NavigationPosition.Auto, SettingsUiState().navigationPosition)
        assertEquals("glass", repository.uiSkin)
        assertEquals("studio", repository.interfaceStyleId)
        assertTrue(repository.enableFloatingBottomBar)
    }

    @Test fun everyPositionSurvivesRepositoryRecreation() {
        NavigationPosition.entries.forEach { position ->
            SettingsRepositoryImpl(prefs).navigationPosition = position.value
            assertEquals(position.value, SettingsRepositoryImpl(prefs).navigationPosition)
            assertEquals(position.value, prefs.getString(NavigationPosition.PREFERENCE_KEY, null))
        }
    }

    @Test fun switchingSkinOrLayoutNeverResetsPosition() {
        val repository = SettingsRepositoryImpl(prefs)
        repository.navigationPosition = "right"
        for (skin in UiSkin.entries) for (layout in listOf("workspace", "studio")) {
            repository.uiSkin = skin.value
            repository.uiMode = if (skin == UiSkin.Classic) "miuix" else "material"
            repository.interfaceStyleId = layout
            repository.themeMode = 2
            assertEquals("skin=$skin layout=$layout", "right", SettingsRepositoryImpl(prefs).navigationPosition)
        }
    }

    @Test fun malformedReadAndWriteRecoverToAuto() {
        prefs.edit().putString(NavigationPosition.PREFERENCE_KEY, "garbage").commit()
        assertEquals("auto", SettingsRepositoryImpl(prefs).navigationPosition)
        SettingsRepositoryImpl(prefs).navigationPosition = "end"
        assertEquals("auto", prefs.getString(NavigationPosition.PREFERENCE_KEY, null))
    }

    @Test fun changingThePositionNotifiesTheMainActivityPreferenceListener() {
        var changed: String? = null
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key -> changed = key }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        try {
            SettingsRepositoryImpl(prefs).navigationPosition = "left"
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(NavigationPosition.PREFERENCE_KEY, changed)
        } finally {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
}
