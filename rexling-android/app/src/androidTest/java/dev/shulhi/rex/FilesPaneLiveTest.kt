package dev.shulhi.rex

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

/** Run against a disposable Rex session containing README.md and diagram.png. */
class FilesPaneLiveTest {
    @get:Rule val ui = createComposeRule()

    @Test fun lineNumbersAlignWithOffsetDock() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                val scope=rememberCoroutineScope()
                val workspace=remember { FilesWorkspace(ServerProfile("test","Test","https://example.invalid"),
                    "session",emptySet(),FileDownloads(context,scope),mutableStateMapOf(),14f,null,{},
                    dockLeft=mutableStateOf(null)) }
                CompositionLocalProvider(LocalFilesWorkspace provides workspace) {
                    Column {
                        Box(Modifier.weight(1f).padding(start=6.dp)) {
                            FileTextLines(listOf("A wrapped line ".repeat(15),"Second line"),false,18f)
                        }
                        Box(Modifier.padding(start=24.dp)) {
                            ExpressiveDock("Files","Test",1,false,false,{},{},null,{},filesFocused=true) {}
                        }
                    }
                }
            }
        }
        val expected=with(ui.density) {24.dp.roundToPx()+DockHorizontalInset.roundToPx()}
        for(number in listOf("1","2")) {
            val x=ui.onAllNodesWithText(number,useUnmergedTree=true).onFirst().fetchSemanticsNode().boundsInRoot.left
            org.junit.Assert.assertEquals(expected.toFloat(),x,1f)
        }
    }

    @Test fun textScrollsBehindDockAndEndsAboveIt() {
        val lines=List(80) {"Sample line ${it+1}"}
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                Box(Modifier.fillMaxWidth().height(360.dp)) {
                    FileTextLines(lines,false,16f,bottomInset=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()+60.dp)
                    Box(Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) {
                        ExpressiveDock("Files","Test",1,false,false,{},{},null,{},filesFocused=true) {}
                    }
                }
            }
        }
        val dockTop=ui.onNodeWithContentDescription("Tabs, 1").fetchSemanticsNode().boundsInRoot.top
        val visible=ui.onAllNodes(hasText("Sample line",substring=true)).fetchSemanticsNodes()
        org.junit.Assert.assertTrue(visible.any {it.boundsInRoot.center.y > dockTop})
        val list=ui.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(lines.lastIndex)
        list.performTouchInput { swipeUp(startY=centerY,endY=height*.15f) }
        ui.waitForIdle()
        val last=ui.onNodeWithText(lines.last()).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("Last line $last must clear dock at $dockTop",last.height>0f && last.bottom <= dockTop)
    }

    private fun checkSearchField(stacked: Boolean, name: String) {
        val toggle=ui.onNodeWithContentDescription("Find a file")
        toggle.performClick()
        val field=ui.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val button=ui.onNodeWithContentDescription("View files").getUnclippedBoundsInRoot()
        org.junit.Assert.assertEquals((button.bottom-button.top).value,(field.bottom-field.top).value,.6f)
        val gap=if(stacked) button.top-field.bottom else button.left-field.right
        org.junit.Assert.assertEquals(8f,gap.value,.6f)
        captureExpressiveScreen(name)
        toggle.performClick()
    }

    @Test fun filesInRightSplit() {
        val args = InstrumentationRegistry.getArguments()
        val endpoint = args.getString("filesEndpoint")
        val session = args.getString("filesSession")
        val browser = args.getString("filesBlock")
        val terminal = args.getString("terminalBlock")
        assumeNotNull(endpoint, session, browser, terminal)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var fraction by mutableFloatStateOf(.5f)
        var lower by mutableStateOf(false)
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[1]) {
                val scope = rememberCoroutineScope()
                val client = remember { RexConnection(context.applicationContext as android.app.Application, scope, "") }
                DisposableEffect(client) { onDispose { client.close() } }
                val workspace = remember { FilesWorkspace(ServerProfile("local","Test",endpoint!!),session!!,
                    setOf(browser!!),FileDownloads(context,scope),mutableStateMapOf(),14f,browser,{},topMenuPane=browser) }
                val chrome = if (lower) workspace.copy(eyePane=null,topMenuPane=null,actionsInPane=true) else workspace
                CompositionLocalProvider(LocalFilesWorkspace provides chrome) {
                    MultiPaneLayout(client, session!!, "tab", buildList {
                        add(PanePlacement(terminal!!,0f,0f,fraction,1f))
                        if (lower) add(PanePlacement("upper",fraction,0f,1f-fraction,.5f))
                        add(PanePlacement(browser!!,fraction,if(lower) .5f else 0f,1f-fraction,if(lower) .5f else 1f))
                    }, browser!!,terminal!!,false,
                        emptyMap(),emptySet(),14f,onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},
                        imeEnterSubmits=false,keyboardChrome={0},extendsUnderNavigation=false,
                        hazeState=remember {dev.chrisbanes.haze.HazeState()},captureBackdrop=false)
                }
            }
        }
        ui.waitUntil(15000) {ui.onAllNodesWithText("README.md").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("README.md").assertIsDisplayed()
        ui.onNodeWithContentDescription("Terminal menu").assertIsDisplayed()
        checkSearchField(true,"files-search-stacked")
        captureExpressiveScreen("files-narrow-split")
        ui.runOnIdle {fraction=.18f}
        ui.onNodeWithText("Name").assertIsDisplayed()
        ui.onNodeWithText("Modified").assertIsDisplayed()
        captureExpressiveScreen("files-wide-split")
        ui.runOnIdle {lower=true}
        val filter=ui.onNodeWithContentDescription("View files").assertIsDisplayed().getUnclippedBoundsInRoot()
        ui.onNodeWithContentDescription("Find a file").assertWidthIsEqualTo(36.dp).assertHeightIsEqualTo(36.dp)
        val root=ui.onRoot().getUnclippedBoundsInRoot()
        // The lower tile starts 3 dp below the split. Match its header’s horizontal inset.
        org.junit.Assert.assertEquals((root.top+(root.bottom-root.top)/2+3.dp+8.dp).value,filter.top.value,1f)
        val heading=ui.onNodeWithText("Modified")
        val headingTop=heading.getUnclippedBoundsInRoot().top
        org.junit.Assert.assertTrue(headingTop >= filter.bottom + 7.dp)
        val entries=ui.onNode(hasScrollToIndexAction())
        entries.performTouchInput { swipeUp() }
        heading.assertIsDisplayed()
        org.junit.Assert.assertEquals(headingTop.value,heading.getUnclippedBoundsInRoot().top.value,.1f)
        captureExpressiveScreen("files-sticky-heading")
        entries.performScrollToIndex(0)
        checkSearchField(false,"files-search-inline")
        captureExpressiveScreen("files-lower-right-split")
        ui.onNodeWithContentDescription("Folder actions").assertWidthIsEqualTo(36.dp).assertHeightIsEqualTo(36.dp).performClick()
        ui.onNodeWithText("Upload").assertIsDisplayed()
        val labelLayouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        ui.onNodeWithText("Copy directory path",useUnmergedTree=true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {it(labelLayouts)}
        org.junit.Assert.assertEquals(1,labelLayouts.single().lineCount)
        org.junit.Assert.assertFalse(labelLayouts.single().hasVisualOverflow)
        captureExpressiveScreen("compact-transfer-actions")
        ui.onNodeWithText("Upload").performClick()
        ui.onNodeWithContentDescription("View files").performClick()
        ui.onNodeWithText("Show hidden files").performClick().assertIsSelected()
        captureExpressiveScreen("compact-file-filter")
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        ui.waitUntil { ui.onAllNodesWithText("Show hidden files").fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithText("README.md").performClick()
        ui.waitUntil(15000) {ui.onAllNodesWithText("Rexling preview test").fetchSemanticsNodes().isNotEmpty()}
    }

    @Test fun browseAndPreview() {
        val args = InstrumentationRegistry.getArguments()
        val endpoint = args.getString("filesEndpoint")
        val session = args.getString("filesSession")
        val browser = args.getString("filesBlock")
        assumeNotNull(endpoint,session,browser)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var dark by mutableStateOf(false)
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                val scope = rememberCoroutineScope()
                val downloads = remember { FileDownloads(context,scope) }
                val workspace = remember { FilesWorkspace(ServerProfile("local","Test",endpoint!!),session!!,
                    setOf(browser!!),downloads,mutableStateMapOf(),14f,null,{},topMenuPane=browser,dockLeft=mutableStateOf(null),tabLeft=mutableStateOf(null)) }
                CompositionLocalProvider(LocalFilesWorkspace provides workspace) { Column {
                    Box(Modifier.weight(1f)) { FilesPane(workspace,browser!!,true,WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),8.dp) {} }
                    ExpressiveDock("Files","Test",1,false,false,{},{},null,{},filesFocused=true,
                        fileAction={joined->workspace.targets[browser]?.let {BrowserActionButton(it,downloads,{},joined)}}) {}
                } }
            }
        }
        fun waitText(text: String) {
            ui.waitUntil(15000) {ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}
        }
        fun back() {InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)}
        waitText("README.md")
        checkSearchField(false,"files-search-full")
        val squareStart=ui.onNodeWithContentDescription("Tabs, 1").getUnclippedBoundsInRoot().left + 10.dp + 4.dp
        val rowStart=ui.onNodeWithText("README.md").getUnclippedBoundsInRoot().left
        org.junit.Assert.assertEquals(squareStart.value,(rowStart+6.dp).value,.6f)
        ui.onNodeWithContentDescription("Show keyboard").assertDoesNotExist()
        ui.onNodeWithContentDescription("View files").performClick()
        ui.onNodeWithText("Show hidden files").assertIsNotSelected().performClick().assertIsSelected()
        captureExpressiveScreen("files-filter-light")
        back()
        ui.onNodeWithText("Show hidden files").assertDoesNotExist()
        captureExpressiveScreen("files-list-light")
        ui.runOnIdle {dark=true}
        ui.waitForIdle()
        fun buttonFill(label: String): androidx.compose.ui.graphics.Color {
            val pixels=ui.onNodeWithContentDescription(label).captureToImage().toPixelMap()
            return pixels[pixels.width/2,pixels.height*3/4]
        }
        org.junit.Assert.assertEquals(expressiveDark.surfaceContainer,buttonFill("Find a file"))
        org.junit.Assert.assertEquals(buttonFill("Find a file"),buttonFill("Terminal menu"))
        captureExpressiveScreen("files-list-dark")
        ui.onNodeWithText("README.md").performClick()
        waitText("Rexling preview test")
        ui.onNodeWithContentDescription("File actions").assertExists()
        captureExpressiveScreen("files-text-dark")
        ui.onNodeWithContentDescription("File actions").performClick()
        ui.onNodeWithText("Download").assertIsDisplayed()
        captureExpressiveScreen("files-download-menu-dark")
        back()
        ui.onNodeWithText("Download").assertDoesNotExist()
        back()
        ui.onNodeWithText("diagram.png").performClick()
        ui.waitUntil(15000) {ui.onAllNodesWithText(" × ",substring=true).fetchSemanticsNodes().isNotEmpty()}
        captureExpressiveScreen("files-image-dark")
        back()
        waitText("README.md")
        ui.onNodeWithContentDescription("File actions").assertDoesNotExist()
    }
}
