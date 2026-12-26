package dev.shulhi.rex

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortForwardSheetTest {
    @get:Rule val ui=createComposeRule()

    @Test fun tappingServerNameOpensTheServerPicker() {
        val first=ForwardServer(ServerProfile("first","First server","https://first.example"),"work",true)
        val second=ForwardServer(ServerProfile("second","Second server","https://second.example"),"work",true)
        ui.setContent {
            RexTheme(true,ThemeCatalog.defaults[0]) {
                PortForwardSheet(listOf(first,second),first.profile.id,hazeState=null,onClose={}) {_,_,_,_->}
            }
        }

        ui.onNodeWithContentDescription("Add port forward").performTouchInput {click()}
        ui.onNodeWithText(first.profile.label,useUnmergedTree=true).performTouchInput {click()}
        ui.onNodeWithText(second.profile.label).assertIsDisplayed().performTouchInput {click()}
        ui.onNodeWithText(second.profile.label,useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithText(first.profile.label).assertDoesNotExist()
    }
}
