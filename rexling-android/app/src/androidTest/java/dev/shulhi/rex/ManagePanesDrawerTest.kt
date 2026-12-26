package dev.shulhi.rex

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ManagePanesDrawerTest {
    @get:Rule val ui=createComposeRule()
    private val windows=mutableStateOf(listOf(WindowItem("w1","Project",listOf(BlockItem("a","Terminal"),BlockItem("b","Claude"),BlockItem("d","nvim")),
        listOf(PanePlacement("a",0f,0f,.4f,1f),PanePlacement("b",.4f,0f,.6f,.5f),PanePlacement("d",.4f,.5f,.6f,.5f))),
        WindowItem("w2","Terminal 2",listOf(BlockItem("c","Codex")))))
    private val programs=mapOf("a" to ProgramIdentity.resolve(listOf("fish")),"b" to ProgramIdentity.resolve(listOf("claude")),"c" to ProgramIdentity.resolve(listOf("codex")),"d" to ProgramIdentity.resolve(listOf("nvim")))
    private val calls=mutableListOf<String>()
    private fun show(enabled: Boolean=true,empty: Boolean=false,dark: Boolean=false,selectedBlock: String="b",withoutLayout: Boolean=false) {
        ui.setContent {RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
            val window=windows.value.first().let {if(withoutLayout) it.copy(layout=emptyList()) else it}
            ManagePanesDrawer(window.takeUnless {empty},selectedBlock,programs,
                mapOf("b" to "Plan next steps","c" to "Review changes"),mapOf("a" to "~/Dev/rexling","b" to "~/Dev/portside"),
                enabled,enabled && !empty,onPane={calls+="pane:$it"},
                onNewPane={anchor,split->calls+="new-pane:$anchor:${split.direction}"},
                onClosePane={calls+="close-pane:${it.id}"},onClose={calls+="dismiss"})
        }}
    }
    private fun row(description: String)=ui.onNodeWithContentDescription(description)
    private fun action(label: String)=ui.onNodeWithContentDescription(label)

    @Test fun listOpensPanesAndUsesSharedDrawerTypography() {
        show()
        ui.onNodeWithText("Pane list",useUnmergedTree=true).assertDrawerTitleTypography()
        row("Pane Plan next steps").assertIsSelected()
        ui.onNodeWithText("Plan next steps",useUnmergedTree=true).assertPaneTitleTypography()
        ui.onNodeWithText("Viewing · ~/Dev/portside",useUnmergedTree=true).assertPaneDetailTypography()
        row("Pane fish").performTouchInput {click()}
        ui.runOnIdle {assertEquals(listOf("pane:a"),calls)}
    }

    @Test fun closeAndSplitActionsUseTheSwipedPane() {
        show()
        row("Pane Plan next steps").swipeForSwitcherActions()
        action("Split right").performTouchInput {click()}
        row("Pane nvim").swipeForSwitcherActions()
        capture("pane-actions")
        action("Split below").performTouchInput {click()}
        row("Pane fish").swipeForSwitcherActions()
        action("Close pane").performTouchInput {click()}
        ui.runOnIdle {assertEquals(listOf("new-pane:b:horizontal","new-pane:d:vertical","close-pane:a"),calls)}
    }

    @Test fun tappingARevealedPaneDismissesItsActionsBeforeItCanOpen() {
        show()
        val pane=row("Pane nvim")
        pane.swipeForSwitcherActions()
        action("Rename pane").assertIsDisplayed()
        ui.onNodeWithTag("Pane position: d",useUnmergedTree=true).performTouchInput {click()}
        action("Rename pane").assertDoesNotExist()
        ui.runOnIdle {assertTrue(calls.isEmpty())}
        pane.performTouchInput {click()}
        ui.runOnIdle {assertEquals(listOf("pane:d"),calls)}
    }

    @Test fun busyStateDisablesPaneActions() {
        show(enabled=false)
        row("Pane fish").assertIsNotEnabled().swipeForSwitcherActions()
        action("Split right").assertDoesNotExist()
        ui.runOnIdle {assertTrue(calls.isEmpty())}
    }

    @Test fun noPanesToManageCannotAddAnUnanchoredPane() {
        show(empty=true)
        ui.onNodeWithText("No panes yet").assertIsDisplayed()
        action("Split below").assertDoesNotExist()
    }

    @Test fun paneIndicatorCanOpenDirectlyAndTheLayoutOpensItsPane() {
        show(dark=true)
        row("Pane Plan next steps").assertIsSelected()
        row("Pane layout").assertDoesNotExist()
        for(id in listOf("a","b","d")) ui.onNodeWithTag("Pane position: $id",useUnmergedTree=true).assertIsDisplayed()
        capture("panes-dark")
        ui.onNodeWithText("Show map").performClick()
        row("Pane layout").assertIsDisplayed()
        row("Layout pane nvim").performClick()
        ui.onNodeWithText("Hide map").performClick()
        row("Pane layout").assertDoesNotExist()
        row("Back from pane list").performClick()
        ui.runOnIdle {assertEquals(listOf("pane:d","dismiss"),calls)}
    }

    @Test fun unavailableGeometryStillAllowsSplittingTheSwipedPane() {
        show(withoutLayout=true,selectedBlock="stale-pane")
        ui.onNodeWithText("Show map").assertDoesNotExist()
        row("Pane layout").assertDoesNotExist()
        ui.onNodeWithTag("Pane position: a",useUnmergedTree=true).assertDoesNotExist()
        row("Pane fish").swipeForSwitcherActions()
        action("Split below").performClick()
        ui.runOnIdle {assertEquals(listOf("new-pane:a:vertical"),calls)}
    }

    @Test fun removingTheRevealedPaneHidesItsActions() {
        show(selectedBlock="a")
        row("Pane nvim").swipeForSwitcherActions()
        action("Split right").assertIsDisplayed()
        ui.runOnIdle {windows.value=windows.value.map {it.copy(blocks=it.blocks.filterNot {b->b.id=="d"},layout=it.layout.filterNot {p->p.id=="d"})}}
        action("Split right").assertDoesNotExist()
        ui.runOnIdle {assertTrue(calls.isEmpty())}
    }

    @Test fun compactDrawerShowsFivePanesWithTheirPositions() {
        val blocks=windows.value.first().blocks+listOf(BlockItem("e","Build"),BlockItem("f","Logs"))
        windows.value=windows.value.mapIndexed {index,w->if(index==0) w.copy(blocks=blocks,layout=blocks.mapIndexed {i,b->PanePlacement(b.id,i*.2f,0f,.2f,1f)}) else w}
        show()
        row("Pane layout").assertDoesNotExist()
        for(title in listOf("fish","Plan next steps","nvim","Build","Logs")) row("Pane $title").assertIsDisplayed()
        capture("five-panes")
    }
    private fun capture(name: String) {
        ui.waitForIdle()
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync();Thread.sleep(300)
        File(instrumentation.targetContext.cacheDir,"switcher-$name.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
}

internal fun SemanticsNodeInteraction.assertPaneTitleTypography() =
    assertDrawerTypography(13.sp,16.sp,FontWeight.SemiBold)

internal fun SemanticsNodeInteraction.assertDrawerTitleTypography() =
    assertDrawerTypography(14.sp,16.sp,FontWeight.SemiBold)

internal fun SemanticsNodeInteraction.assertPaneDetailTypography() =
    assertDrawerTypography(12.sp,14.sp,FontWeight.Normal)

private fun SemanticsNodeInteraction.assertDrawerTypography(
    size: androidx.compose.ui.unit.TextUnit,lineHeight: androidx.compose.ui.unit.TextUnit,weight: FontWeight,
) {
    val layouts=mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) {get->assertTrue(get(layouts))}
    val style=layouts.single().layoutInput.style
    assertEquals(size,style.fontSize)
    assertEquals(lineHeight,style.lineHeight)
    assertEquals(weight,style.fontWeight)
}

internal fun SemanticsNodeInteraction.swipeForSwitcherActions()=performTouchInput {swipeLeft()}
