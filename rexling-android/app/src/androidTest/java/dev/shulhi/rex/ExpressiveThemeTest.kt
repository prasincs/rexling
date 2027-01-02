package dev.shulhi.rex

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class ExpressiveThemeTest {
    @get:Rule val ui = createComposeRule()

    @Test fun advancedSettingsOnlyExposeSupportedOptions() {
        ui.setContent { RexMaterialTheme(false, ThemeCatalog.defaults[1]) {
            PreferencesPage(SettingsCategory.ADVANCED, onClose = {})
        } }
        ui.onNodeWithText("Codex title attention").assertExists()
        ui.onNodeWithText("Use classic UI").assertDoesNotExist()
        ui.onNodeWithText("Rexling has a new look").assertDoesNotExist()
    }
}
