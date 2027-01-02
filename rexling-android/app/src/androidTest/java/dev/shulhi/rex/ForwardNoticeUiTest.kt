package dev.shulhi.rex

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ForwardNoticeUiTest {
    @get:Rule val ui=createComposeRule()
    @Test fun noticeMatchesThePaneIndicatorBottomAsItMoves() {
        val original=PortForwards.linkNotice
        val indicatorInset=mutableStateOf(4.dp)
        val indicatorAtEnd=mutableStateOf(false)
        val blocks=listOf(BlockItem("a","Shell"),BlockItem("b","Shell"))
        try {
            ui.runOnIdle {PortForwards.linkNotice=ForwardLinkNotice("preview","Shipyard · 4321")}
            ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
                val obstacles=remember {mutableStateMapOf<Any,Rect>()}
                val haze=remember {HazeState()}
                val background=MaterialTheme.colorScheme.background
                val backdrop=rememberPaneControlBackdrop(true,background)
                CompositionLocalProvider(LocalWorkspaceNoticeObstacles provides obstacles,LocalWorkspaceLiquidBackdrop provides backdrop) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Box(Modifier.matchParentSize()
                            .then(if(backdrop!=null) Modifier.layerBackdrop(backdrop) else Modifier).background(background))
                        Box(
                            Modifier.align(if(indicatorAtEnd.value) Alignment.BottomEnd else Alignment.BottomStart)
                                .offset(y=-indicatorInset.value)
                                .size(58.dp,24.dp).workspaceNoticeObstacle(PaneIndicatorNoticeAnchor).testTag("Pane indicator"))
                        WorkspaceTransferNotices(null)
                    }
                }
            }}
            val notice=ui.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle,"Port forwarding"))
            val indicator=ui.onNodeWithTag("Pane indicator",useUnmergedTree=true)
            for(inset in listOf(4.dp,24.dp)) {
                ui.runOnIdle {indicatorInset.value=inset}
                assertEquals(indicator.getUnclippedBoundsInRoot().bottom.value,
                    notice.getUnclippedBoundsInRoot().bottom.value,1f)
            }
            ui.runOnIdle {indicatorAtEnd.value=true}
            assertEquals(8f,indicator.getUnclippedBoundsInRoot().top.value-notice.getUnclippedBoundsInRoot().bottom.value,1f)
        } finally {ui.runOnIdle {PortForwards.linkNotice=original}}
    }

    @Test fun noticeMovesJustAboveTheDockOnlyWhenTheirBoundsOverlap() {
        val original=PortForwards.linkNotice
        val dockOnRight=mutableStateOf(false)
        val dockHeight=mutableStateOf(32.dp)
        try {
            ui.runOnIdle {PortForwards.linkNotice=ForwardLinkNotice("preview","Shipyard · 4321")}
            ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
                val obstacles=remember {mutableStateMapOf<Any,Rect>()}
                CompositionLocalProvider(LocalWorkspaceNoticeObstacles provides obstacles) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Box(Modifier.align(if(dockOnRight.value) Alignment.BottomEnd else Alignment.BottomStart)
                            .size(40.dp,dockHeight.value).workspaceNoticeObstacle().testTag("Floating dock"))
                        WorkspaceTransferNotices(null)
                    }
                }
            }}
            val notice=ui.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle,"Port forwarding"))
            val dock=ui.onNodeWithTag("Floating dock")
            val base=notice.getUnclippedBoundsInRoot()
            ui.runOnIdle {dockOnRight.value=true}
            val aboveDock=notice.getUnclippedBoundsInRoot()
            assertEquals(base.right.value,aboveDock.right.value,1f)
            assertEquals(8f,dock.getUnclippedBoundsInRoot().top.value-aboveDock.bottom.value,1f)
            ui.runOnIdle {dockHeight.value=68.dp}
            assertEquals(8f,dock.getUnclippedBoundsInRoot().top.value-notice.getUnclippedBoundsInRoot().bottom.value,1f)
            ui.runOnIdle {dockOnRight.value=false}
            assertEquals(base.bottom.value,notice.getUnclippedBoundsInRoot().bottom.value,1f)
        } finally {ui.runOnIdle {PortForwards.linkNotice=original}}
    }

    @Test fun startingNoticeFollowsTheWorkspaceAsKeyboardAndToolbarClose() {
        val original=PortForwards.linkNotice
        val keyboardOpen=mutableStateOf(true)
        try {
            ui.runOnIdle {PortForwards.linkNotice=ForwardLinkNotice("preview","Shipyard · 4321")}
            ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(bottom=if(keyboardOpen.value) 180.dp else 0.dp)) {
                    Box(Modifier.weight(1f).fillMaxWidth().testTag("Notice area")) {
                        WorkspaceTransferNotices(null) {
                            Box(Modifier.size(100.dp,32.dp).testTag("Upload notice"))
                        }
                    }
                    if(keyboardOpen.value) Spacer(Modifier.height(46.dp))
                }
            }}
            val area=ui.onNodeWithTag("Notice area")
            val notice=ui.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle,"Port forwarding"))
            fun checkPosition(): Float {
                val bounds=notice.assertIsDisplayed().getUnclippedBoundsInRoot()
                val workspace=area.getUnclippedBoundsInRoot()
                val upload=ui.onNodeWithTag("Upload notice").getUnclippedBoundsInRoot()
                assertEquals(12f,workspace.bottom.value-bounds.bottom.value,1f)
                assertEquals(12f,workspace.right.value-bounds.right.value,1f)
                assertEquals(6f,bounds.top.value-upload.bottom.value,1f)
                return bounds.bottom.value
            }
            ui.onNodeWithText("Starting forward…").assertIsDisplayed()
            val openPosition=checkPosition()
            ui.runOnIdle {keyboardOpen.value=false}
            assertEquals(226f,checkPosition()-openPosition,2f)
        } finally {ui.runOnIdle {PortForwards.linkNotice=original}}
    }

    @Test fun readyNoticeKeepsActionsCompactAndDismisses() {
        val original=PortForwards.linkNotice
        try {
            ui.runOnIdle {PortForwards.linkNotice=ForwardLinkNotice("preview","Shipyard · 4321 → 4321","http://127.0.0.1:4321/")}
            ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {Surface(Modifier.fillMaxSize()) {Box(Modifier.fillMaxSize()) {ForwardLinkUi(Modifier.align(Alignment.BottomEnd))}}}}
            ui.onNodeWithContentDescription("Open forwarded link").assertIsDisplayed()
            ui.onNodeWithContentDescription("Copy forwarded link").assertIsDisplayed()
            val bounds=ui.onNodeWithContentDescription("Open forwarded link").getUnclippedBoundsInRoot()
            val open=ui.onNodeWithContentDescription("Copy forwarded link").getUnclippedBoundsInRoot()
            assertTrue("Notice fits in two compact rows",open.bottom.value-bounds.top.value<72f)
            ui.waitForIdle()
            val instrumentation=InstrumentationRegistry.getInstrumentation()
            Thread.sleep(300)
            File(instrumentation.targetContext.cacheDir,"forward-notice.png").outputStream().use {instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
            ui.onNodeWithContentDescription("Dismiss forwarding notice").performClick()
            ui.runOnIdle {assertNull(PortForwards.linkNotice)}
        } finally {ui.runOnIdle {PortForwards.linkNotice=original}}
    }
}
