package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import dev.chrisbanes.haze.HazeState
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

internal fun captureExpressiveScreen(name: String) {
    val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
    instrumentation.waitForIdleSync()
    instrumentation.uiAutomation.waitForIdle(250, 5000)
    val image=instrumentation.uiAutomation.takeScreenshot()
    java.io.File(instrumentation.targetContext.cacheDir,"m3e-$name.png").outputStream().use {
        image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
    }
    image.recycle()
}

class ExpressiveDockTest {
    @get:Rule val ui=createComposeRule()
    private fun checkDock(dark: Boolean,compact: Boolean=false) {
        var event=""
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.widthIn(max=if(compact) 320.dp else 600.dp).fillMaxSize().background(androidx.compose.ui.graphics.Color(LocalTerminalPalette.current.background)),contentAlignment=androidx.compose.ui.Alignment.BottomCenter) { ExpressiveDock("Editor", "Session",2,false,false,{event="tabs"},{event="sidebar"},{event="previous"},
                    {event="keyboard"},onCompose={event="compose"}) {
                    ExpressivePanePill(listOf(BlockItem("a","fish"),BlockItem("b","nvim")),"b",mapOf("a" to ProgramIdentity.Terminal,"b" to ProgramIdentity.resolve(listOf("nvim"))),emptySet(),{},{})
                }}
            }
        }
        val tabs=ui.onNodeWithContentDescription("Tabs, 2")
        ui.waitForIdle()
        tabs.assertIsDisplayed()
        for (label in listOf("Editor", "Session")) {
            val layouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            ui.onNodeWithText(label,useUnmergedTree=true).performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult
            ) { it(layouts) }
            val layout=layouts.single()
            org.junit.Assert.assertTrue("$label (compact=$compact): box="+layout.size+" line="+layout.getLineBottom(0)+" right="+layout.getLineRight(0),layout.getLineBottom(0)<=layout.size.height+1 && !layout.isLineEllipsized(0))
        }
        ui.onNodeWithContentDescription("Activity").assertDoesNotExist()
        ui.onRoot().captureToImage()
        captureExpressiveScreen("dock-$dark-"+if(compact) "Compact" else "Comfortable")
        tabs.performClick()
        ui.runOnIdle {assertEquals("tabs",event)}
        tabs.performTouchInput {longClick()}
        ui.runOnIdle {assertEquals("sidebar",event)}
        tabs.performTouchInput {swipeUp()}
        ui.runOnIdle {assertEquals("previous",event)}
        ui.onNodeWithContentDescription("Show keyboard").performTouchInput {swipeUp()}
        ui.runOnIdle {assertEquals("compose",event)}
        ui.onNodeWithContentDescription("Show keyboard").performTouchInput {click()}
        ui.runOnIdle {assertEquals("keyboard",event)}
    }
    private fun checkHaze(dark: Boolean,mini: Boolean=false) {
        var backdrop by mutableStateOf(Color.Red)
        ui.setContent {
            RexTheme(dark, ThemeCatalog.defaults[if (dark) 0 else 1]) {
                val haze = remember { HazeState() }
                Box(Modifier.fillMaxSize().testTag("workspace"), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.fillMaxSize().captureHaze(haze)) {
                        AndroidView(factory = { android.view.View(it) }, modifier = Modifier.fillMaxSize(),
                            update = { it.setBackgroundColor(backdrop.toArgb()) })
                    }
                    if(mini) TypingControls({},true,true,null,tabTitle="Editor",haze=haze,panes={})
                    else ExpressiveDock("Editor", "Session", 1, false, false, {}, {}, null, {}, haze = haze) {}
                }
            }
        }
        val workspace = ui.onNodeWithTag("workspace")
        fun sample(node: SemanticsNodeInteraction): Color {
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val origin = workspace.fetchSemanticsNode().boundsInRoot.topLeft
            val image = workspace.captureToImage().toPixelMap()
            if(mini) return image[(bounds.center.x-origin.x).toInt(),(bounds.top + bounds.height*.16f-origin.y).toInt()]
            return image[(bounds.right - bounds.width * .18f - origin.x).toInt(), (bounds.center.y - origin.y).toInt()]
        }
        val titleNode=if(mini) ui.onNodeWithText("Editor") else ui.onNodeWithContentDescription("Tabs, 1")
        val keyboardNode=ui.onNodeWithContentDescription(if(mini) "Hide keyboard" else "Show keyboard")
        val red = sample(titleNode)
        val keyboard = sample(keyboardNode)
        ui.runOnIdle { backdrop = Color.Blue }
        ui.waitForIdle()
        val blue = sample(titleNode)
        org.junit.Assert.assertTrue("Bar follows the backdrop ($red -> $blue)", red.red > blue.red + .05f && blue.blue > red.blue + .05f)
        assertEquals(keyboard, sample(keyboardNode))
        captureExpressiveScreen("dock-haze-$dark-$mini")
    }

    @Test fun monochromeIconsToggleWithoutChangingTheSurface() {
        var monochrome by mutableStateOf(false)
        ui.setContent {
            CompositionLocalProvider(LocalMonochromeIcons provides monochrome) {
                Box(Modifier.testTag("program").background(Color.White)) {
                    ProgramIcon(ProgramIdentity.resolve(listOf("nvim")))
                }
            }
        }
        fun coloredPixels(): Int {
            val image=ui.onNodeWithTag("program").captureToImage().toPixelMap()
            return (0 until image.height).sumOf {y->
                (0 until image.width).count {x->val c=image[x,y]; kotlin.math.abs(c.red-c.green)>.05f}
            }
        }
        org.junit.Assert.assertTrue(coloredPixels()>0)
        ui.runOnIdle {monochrome=true}
        assertEquals(0,coloredPixels())
        ui.runOnIdle {monochrome=false}
        org.junit.Assert.assertTrue(coloredPixels()>0)
    }

    @Test fun shellLogoStaysVisibleOnThemedSidebarTiles() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val themes = ThemeCatalog.load(context)
        var theme by mutableStateOf(themes.first { it.name == "Charcoal Atelier" })
        var monochrome by mutableStateOf(false)
        var selected by mutableStateOf(false)
        val shell = ProgramIdentity.resolve(listOf("fish"))
        ui.setContent {
            CompositionLocalProvider(LocalMonochromeIcons provides monochrome) {
                RexTheme(theme.terminal.dark, theme) {
                    FannedPrograms(listOf(shell), 0, MaterialTheme.colorScheme.surface,
                        selected = selected, useProgramColors = true)
                }
            }
        }
        for (preset in listOf(themes.first { it.name == "Charcoal Atelier" }, ThemeCatalog.defaults.last())) {
            for (gray in listOf(false, true)) for (active in listOf(false, true)) {
                ui.runOnIdle { theme = preset; monochrome = gray; selected = active }
                val image = ui.onNodeWithContentDescription(shell.label).captureToImage().toPixelMap()
                val background = image[0, 0].toArgb()
                val visible = (0 until image.height).sumOf { y -> (0 until image.width).count { x ->
                    androidx.core.graphics.ColorUtils.calculateContrast(image[x,y].toArgb(), background) >= 2.9
                } }
                org.junit.Assert.assertTrue("${preset.name}, monochrome=$gray, selected=$active", visible > 4)
            }
        }
    }

    @Test fun dockUpdatesToTheSelectedLightAndDarkPresets() {
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val presets=ThemeCatalog.load(context).filterNot {it in ThemeCatalog.defaults}
        var theme by mutableStateOf(ThemeCatalog.defaults[1])
        var monochrome by mutableStateOf(false)
        ui.setContent {
            CompositionLocalProvider(LocalExpressiveMonochrome provides monochrome) {
                RexTheme(theme.terminal.dark,theme) {
                    ExpressiveDock("Editor","Session",1,false,false,{},{},null,{}) {}
                }
            }
        }
        for(dark in listOf(false,true)) {
            val preset=presets.first {it.terminal.dark==dark}
            ui.runOnIdle {theme=preset;monochrome=false}
            val pixels=ui.onNodeWithContentDescription("Show keyboard").captureToImage().toPixelMap()
            assertEquals(preset.name,preset.ui.getValue("accentSolid"),pixels[pixels.width/4,pixels.height/2].toArgb())
            captureExpressiveScreen("dock-preset-"+preset.id)
            ui.runOnIdle {monochrome=true}
            val neutral=ui.onNodeWithContentDescription("Show keyboard").captureToImage().toPixelMap()
            assertEquals((if(dark) expressiveDark else expressiveLight).primary.toArgb(),
                neutral[neutral.width/4,neutral.height/2].toArgb())
        }
    }

    @Test fun lightDockHasAWhiteBodyAndGraySelection() {
        var menuOpen by mutableStateOf(false)
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                ExpressiveDock("Editor", "Session", 1, menuOpen, false, { menuOpen = true }, {}, null, {}) {
                    ExpressivePanePill(listOf(BlockItem("a", "Shell"), BlockItem("b", "Editor")),
                        "a", emptyMap(), emptySet(), {}, {})
                }
            }
        }
        fun fill(label: String): Int {
            val pixels = ui.onNodeWithContentDescription(label).captureToImage().toPixelMap()
            return pixels[(pixels.width * .75f).toInt(), (pixels.height * .40f).toInt()].toArgb()
        }
        assertEquals(Color.White.toArgb(), fill("Tabs, 1"))
        assertEquals(expressiveLight.surfaceVariant.toArgb(), fill("Shell"))
        ui.onNodeWithContentDescription("Tabs, 1").performClick()
        assertEquals(expressiveLight.surfaceVariant.toArgb(), fill("Tabs, 1"))
        val tabs = ui.onNodeWithContentDescription("Tabs, 1").getUnclippedBoundsInRoot()
        val pane = ui.onNodeWithContentDescription("Shell").getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue("Tabs and the selected pane need a visible gap", pane.left - tabs.right >= 3.5.dp)
    }

    @Test fun activityAndMenuShareAContainerColorInBothThemes() {
        var dark by mutableStateOf(false)
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                ExpressiveTopActions(true,true,{},{})
            }
        }
        fun fill(label: String): Color {
            val pixels=ui.onNodeWithContentDescription(label).captureToImage().toPixelMap()
            return pixels[pixels.width/2,pixels.height*4/5]
        }
        for(night in listOf(false,true)) {
            ui.runOnIdle {dark=night}
            assertEquals(fill("Terminal menu"),fill("Activity"))
            ui.onNodeWithTag("Unread dot Activity",useUnmergedTree=true).assertIsDisplayed()
        }
    }

    @Test fun unreadMovesBetweenPaneDotAndEyeWhenSwitchingTabs() {
        var current by mutableStateOf("editor")
        val badges=ActivityBadges(tabs=mapOf("editor" to 1),panes=mapOf("nvim" to 1))
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                Box(Modifier.fillMaxSize()) {
                ExpressiveTopActions(badges.outsideTab(current)>0,true,{},{},Modifier.align(Alignment.TopEnd))
                Box(Modifier.align(Alignment.BottomCenter)) { ExpressiveDock(current,"Session",2,false,false,{},{},null,{}) {
                    val pane=if(current=="editor") "nvim" else "shell"
                    ExpressivePanePill(listOf(BlockItem(pane,pane)),pane,emptyMap(),emptySet(),{},{},badges.panes)
                }}
                }
            }
        }
        ui.onNodeWithTag("Pane unread dot nvim",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Activity").assertDoesNotExist()
        ui.runOnIdle {current="other"}
        ui.onNodeWithTag("Pane unread dot nvim",useUnmergedTree=true).assertDoesNotExist()
        ui.onNodeWithTag("Unread dot Activity",useUnmergedTree=true).assertIsDisplayed()
        val eye=ui.onNodeWithContentDescription("Activity").assertIsDisplayed().getUnclippedBoundsInRoot()
        val menu=ui.onNodeWithContentDescription("Terminal menu").getUnclippedBoundsInRoot()
        assertEquals(menu.top,eye.top)
        org.junit.Assert.assertTrue(menu.left-eye.right in 1.dp..3.dp)
    }

    @Test fun lonePaneOpensPaneListInEachDockSize() {
        var mode by mutableStateOf(0)
        var opens = 0
        ui.setContent {
            ExpressivePanePill(listOf(BlockItem("shell", "Shell")), "shell", emptyMap(), emptySet(),
                {}, { opens++ }, compactWhenNeeded = mode != 0, miniDock = mode == 1)
        }
        for (size in 0..2) {
            ui.runOnIdle { mode = size }
            ui.onNodeWithContentDescription("Shell").assertIsDisplayed().performTouchInput { longClick() }
            ui.runOnIdle { assertEquals(size + 1, opens) }
        }
    }

    @Test fun workingPaneReplacesItsSelectionFill() {
        var working by mutableStateOf(emptySet<String>())
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                Box(Modifier.background(Color.White)) {
                    ExpressivePanePill(listOf(BlockItem("a", "Shell"), BlockItem("b", "Editor")), "a",
                        emptyMap(), working, {}, {})
                }
            }
        }
        val pane = ui.onNodeWithContentDescription("Shell")
        fun count(color: Color): Int {
            val pixels = pane.captureToImage().toPixelMap()
            var total = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width)
                if (pixels[x,y].toArgb() == color.toArgb()) total++
            return total
        }
        val idleArea = count(expressiveLight.surfaceVariant)
        org.junit.Assert.assertTrue(idleArea > 0)
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { working = setOf("a") }
        ui.mainClock.advanceTimeBy(160)
        pane.assertIsSelected().assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Working"))
        assertEquals(0, count(expressiveLight.surfaceVariant))
        org.junit.Assert.assertTrue("Working shape should occupy most of the selected tile",
            count(expressiveLight.surfaceContainerHighest) > idleArea / 2)
        val initial = pane.captureToImage().asAndroidBitmap()
        ui.mainClock.advanceTimeBy(240)
        val later = pane.captureToImage().asAndroidBitmap()
        assertEquals(!android.animation.ValueAnimator.areAnimatorsEnabled(), initial.sameAs(later))
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("capturePaneMotion") == "true") {
            repeat(16) { frame ->
                ui.mainClock.advanceTimeBy(70)
                java.io.File(instrumentation.targetContext.cacheDir, "working-pane-$frame.png").outputStream().use {
                    pane.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
    }

    @Test fun openTabsHighlightFollowsDockEndCap() {
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                ExpressiveDock("Editor","Session",2,true,false,{},{},null,{}) {}
            }
        }
        val title=ui.onNodeWithContentDescription("Tabs, 2").getUnclippedBoundsInRoot()
        val keyboard=ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
        assertEquals(3f,(title.top-keyboard.top).value,.6f)
        assertEquals(3f,(keyboard.bottom-title.bottom).value,.6f)
    }

    @Test fun workingTabCountMorphsAroundAStationaryNumber() {
        var working by mutableStateOf(false)
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                ExpressiveDock("Editor", "Session", 3, false, working, {}, {}, null, {}) {}
            }
        }
        val tabs = ui.onNodeWithContentDescription("Tabs, 3")
        val number = ui.onNodeWithText("3", useUnmergedTree = true)
        val initialBounds = number.fetchSemanticsNode().boundsInRoot
        ui.mainClock.autoAdvance = false
        fun pixels(): List<Int> {
            val image = tabs.captureToImage().toPixelMap()
            val center = initialBounds.center - tabs.fetchSemanticsNode().boundsInRoot.topLeft
            val radius = with(ui.density) { 15.dp.roundToPx() }
            return buildList {
                for (y in center.y.toInt() - radius until center.y.toInt() + radius)
                    for (x in center.x.toInt() - radius until center.x.toInt() + radius)
                        add(image[x, y].toArgb())
            }
        }
        val idle = pixels()
        ui.mainClock.advanceTimeBy(300)
        assertEquals(idle, pixels())
        ui.runOnIdle { working = true }
        ui.mainClock.advanceTimeByFrame()
        tabs.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Another tab is working"))
        val first = pixels()
        ui.mainClock.advanceTimeBy(380)
        if (android.animation.ValueAnimator.areAnimatorsEnabled())
            org.junit.Assert.assertNotEquals(first, pixels())
        else assertEquals(first, pixels())
        assertEquals(initialBounds, number.fetchSemanticsNode().boundsInRoot)
        val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        java.io.File(context.cacheDir,"dock-working-tab-count.png").outputStream().use {
            tabs.captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
        ui.runOnIdle {working=false}
        ui.mainClock.advanceTimeBy(1000)
        assertEquals(idle,pixels())
    }

    @Test fun miniDockSamplesTheTerminalBackdrop() = checkHaze(false,mini=true)
    @Test fun lightBarSamplesTheTerminalBackdrop() = checkHaze(false)
    @Test fun darkBarSamplesTheTerminalBackdrop() = checkHaze(true)
    @Test fun lightDock()=checkDock(false)
    @Test fun compactDock()=checkDock(false,compact=true)
    @Test fun darkDock()=checkDock(true)
}
