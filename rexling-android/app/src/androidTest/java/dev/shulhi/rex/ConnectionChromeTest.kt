package dev.shulhi.rex

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectionChromeTest {
    @get:Rule val ui=createComposeRule()
    @Test fun inlineExpressiveFailureKeepsDetailAndRetryInBothThemes() {
        var dark by mutableStateOf(false)
        var retries=0
        val detail="The host did not complete the connection."
        ui.setContent { RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
            ConnectionNotice(ConnectionFeedback(ConnectionNoticeKind.FAILED,detail),{retries++})
        }}
        for(night in listOf(false,true)) {
            ui.runOnIdle {dark=night}
            ui.onNodeWithText("Connection failed").assertIsDisplayed()
            ui.onNodeWithText(detail).assertIsDisplayed()
            captureExpressiveScreen("inline-connection-error-$night")
            ui.onNodeWithText("Retry").performClick()
        }
        ui.runOnIdle {assertEquals(2,retries)}
    }

    @Test fun expressiveFailureOffersHostManagementAndRetry() {
        var retries=0
        var hosts=0
        val host=ServerProfile.create("Workstation","https://work.example","work")
        ui.setContent { RexTheme(true,ThemeCatalog.defaults[0]) {
            ConnectionNotice(ConnectionFeedback(ConnectionNoticeKind.FAILED,"Host not found"),
                {retries++},host=host,onHosts={hosts++})
        }}
        ui.onNodeWithText("Workstation").assertIsDisplayed()
        ui.onNodeWithText("Host not found").assertIsDisplayed()
        ui.onNodeWithText(serverCheckAdvice("Host not found")).assertIsDisplayed()
        ui.onNodeWithText("Retry").performClick()
        ui.onNodeWithText("Remote hosts").performClick()
        ui.runOnIdle {assertEquals(1,retries);assertEquals(1,hosts)}
    }
    @Test fun expressiveUndoCentersAndClearsTopActionsAtNarrowWidths() {
        var width by mutableStateOf(220.dp)
        var undo=0
        ui.setContent { Box(Modifier.size(width,180.dp).testTag("Workspace")) {
            ClosedTerminalNotice(false,remember {HazeState()},{undo++},{},
                Modifier.align(Alignment.TopCenter).clearTopActions(width==220.dp,true).testTag("Undo pill"))
            ExpressiveTopActions(width==220.dp,true,{},{},Modifier.align(Alignment.TopEnd))
        }}
        for(w in listOf(220.dp,360.dp)) {
            ui.runOnIdle {width=w}
            val area=ui.onNodeWithTag("Workspace").getUnclippedBoundsInRoot()
            val pill=ui.onNodeWithTag("Undo pill").getUnclippedBoundsInRoot()
            assertEquals((area.left+area.right).value/2,(pill.left+pill.right).value/2,.5f)
            val menu=ui.onNodeWithContentDescription("Terminal menu").getUnclippedBoundsInRoot()
            if(w==220.dp) assertTrue(pill.top>=menu.bottom) else assertEquals(area.top,pill.top)
            ui.onNodeWithText("Undo").assertIsDisplayed().performClick()
        }
        ui.runOnIdle {assertEquals(2,undo)}
    }

    @Test fun expressiveStatusAndTransferPillsShareTheSingleLineHeight() {
        val target = ImageTarget("fixture", "https://fixture", "s", "b", 1, 1, ProgramKind.CODEX, "Fixture")
        ui.setContent {
            Column {
                ConnectionNotice(ConnectionFeedback(ConnectionNoticeKind.OFFLINE), {}, Modifier.testTag("status"))
                ImageUploadOverlay(ImageUploadStatus(target, ImagePhase.SUCCESS), {}, {}, Modifier.testTag("upload"))
                ClosedTerminalNotice(false, remember { HazeState() }, {}, {}, Modifier.testTag("undo"))
            }
        }
        for (tag in listOf("status", "upload", "undo")) {
            val pixels = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height
            assertEquals(with(ui.density) { 40.dp.toPx() }, pixels, 1f)
        }
    }

    @Test fun expressiveActionNoticesMatchAndWrapWhenThePaneNarrows() {
        var width by mutableStateOf(360.dp)
        var taken = false
        ui.setContent {
            Column(Modifier.size(width, 240.dp)) {
                ClosedTerminalNotice(false, remember { HazeState() }, {}, {}, Modifier.testTag("undo"))
                OtherOwnerNotice("pane", true, true, 120 to 40, { taken = true }, Modifier.testTag("take"))
            }
        }
        ui.mainClock.advanceTimeBy(500)
        fun height(tag: String) = ui.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.height
        fun labelLayout(): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText("Sized elsewhere 120×40").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single()
        }
        assertEquals(height("undo"), height("take"), 1f)
        assertEquals(1, labelLayout().lineCount)
        ui.runOnIdle { width = 180.dp }
        assertTrue(labelLayout().lineCount > 1)
        assertFalse(labelLayout().hasVisualOverflow)
        ui.onNodeWithText("Take over").performClick()
        ui.runOnIdle { assertTrue(taken) }
    }

    @Test fun closedTerminalNoticeKeepsCompactLabelsAndInlineUndo() {
        var undos = 0
        var dismisses = 0
        ui.setContent { MaterialTheme {
            ClosedTerminalNotice(false, remember { HazeState() }, { undos++ }, { dismisses++ },
                Modifier.testTag("Closed terminal notice"))
        } }
        ui.onNodeWithTag("Closed terminal notice").assertHeightIsEqualTo(32.dp)
        for (label in listOf("Pane closed", "Undo")) {
            val results = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(label).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
            assertEquals(13.sp, results.single().layoutInput.style.fontSize)
        }
        ui.onNodeWithText("Undo").performClick()
        ui.onNodeWithText("Pane closed").performClick()
        ui.runOnIdle {
            assertEquals(1, undos)
            assertEquals(1, dismisses)
        }
    }

    @Test fun takeoverNoticeIsContextualAndDisappearsWhenTheOtherOwnerLeaves() {
        val other=mutableStateOf(true);var takes=0;var capture=false
        ui.setContent {MaterialTheme {OtherOwnerNotice("b",other.value,true,67 to 25,{takes++},onVisibleChange={capture=it})}}
        ui.mainClock.autoAdvance=false;ui.mainClock.advanceTimeBy(450)
        for(label in listOf("Sized elsewhere 67×25","Take over")) {
            val layouts=mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(label).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) {assertTrue(it(layouts))}
            assertEquals(13.sp,layouts.single().layoutInput.style.fontSize)
        }
        ui.onNodeWithText("Take over").performClick();ui.runOnIdle {assertTrue(capture);assertEquals(1,takes);other.value=false}
        ui.mainClock.advanceTimeByFrame();ui.onNodeWithText("Take over").assertDoesNotExist();ui.runOnIdle {assertFalse(capture)}
    }
    @Test fun takeoverNoticeStaysBelowAnOverlappingHeaderAndAtTheRightEdge() {
        val overlap=with(ui.density) {24.dp.roundToPx()}
        val headerGap=with(ui.density) {6.dp.toPx()}
        val cornerClearance=mutableStateOf(0.dp)
        val endGap=with(ui.density) {10.dp.toPx()}
        ui.setContent {MaterialTheme {
            Column {
                Box(Modifier.size(310.dp,56.dp).testTag("Header"))
                Box(Modifier.size(310.dp,160.dp).offset(y=(-24).dp)) {
                    OtherOwnerNotice("b",true,true,67 to 25,{},
                        modifier=otherOwnerNoticePosition({overlap},cornerClearance.value).testTag("Takeover pill"))
                }
            }
        }}
        ui.mainClock.advanceTimeBy(450)
        val header=ui.onNodeWithTag("Header").fetchSemanticsNode().boundsInRoot
        val pill=ui.onNodeWithTag("Takeover pill").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(header.bottom+headerGap,pill.top,1f)
        assertEquals(header.right-endGap,pill.right,1f)
        assertTrue("Takeover pill should stay compact",pill.height<=with(ui.density) {33.dp.toPx()})
        ui.runOnIdle {cornerClearance.value=44.dp}
        val belowControls=ui.onNodeWithTag("Takeover pill").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(pill.top+with(ui.density) {44.dp.toPx()},belowControls.top,1f)
        assertEquals(pill.right,belowControls.right,1f)
    }
    private fun expressiveTakeover(dark: Boolean) {
        val inset=with(ui.density) {32.dp.roundToPx()}
        var takes=0
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("Workspace")) {
                    OtherOwnerNotice("a",true,true,80 to 24,{takes++},
                        otherOwnerNoticePosition({inset},0.dp,start=true).testTag("Takeover"))
                }
            }
        }
        ui.mainClock.advanceTimeBy(500)
        val workspace=ui.onNodeWithTag("Workspace").getUnclippedBoundsInRoot()
        val notice=ui.onNodeWithTag("Takeover").getUnclippedBoundsInRoot()
        assertTrue(notice.top-workspace.top in 37.dp..39.dp)
        assertTrue(notice.left-workspace.left in 11.dp..13.dp)
        captureExpressiveScreen("takeover-$dark")
        ui.onNodeWithText("Take over").performClick()
        ui.runOnIdle {assertEquals(1,takes)}
    }
    @Test fun lightExpressiveTakeoverClearsStatusBar()=expressiveTakeover(false)
    @Test fun darkExpressiveTakeoverClearsStatusBar()=expressiveTakeover(true)

    @Test fun cancelledOwnershipNoticeDoesNotResurrectAfterItsDelay() {
        val other=mutableStateOf(true)
        ui.setContent {MaterialTheme {OtherOwnerNotice("b",other.value,true,67 to 25,{})}}
        ui.mainClock.autoAdvance=false;ui.mainClock.advanceTimeBy(100);ui.runOnIdle {other.value=false}
        ui.mainClock.advanceTimeBy(1000);ui.onNodeWithText("Take over").assertDoesNotExist()
    }
    @Test fun darkReconnectPillUsesTheThemeForeground() {
        var foreground=Color.Unspecified
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            foreground=MaterialTheme.colorScheme.onSurface
            ConnectionNotice(ConnectionFeedback(ConnectionNoticeKind.RECONNECTING),{})
        }}
        val layouts=mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Reconnecting… Input paused").assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) {assertTrue(it(layouts))}
        val layout=layouts.single().layoutInput
        assertEquals(13.sp,layout.style.fontSize)
        assertEquals(foreground,layout.style.color)
        assertEquals(foreground.copy(alpha=.94f),layout.text.spanStyles.last().item.color)
    }

    @Test fun darkConnectionFailureUsesBrightTextAndErrorColoredRetry() {
        var foreground=Color.Unspecified
        var retryInk=Color.Unspecified
        var retries=0
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            val colors=MaterialTheme.colorScheme
            foreground=colors.onSurface
            retryInk=colors.error
            ConnectionNotice(ConnectionFeedback(ConnectionNoticeKind.FAILED),{retries++})
        }}
        for((label,expected) in listOf("Connection failed" to foreground,"Retry" to retryInk)) {
            val layouts=mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(label).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) {assertTrue(it(layouts))}
            assertEquals(13.sp,layouts.single().layoutInput.style.fontSize)
            assertEquals(expected,layouts.single().layoutInput.style.color)
        }
        ui.onNodeWithText("Retry").performClick()
        ui.runOnIdle {assertEquals(1,retries)}
    }

    @Test fun centeredReconnectLeavesTheTerminalBackgroundVisible() {
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            val haze=remember {HazeState()}
            Box(Modifier.size(320.dp,180.dp)) {
                Box(Modifier.fillMaxSize().hazeSource(haze).background(Color.Green))
                ConnectionNotice(ConnectionFeedback(ConnectionNoticeKind.RECONNECTING),{},
                    modifier=Modifier.align(Alignment.Center).testTag("Centered connection notice"),
                    hazeState=haze,host=ServerProfile("mac","Mac","https://mac.example"))
            }
        }}
        val notice=ui.onNodeWithTag("Centered connection notice").assertIsDisplayed().captureToImage().toPixelMap()
        assertEquals(Color.Green,notice[notice.width/4,6])
        ui.onNodeWithText("Reconnecting…").assertIsDisplayed()
    }

    @Test fun reconnectNoticeMakesPausedInputAndRetryExplicit() {
        val feedback=mutableStateOf(ConnectionFeedback(ConnectionNoticeKind.OFFLINE,"Your phone is offline."));var retries=0
        ui.setContent {MaterialTheme {ConnectionNotice(feedback.value,{retries++},Modifier.testTag("Top connection bubbles"))}}
        ui.onNodeWithText("Waiting for network").assertIsDisplayed()
        ui.onNodeWithText("Retry").assertDoesNotExist()
        ui.runOnIdle {feedback.value=ConnectionFeedback(ConnectionNoticeKind.RECONNECTING)}
        ui.onNodeWithText("Reconnecting… Input paused").assertIsDisplayed()
        ui.onNodeWithText("Retry").assertDoesNotExist()
        val bubbles=ui.onNodeWithTag("Top connection bubbles")
        assertTrue("Reconnecting should stay compact",bubbles.fetchSemanticsNode().boundsInRoot.height<with(ui.density) {34.dp.toPx()})
        ui.runOnIdle {feedback.value=ConnectionFeedback(ConnectionNoticeKind.FAILED,"Host did not respond")}
        val title=ui.onNodeWithText("Connection failed").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val description=ui.onNodeWithText("Host did not respond").assertIsDisplayed()
        val layouts=mutableListOf<TextLayoutResult>()
        description.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {assertTrue(it(layouts))}
        assertEquals(12.sp,layouts.single().layoutInput.style.fontSize)
        val detail=description.fetchSemanticsNode().boundsInRoot
        val retry=ui.onNodeWithText("Retry").assertIsDisplayed()
        val action=retry.fetchSemanticsNode().boundsInRoot
        assertTrue(detail.top>=title.bottom)
        assertTrue(action.left>=maxOf(title.right,detail.right))
        assertTrue(action.center.y in title.top..detail.bottom)
        retry.performClick();ui.runOnIdle {assertEquals(1,retries)}
    }
}
