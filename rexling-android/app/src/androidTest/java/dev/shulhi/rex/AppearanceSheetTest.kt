package dev.shulhi.rex

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AppearanceSheetTest {
    @get:Rule val ui=createComposeRule()
    private val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val themes=ThemeCatalog.load(app)
    private fun ViewModelStore.rexModel(key: String,preferenceName: String): RexModel =
        ViewModelProvider(this,object: ViewModelProvider.Factory {
            override fun <T: ViewModel> create(modelClass: Class<T>): T =
                requireNotNull(modelClass.cast(RexModel(app,preferenceName)))
        })[key,RexModel::class.java]

    @Test fun regularGlassReceivesThePreviewThemeInsteadOfTheDeviceTheme() {
        val previewDark=mutableStateOf(false)
        var previewNightMode=Configuration.UI_MODE_NIGHT_UNDEFINED
        ui.setContent {
            val system=LocalConfiguration.current
            val device=remember(system) {Configuration(system).apply {uiMode=Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_YES}}
            CompositionLocalProvider(LocalConfiguration provides device) {
                val dark=previewDark.value
                RexThemeTransition(dark,ThemeCatalog.defaults[if(dark) 0 else 1],glassEffects=true,
                    overlayGlassLevel=100) {
                    val configuration=LocalConfiguration.current
                    SideEffect {previewNightMode=configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK}
                }
            }
        }
        ui.runOnIdle {
            assertEquals(Configuration.UI_MODE_NIGHT_NO,previewNightMode)
            previewDark.value=true
        }
        ui.runOnIdle {assertEquals(Configuration.UI_MODE_NIGHT_YES,previewNightMode)}
    }

    @Test fun themeChangesDetachGlassBeforeApplyingThePaletteAndKeepContentMounted() {
        val light=ThemeCatalog.defaults.first { !it.terminal.dark }
        val dark=ThemeCatalog.defaults.first { it.terminal.dark }
        val otherDark=themes.first { it.terminal.dark && it.terminal.background!=dark.terminal.background }
        var theme by mutableStateOf(light)
        val frames=mutableListOf<Triple<Int,Boolean,Boolean>>()
        var mounts=0
        var disposals=0
        ui.setContent {
            RexThemeTransition(theme.terminal.dark,theme,glassEffects=true) {
                DisposableEffect(Unit) {
                    mounts++
                    onDispose {disposals++}
                }
                val frame=Triple(LocalTerminalPalette.current.background,LocalGlassEffects.current,LocalThemeTransition.current)
                SideEffect {if(frames.lastOrNull()!=frame) frames.add(frame)}
                Text("Theme transition")
            }
        }
        fun checkSwitch(from: AppTheme,to: AppTheme) {
            ui.runOnIdle {frames.clear();theme=to}
            ui.runOnIdle {
                assertEquals(listOf(
                    Triple(from.terminal.background,false,true),
                    Triple(to.terminal.background,false,true),
                    Triple(to.terminal.background,true,false),
                ),frames)
            }
        }
        checkSwitch(light,dark)
        checkSwitch(dark,otherDark)
        checkSwitch(otherDark,light)
        ui.runOnIdle {
            assertEquals(1,mounts)
            assertEquals(0,disposals)
        }
    }

    @Test fun defaultRemainsFirstAndDarkThemeSelectionDoesNotChangeAppearanceMode() {
        var dark by mutableStateOf(ThemeCatalog.defaults[0])
        var mode by mutableStateOf(Appearance.SYSTEM)
        ui.setContent {MaterialTheme {
            AppearanceSheet(mode,themes,ThemeCatalog.defaults[1],dark,{mode=it},{id->dark=themes.first {it.id==id}},onClose={})
        }}
        ui.onNodeWithText("Dark theme").performClick()
        ui.onNodeWithContentDescription("Theme Rexling Default").assertIsSelected()
        ui.onNodeWithContentDescription("Terminal preview for Rexling Default").assertIsDisplayed()
        ui.onNodeWithContentDescription("Theme Abyssal Trench").performClick().assertIsSelected()
        ui.onNodeWithContentDescription("Terminal preview for Abyssal Trench").assertIsDisplayed()
        ui.runOnIdle {assertEquals("abyssal-trench",dark.id);assertEquals(Appearance.SYSTEM,mode)}
    }
    @Test fun overlayGlassCanBeSetPerThemeOrForBothAndSurvivesTogglingGlass() {
        val name="rexlink-glass-test-${System.nanoTime()}"
        val store=ViewModelStore()
        lateinit var model: RexModel
        ui.runOnUiThread {
            app.getSharedPreferences(name,0).edit()
                .putString("notice_glass_light","CLEAR").putString("notice_glass_dark","REGULAR").apply()
            model=store.rexModel("first",name)
        }
        try {
            ui.setContent {
                MaterialTheme {
                    AppearanceSheet(model.appearance,themes,model.theme(false),model.theme(true),
                        model::changeAppearance,model::chooseTheme,glassEffects=model.glassEffects,
                        onGlassEffects=model::changeGlassEffects,overlayGlassLevels=model.overlayGlassLevels,
                        onOverlayGlassLevel=model::changeOverlayGlassLevel,onClose={})
                }
            }
            val overlay=ui.onNodeWithText("Overlay glass")
            overlay.performScrollTo().performClick()
            val light=ui.onNodeWithText("Light mode")
            val dark=ui.onNodeWithText("Dark mode")
            val both=ui.onNodeWithText("Both")
            val lightPreview=ui.onNodeWithContentDescription("Light overlay glass preview with a connection notice and pane switch caption")
            val darkPreview=ui.onNodeWithContentDescription("Dark overlay glass preview with a connection notice and pane switch caption")
            val slider=ui.onNodeWithContentDescription("Glass frost level")
            fun assertLevel(level: Int) {
                slider.performScrollTo().assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
                    ProgressBarRangeInfo(level.toFloat(),0f..100f)))
            }
            fun setLevel(level: Int) {
                slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) {assertTrue(it(level.toFloat()))}
                assertLevel(level)
            }
            dark.performScrollTo().performClick().assertIsSelected()
            darkPreview.performScrollTo().assertIsDisplayed()
            assertLevel(100)
            light.performScrollTo().performClick().assertIsSelected()
            lightPreview.performScrollTo().assertIsDisplayed()
            assertLevel(0)

            both.performScrollTo().performClick().assertIsSelected()
            setLevel(63)
            ui.runOnIdle {assertEquals(OverlayGlassLevels(63,63),model.overlayGlassLevels)}
            light.performScrollTo().performClick()
            setLevel(24)

            ui.onNodeWithContentDescription("Back to appearance").performClick()
            val toggle=ui.onNodeWithText("Glass effects")
            toggle.performScrollTo().assertIsOn().performClick().assertIsOff()
            lightPreview.assertDoesNotExist()
            slider.assertDoesNotExist()
            overlay.assertDoesNotExist()
            ui.runOnUiThread {
                val recreated=store.rexModel("recreated",name)
                assertFalse(recreated.glassEffects)
                assertEquals(OverlayGlassLevels(24,63),recreated.overlayGlassLevels)
            }
            toggle.performClick().assertIsOn()
            overlay.performScrollTo().performClick()
            light.performScrollTo().performClick()
            assertLevel(24)
            dark.performScrollTo().performClick()
            assertLevel(63)
        } finally {
            ui.runOnUiThread {store.clear();app.deleteSharedPreferences(name)}
        }
    }
    @Test fun fontSizeChangesHalfAnSpAtATimeForTheSelectedWidth() {
        val sizes=mutableStateMapOf(TabWidthClass.NARROW to 8f,TabWidthClass.MEDIUM to 10f,TabWidthClass.WIDE to 12f)
        var current by mutableStateOf(TabWidthClass.MEDIUM)
        var typography by mutableStateOf(TerminalTypography())
        ui.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalFullPageSettings provides true) {
                    AppearanceSheet(Appearance.LIGHT,themes,ThemeCatalog.defaults[1],ThemeCatalog.defaults[0],
                        {},{},glassEffects=false,fontSizes=sizes,onFontSize={width,size->sizes[width]=size},
                        currentWidth=current,typography=typography,onTypography={typography=it},onClose={})
                }
            }
        }
        ui.onNode(hasText("Medium") and hasAnyAncestor(hasTestTag("Appearance size"))).performScrollTo().assertIsSelected()
        ui.runOnIdle {current=TabWidthClass.WIDE}
        ui.onNodeWithText("This window uses Wide.").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Wide").performScrollTo().assertIsSelected()
        ui.onNodeWithText("12 sp").performScrollTo().assertIsDisplayed()
        ui.onNode(hasText("Medium") and hasAnyAncestor(hasTestTag("Appearance size"))).performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithContentDescription("Increase font size").performScrollTo().performClick()
        ui.onNodeWithText("10.5 sp").assertIsDisplayed()
        ui.onNodeWithContentDescription("Decrease font size").performClick()
        ui.onNodeWithText("10 sp").assertIsDisplayed()
        ui.onNodeWithContentDescription("Font size").performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) {it(11.5f)}
        ui.onNodeWithText("11.5 sp").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Terminal preview at 11.5 sp").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Narrow").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("8 sp").performScrollTo().assertIsDisplayed()
        ui.onNodeWithContentDescription("Decrease font size").assertIsNotEnabled()
        ui.onNode(hasText("Medium") and hasAnyAncestor(hasTestTag("Terminal typography")))
            .performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithContentDescription("Increase line height").performScrollTo().performClick()
        ui.onNodeWithText("105%").assertIsDisplayed()
        ui.runOnIdle {
            assertEquals(mapOf(TabWidthClass.NARROW to 8f,TabWidthClass.MEDIUM to 11.5f,TabWidthClass.WIDE to 12f),sizes.toMap())
            assertEquals(TerminalTypography(weight=TerminalFontWeight.MEDIUM,lineHeight=105),typography)
        }
        ui.onNodeWithText("JetBrains Mono Nerd Font").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Back to appearance").assertIsDisplayed()
        ui.onNodeWithText("JetBrains Mono Nerd Font").assertIsSelected()
        ui.onNodeWithText("Fira Mono").assertIsDisplayed()
        ui.onNodeWithText("Source Code Pro").assertIsDisplayed()
        ui.onNodeWithText("DejaVu Sans Mono").assertIsDisplayed()
        ui.onNodeWithText("Geist Mono").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(TerminalFontFamily.GEIST_MONO,typography.family)
            assertEquals(105,typography.lineHeight)
        }
    }
    @Test fun lightAndDarkChoicesAndFontSizeSurviveModelRecreation() {
        val name="rexlink-theme-test-${System.nanoTime()}";val store=ViewModelStore()
        fun main(block: ()->Unit)=InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
        try {
            main {
                app.getSharedPreferences(name,0).edit().putInt("font_size",12).putInt("font_size_medium",13).apply()
                val first=store.rexModel("theme",name)
                assertEquals(mapOf(TabWidthClass.NARROW to 12f,TabWidthClass.MEDIUM to 13f,TabWidthClass.WIDE to 12f),first.fontSizes)
                first.chooseTheme("merino-dark");first.chooseTheme("merino-light")
                first.changeFontSize(TabWidthClass.NARROW,11.5f)
                first.changeFontSize(TabWidthClass.WIDE,21f)
                first.changeAppearance(Appearance.DARK)
                assertTrue(first.arrowJoystickEnabled)
                first.changeArrowJoystick(false)
                assertEquals(ControlShortcutGesture.HOLD,first.shortcutGesture)
                assertTrue(first.toolbarSystemColors)
                first.changeToolbarSystemColors(false)
                first.changeShortcutGesture(ControlShortcutGesture.DOUBLE_TAP)
                assertNull(first.saveNeovimShortcuts(":w\n[Git]\n"+(1..40).joinToString("\n") {"Action $it = <Space>lg"}))
                assertEquals(NeovimShortcutLayout.CAROUSEL,first.neovimShortcutLayout)
                first.changeNeovimShortcutLayout(NeovimShortcutLayout.GRID)
                assertEquals(NeovimShortcutEffect.FAN_OUT,first.neovimShortcutEffect)
                first.changeNeovimShortcutEffect(NeovimShortcutEffect.SPIN)
                assertTrue(first.neovimShortcutHaptics)
                first.changeNeovimShortcutHaptics(false)
                assertTrue(first.neovimShortcutsEnabled)
                first.enableNeovimShortcuts(false)
                first.moveNeovimShortcut(androidx.compose.ui.geometry.Offset(.7f,.2f))
                val second=store.rexModel("theme2",name)
                assertEquals("merino-dark",second.theme(true).id);assertEquals("merino-light",second.theme(false).id)
                assertEquals(mapOf(TabWidthClass.NARROW to 11.5f,TabWidthClass.MEDIUM to 13f,TabWidthClass.WIDE to 20f),second.fontSizes)
                assertEquals(Appearance.DARK,second.appearance)
                assertFalse(second.arrowJoystickEnabled)
                assertFalse(second.toolbarSystemColors)
                assertEquals(ControlShortcutGesture.DOUBLE_TAP,second.shortcutGesture)
                assertEquals(NeovimShortcuts.parse(":w\n[Git]\n"+(1..40).joinToString("\n") {"Action $it = <Space>lg"}),second.neovimShortcuts)
                assertEquals(NeovimShortcutLayout.GRID,second.neovimShortcutLayout)
                assertEquals(NeovimShortcutEffect.SPIN,second.neovimShortcutEffect)
                assertFalse(second.neovimShortcutHaptics)
                second.changeNeovimShortcutEffect(NeovimShortcutEffect.NONE)
                val third=store.rexModel("theme3",name)
                assertEquals(NeovimShortcutEffect.NONE,third.neovimShortcutEffect)
                app.getSharedPreferences(name,0).edit().putString("neovim_shortcut_effect","SHUTTER").apply()
                val fourth=store.rexModel("theme4",name)
                assertEquals(NeovimShortcutEffect.EXPAND,fourth.neovimShortcutEffect)
                assertFalse(second.neovimShortcutsEnabled)
                assertEquals(androidx.compose.ui.geometry.Offset(.7f,.2f),second.neovimShortcutPosition)
                second.chooseTheme("rexlink-default-dark");assertSame(TerminalPalette.Dark,second.theme(true).terminal)
            }
        } finally {main {store.clear()};app.deleteSharedPreferences(name)}
    }
    @Test fun freshInstallUsesTheDefaultAppearanceAndWorkspacePreferences() {
        val name="rex-defaults-${System.nanoTime()}"
        val store=ViewModelStore()
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val model=store.rexModel("defaults",name)
                assertEquals(Appearance.LIGHT,model.appearance)
                assertEquals("charcoal-atelier",model.theme(true).id)
                assertEquals(mapOf(TabWidthClass.NARROW to 11f,TabWidthClass.MEDIUM to 11f,TabWidthClass.WIDE to 10.5f),model.fontSizes)
                assertEquals(TabBarLayout(),model.tabLayout(TabWidthClass.NARROW))
                val sidebar=TabBarLayout(position=TabBarPosition.LEFT)
                assertEquals(sidebar,model.tabLayout(TabWidthClass.MEDIUM))
                assertEquals(sidebar,model.tabLayout(TabWidthClass.WIDE))
                assertEquals(267,model.wideSidebarWidth)
                assertEquals(mapOf(PaneOrientation.PORTRAIT to false,PaneOrientation.LANDSCAPE to true),model.paneLayouts)
                assertEquals(CompactHeaderMode.ALWAYS,model.compactHeaderMode)
                assertTrue(model.minimizeFloatingPanes)
                assertTrue(model.toolbarWithKeyboardOnly)
                assertTrue(model.toolbarSystemColors)
                assertTrue(model.separateSendAndNewline)
                assertTrue(model.experimentalCodexAttention)
                assertEquals(5,model.backgroundConnectionMinutes)
                assertEquals(NeovimShortcutLayout.CAROUSEL,model.neovimShortcutLayout)
                assertEquals(listOf("LazyGit","Fuzzy"),model.neovimShortcuts.map {it.group}.filter {it.isNotBlank()}.distinct())
                assertTrue(model.servers.isEmpty())
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {store.clear()}
            app.deleteSharedPreferences(name)
        }
    }
    @Test fun quickMenuSwitchUsesCurrentAppearanceAndSupportsBothDirections() {
        val dark=mutableStateOf(false)
        ui.setContent {MaterialTheme {QuickThemeMenuItem(dark.value) {dark.value=it}}}
        ui.onNodeWithText("Toggle Dark theme").performClick()
        ui.runOnIdle {assertTrue(dark.value)}
        ui.onNodeWithText("Toggle Light theme").performClick()
        ui.runOnIdle {assertFalse(dark.value)}
    }
    @Test fun preferencesChooseTheCtrlShortcutGesture() {
        val gesture=mutableStateOf(ControlShortcutGesture.HOLD)
        val joystick=mutableStateOf(true)
        ui.setContent {MaterialTheme {PreferencesPage(SettingsCategory.KEYBOARD,{},shortcutGesture=gesture.value,onShortcutGesture={gesture.value=it},
            arrowJoystickEnabled=joystick.value,onArrowJoystick={joystick.value=it})}}
        ui.onNodeWithText("Hold").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Double tap").performClick().assertIsSelected()
        ui.runOnIdle {assertEquals(ControlShortcutGesture.DOUBLE_TAP,gesture.value)}
        ui.onNodeWithText("Hold").performClick().assertIsSelected()
        ui.runOnIdle {assertEquals(ControlShortcutGesture.HOLD,gesture.value)}
        ui.onNodeWithText("Use joystick for arrows").performScrollTo().assertIsOn().performClick().assertIsOff()
        ui.onNodeWithText("Tap for arrow buttons").assertIsDisplayed()
        ui.runOnIdle {assertFalse(joystick.value)}
    }
    @Test fun themedSheetsRenderInLightAndDark() {
        val selected=mutableStateOf(themes.first {it.id=="abyssal-trench"})
        ui.setContent {val theme=selected.value;RexTheme(theme.terminal.dark,theme) {
            Surface(Modifier.fillMaxSize()) {AppearanceSheet(Appearance.SYSTEM,themes,themes.first {it.id=="alpine-milk"},themes.first {it.id=="abyssal-trench"},{},{},onClose={})}
        }}
        for(id in listOf("abyssal-trench","alpine-milk")) {
            ui.runOnIdle {selected.value=themes.first {it.id==id}};ui.waitForIdle()
            ui.onNodeWithText("Appearance").assertIsDisplayed()
            File(app.cacheDir,"theme-$id.png").outputStream().use {InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
        }
    }
}
