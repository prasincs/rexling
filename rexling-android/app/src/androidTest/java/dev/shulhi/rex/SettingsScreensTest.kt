package dev.shulhi.rex

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Isolated settings previews: never connect to or resize a user's Rex pane. */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(AndroidJUnit4::class)
class SettingsScreensTest {
    @get:Rule val ui=createComposeRule()

    @Test fun settingsHeaderStaysFixedAndBlursContentScrollingBehindIt() {
        var topInset=0
        ui.setContent {
            val inset=WindowInsets.safeDrawing.getTop(LocalDensity.current)
            SideEffect {topInset=inset}
            MaterialTheme(colorScheme=lightColorScheme(background=Color.White)) {
                SettingsPage("Settings",onBack={},scrollUnderHeader=true) {
                    Column(Modifier.fillMaxWidth().weight(1f).testTag("Settings scroll area").settingsVerticalScroll()) {
                        Box(Modifier.fillMaxWidth().height(1500.dp).background(Color.Black).testTag("Settings rows"))
                    }
                }
            }
        }
        val header=ui.onNodeWithTag("Settings header")
        val rows=ui.onNodeWithTag("Settings rows")
        val before=header.fetchSemanticsNode().boundsInRoot
        val settings=ui.onNodeWithTag("Full settings page").fetchSemanticsNode().boundsInRoot
        val back=ui.onNodeWithContentDescription("Back")
        assertEquals(settings.top,before.top,1f)
        assertTrue(back.fetchSemanticsNode().boundsInRoot.top>=before.top+topInset-1f)
        fun rowsTop(): Float {
            val coordinates=rows.fetchSemanticsNode().layoutInfo.coordinates
            return ui.runOnIdle {coordinates.positionInRoot().y}
        }
        fun headerFill(): Float {
            val pixels=header.captureToImage().toPixelMap()
            return pixels[pixels.width*3/4,pixels.height/2].red
        }
        assertTrue(rowsTop()>=before.bottom-1f)
        assertTrue(headerFill()>.95f)
        ui.onNodeWithTag("Settings scroll area").performTouchInput {swipeUp()}
        assertEquals(before,header.fetchSemanticsNode().boundsInRoot)
        assertTrue(rowsTop()<before.bottom)
        val scrolledFill=headerFill()
        assertTrue("Backdrop should show through the fixed header: $scrolledFill",scrolledFill in 0.55f..0.94f)
        back.assertIsDisplayed().assertHasClickAction()
    }

    @Test fun settingsRemainReadableInBothThemes() {
        var dark by mutableStateOf(false)
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                // Match the workspace: no parent Surface providing a text color.
                SettingsHome(SettingsCategory.entries.map {it to it},{},{})
            }
        }
        for(isDark in listOf(false,true)) {
            ui.runOnIdle {dark=isDark}
            var layout: androidx.compose.ui.text.TextLayoutResult?=null
            ui.onNodeWithContentDescription("Back to terminal").assertIsDisplayed()
            ui.onNodeWithText("Settings").assertIsDisplayed().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {action->
                val results=mutableListOf<androidx.compose.ui.text.TextLayoutResult>();action(results);layout=results.first()
            }
            val luminance=layout!!.layoutInput.style.color.luminance()
            assertTrue("Preference header must contrast with its background: dark=$isDark luminance=$luminance",if(isDark) luminance>.5f else luminance<.3f)
            ui.onNodeWithText("Connections").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Portside").assertDoesNotExist()
            capture("preferences",isDark)

        }
    }
    @Test fun editingOneTabProfileDoesNotChangeTheCurrentProfile() {
        val layouts=mutableStateMapOf(TabWidthClass.MEDIUM to TabBarLayout(TabBarPosition.LEFT),TabWidthClass.WIDE to TabBarLayout())
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            PreferencesPage(SettingsCategory.WORKSPACE,{},tabLayouts=layouts,tabWidth=TabWidthClass.MEDIUM to 555,
                onTabLayout={width,layout->layouts[width]=layout})
        }}
        val inTabProfiles=hasAnyAncestor(hasTestTag("Tab width profiles"))
        val medium=ui.onNode(hasText("Medium") and inTabProfiles)
        val wide=ui.onNode(hasText("Wide") and inTabProfiles)
        val expanded=SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Expanded")
        val collapsed=SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"Collapsed")
        medium.performScrollTo().assert(expanded)
        ui.onNode(hasText("Medium") and hasText("Now")).assertExists()
        ui.onNodeWithText("Left").performScrollTo().assertIsSelected()
        ui.onNodeWithText("440–759 dp · This window is 555 dp").performScrollTo().assertIsDisplayed()
        medium.performScrollTo().performClick().assert(collapsed)
        ui.onNode(hasText("Medium") and hasText("Left tabs · icons")).assertExists()
        ui.onNodeWithText("Position").assertDoesNotExist()
        wide.performScrollTo().performClick().assert(expanded)
        ui.onNode(hasText("Medium") and hasText("Now")).assertExists()
        ui.onNodeWithText("Bottom").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Sidebar style").assertDoesNotExist()
        ui.onNodeWithText("Right").performClick()
        ui.onNodeWithText("Icons and titles").performScrollTo().performClick().assertIsSelected()
        medium.performScrollTo().performClick().assert(expanded)
        ui.onNodeWithText("Left").performScrollTo().assertIsSelected()
        ui.onNode(hasText("Wide") and hasText("Right tabs · icons and titles")).assertExists()
        val profiles=ui.onNodeWithTag("Tab width profiles").performScrollTo().captureToImage().asAndroidBitmap()
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"tab-width-profiles.png").outputStream().use {
            profiles.compress(Bitmap.CompressFormat.PNG,100,it)
        }
        ui.runOnIdle {
            assertEquals(TabBarLayout(TabBarPosition.LEFT),layouts[TabWidthClass.MEDIUM])
            assertEquals(TabBarLayout(TabBarPosition.RIGHT,TabRailStyle.TITLES),layouts[TabWidthClass.WIDE])
        }
    }

    @Test fun paneProfilesInheritAndSaveChoicesIndependently() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val name="pane-profile-test-${System.nanoTime()}"
        val prefs=app.getSharedPreferences(name,0)
        prefs.edit(commit=true) {putBoolean("multi_pane_unfolded",true)}
        val store=ViewModelStore()
        val provider=ViewModelProvider.create(store,viewModelFactory {initializer {RexModel(app,name)}})
        lateinit var model: RexModel
        ui.runOnUiThread {model=provider["panes",RexModel::class]}
        var windowOrientation by mutableIntStateOf(Configuration.ORIENTATION_PORTRAIT)
        try {
            ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
                val configuration=Configuration(LocalConfiguration.current).apply {orientation=windowOrientation}
                CompositionLocalProvider(LocalConfiguration provides configuration) {
                    PreferencesPage(SettingsCategory.WORKSPACE,{},paneLayouts=model.paneLayouts,onPaneLayout=model::changePaneLayout)
                }
            }}
            val selectable=SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)
            val single=ui.onNode(hasText("Single pane") and selectable)
            val multiple=ui.onNode(hasText("Multiple panes") and selectable)
            ui.onNode(hasText("Portrait") and hasText("Now")).performScrollTo().assertIsDisplayed()
            ui.onNode(hasText("Landscape") and hasText("Multiple panes")).assertExists()
            multiple.performScrollTo().assertIsSelected()
            ui.onNodeWithText("Landscape").performScrollTo().performClick()
            single.performScrollTo().performClick().assertIsSelected()
            ui.onNode(hasText("Portrait") and hasText("Now") and hasText("Multiple panes")).assertExists()
            ui.onNodeWithText("Portrait").performScrollTo().performClick()
            multiple.performScrollTo().assertIsSelected()

            ui.runOnIdle {windowOrientation=Configuration.ORIENTATION_LANDSCAPE}
            ui.onNode(hasText("Landscape") and hasText("Now")).performScrollTo().assertIsDisplayed()
            single.performScrollTo().assertIsSelected()
            ui.runOnIdle {
                val reopened=provider["panes-reopened",RexModel::class]
                assertEquals(mapOf(PaneOrientation.PORTRAIT to true,PaneOrientation.LANDSCAPE to false),reopened.paneLayouts)
                assertFalse(prefs.contains(PaneOrientation.PORTRAIT.preferenceKey))
            }
        } finally {
            ui.runOnUiThread {store.clear()}
            app.deleteSharedPreferences(name)
        }
    }

    @Test fun compactTopBarUsesSegmentedChoices() {
        var mode by mutableStateOf(CompactHeaderMode.NEVER)
        ui.setContent {MaterialTheme {
            PreferencesPage(SettingsCategory.WORKSPACE,{},compactHeaderMode=mode,onCompactHeaderMode={mode=it})
        }}
        ui.onNodeWithText("Never").performScrollTo().assertIsSelected()
        listOf(CompactHeaderMode.ALWAYS,CompactHeaderMode.WITH_KEYBOARD,CompactHeaderMode.NEVER).forEach {next->
            ui.onNodeWithText(next.label).performScrollTo().performClick().assertIsSelected()
            ui.runOnIdle {assertEquals(next,mode)}
        }
    }

    @Test fun toolbarSystemColorsAreOptIn() {
        assumeTrue(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S)
        var enabled by mutableStateOf(false)
        ui.setContent {MaterialTheme {
            PreferencesPage(SettingsCategory.KEYBOARD,{},toolbarSystemColors=enabled,onToolbarSystemColors={enabled=it})
        }}
        val setting=ui.onNodeWithText("Use system colors for toolbar").performScrollTo()
        setting.assertIsOff().performClick().assertIsOn()
        setting.performClick().assertIsOff()
    }

    @Test fun preferencesFillsThePageWithAHeaderThatStaysVisibleWhileScrolling() {
        var open by mutableStateOf(true)
        ui.setContent {MaterialTheme {
            if(open) SettingsHome(SettingsCategory.entries.map {it to it},{},onClose={open=false})
        }}
        val page=ui.onNodeWithTag("Full settings page").assertIsDisplayed()
        assertEquals(ui.onRoot().fetchSemanticsNode().boundsInRoot,page.fetchSemanticsNode().boundsInRoot)
        ui.onNodeWithContentDescription("Drawer handle").assertDoesNotExist()
        ui.onNodeWithTag("Drawer surface").assertDoesNotExist()
        val heading=ui.onNodeWithText("Settings").assertIsDisplayed()
        val restingTop=heading.fetchSemanticsNode().boundsInRoot.top
        ui.onNodeWithText("About Rexling").performScrollTo()
        assertEquals(restingTop,heading.fetchSemanticsNode().boundsInRoot.top,1f)
        ui.onNodeWithContentDescription("Back to terminal").performClick()
        ui.waitUntil(5000) {!open}
    }
    private fun capture(name: String,dark: Boolean) {
        ui.waitForIdle()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        // Allow the platform dialog/window animation to reach the screenshot surface.
        Thread.sleep(300)
        val large=instrumentation.targetContext.resources.configuration.fontScale>1.2f
        File(instrumentation.targetContext.cacheDir,"settings-$name-${if(dark) "dark" else "light"}${if(large) "-large-text" else ""}.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
