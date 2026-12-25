package dev.shulhi.rex

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppZoomTest {
    @get:Rule val ui=createComposeRule()

    @Test fun appZoomFollowsWindowWidthAndLetsOtherProfilesBeEditedIndependently() {
        val levels=mutableStateMapOf<TabWidthClass,Int>()
        val width=mutableIntStateOf(555)
        val showPreferences=mutableStateOf(false)
        var unscaledRailWidth=0f
        ui.setContent {
            val systemConfiguration=LocalConfiguration.current
            val railWidth=with(LocalDensity.current) {tabRailWidth(TabRailStyle.ICONS).toPx()}
            SideEffect {unscaledRailWidth=railWidth}
            val windowWidth=width.intValue
            val configuration=remember(systemConfiguration,windowWidth) {
                Configuration(systemConfiguration).apply {screenWidthDp=windowWidth}
            }
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                WithAppZoom(levels) {
                    RexTheme(false,ThemeCatalog.defaults[1]) {
                        Box {
                            TerminalTabRail(listOf(WindowItem("tab","fish",listOf(BlockItem("pane","fish")))),
                                "tab",true,{}, {emptyList()}, {0},TabBarPosition.LEFT,TabRailStyle.ICONS,windowWidthDp=windowWidth) {}
                        }
                        if(showPreferences.value) CompositionLocalProvider(LocalFullPageSettings provides true) {
                            AppearanceSheet(Appearance.LIGHT,ThemeCatalog.defaults,ThemeCatalog.defaults[1],ThemeCatalog.defaults[0],
                                {},{},glassEffects=false,fontSizes=TabWidthClass.entries.associateWith {11f},
                                currentWidth=currentTabWidth().first,
                                appZoomLevels=levels,onAppZoom={profile,percent->levels[profile]=percent},
                                onClose={showPreferences.value=false})
                        }
                    }
                }
            }
        }
        val tabs=ui.onNodeWithContentDescription("Tabs")
        val originalWidth=tabs.fetchSemanticsNode().boundsInRoot.width
        assertEquals(unscaledRailWidth*1.05f,originalWidth,1f)

        ui.runOnIdle {showPreferences.value=true}
        val increase=ui.onNodeWithContentDescription("Increase app zoom").performScrollTo()
        val originalButton=increase.fetchSemanticsNode().boundsInRoot.height
        repeat(4) {increase.performScrollTo().performClick()}
        ui.onNode(hasText("120%") and hasAnyAncestor(hasTestTag("App zoom settings"))).performScrollTo().assertIsDisplayed()
        assertTrue(increase.fetchSemanticsNode().boundsInRoot.height>originalButton)
        ui.onNode(hasText("Wide") and hasAnyAncestor(hasTestTag("Appearance size"))).performScrollTo().performClick()
        ui.onNode(hasText("100%") and hasAnyAncestor(hasTestTag("App zoom settings"))).performScrollTo().assertIsDisplayed()
        repeat(2) {increase.performScrollTo().performClick()}
        ui.onNode(hasText("110%") and hasAnyAncestor(hasTestTag("App zoom settings"))).performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").performClick()
        assertEquals(originalWidth*1.2f,tabs.fetchSemanticsNode().boundsInRoot.width,2f)

        ui.runOnIdle {width.intValue=900}
        assertEquals(unscaledRailWidth*1.10f*1.10f,tabs.fetchSemanticsNode().boundsInRoot.width,2f)
        ui.runOnIdle {showPreferences.value=true}
        ui.onNodeWithText("This window uses Wide.").performScrollTo().assertIsDisplayed()
        ui.onNode(hasText("110%") and hasAnyAncestor(hasTestTag("App zoom settings"))).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Reset").performScrollTo().performClick()
        ui.onNode(hasText("100%") and hasAnyAncestor(hasTestTag("App zoom settings"))).performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Back").performClick()
        assertEquals(unscaledRailWidth*1.10f,tabs.fetchSemanticsNode().boundsInRoot.width,2f)

        ui.runOnIdle {width.intValue=350}
        assertEquals(originalWidth,tabs.fetchSemanticsNode().boundsInRoot.width,2f)
        ui.runOnIdle {width.intValue=555}
        assertEquals(originalWidth*1.2f,tabs.fetchSemanticsNode().boundsInRoot.width,2f)
    }
}
