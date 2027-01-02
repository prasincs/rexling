package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import dev.chrisbanes.haze.HazeState

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class KeyboardToolbarTest {
    @get:Rule val ui=createComposeRule()
    @Test fun floatingToolbarFadeLeavesPinnedSidebarGapClear() {
        ui.setContent {
            Box(Modifier.size(160.dp,200.dp).testTag("footer").background(Color.Gray)
                .floatingToolbarFade(Color.White,PinnedSidebarGap) { 0 })
        }
        val image=ui.onNodeWithTag("footer").captureToImage().toPixelMap()
        val gap=with(ui.density) { PinnedSidebarGap.roundToPx() }
        for(y in 0 until image.height) assertEquals(Color.Gray,image[gap-1,y])
        assertEquals(Color.White,image[gap,image.height-1])
    }

    @Test fun expandedFloatingPanelCoversContentAndOmitsActiveKeyOutline() {
        var primary=Color.Unspecified
        var surface=Color.Unspecified
        ui.setContent { RexTheme(false,ThemeCatalog.defaults[1]) {
            primary=MaterialTheme.colorScheme.primary
            surface=MaterialTheme.colorScheme.surface
            CompositionLocalProvider(LocalFloatingKeyRow provides true) {
                val dockPixels=with(androidx.compose.ui.platform.LocalDensity.current) { DockActionHeight.roundToPx() }
                Column(Modifier.testTag("footer").background(Color.Magenta).floatingToolbarFade(surface) { dockPixels }) {
                    Spacer(Modifier.height(DockActionHeight))
                    KeyboardBar(true,true,ControlKeyState.OFF,false,false,false,{},{},{},{},{},{},
                        onQuickActions={},onKeyboard=null,quickOpen=true)
                    QuickActionPanel(true,true,true,false,emptyList(),{},{},{},{},{},null,{},{},
                        modifier=Modifier.testTag("panel"))
                }
            }
        }}
        val panel=ui.onNodeWithTag("panel").captureToImage().toPixelMap()
        val footer=ui.onNodeWithTag("footer").captureToImage().toPixelMap()
        val border=with(ui.density) { DockFadeLeadIn.roundToPx() }
        val edge=border+with(ui.density) { (DockActionHeight+FloatingKeyRowHeight-ToolbarKeyVerticalPadding).roundToPx() }
        assertTrue(footer[0,border].green in .67f.. .73f)
        assertTrue(footer[0,0].green < footer[0,edge/2].green)
        assertTrue(footer[0,edge/2].green < surface.green)
        assertEquals(surface,footer[0,edge])
        assertEquals(surface,panel[panel.width/2,0])
        assertEquals(surface,panel[0,panel.height/2])
        val key=ui.onNodeWithContentDescription("Quick actions").captureToImage().toPixelMap()
        assertEquals(primary,key[key.width/2,0])
    }

    @Test fun escapeAndQuickActionsStayAvailableWithoutTheKeyboard() {
        var keyboardVisible by mutableStateOf(false)
        var open by mutableStateOf(false)
        var photos=0
        var menus=0
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            KeyboardBar(true,true,ControlKeyState.OFF,false,false,keyboardVisible,{},{},{},{},{},{},
                onQuickActions={open=true},onKeyboard=null)
            if(open) QuickActionPanel(true,true,true,false,emptyList(),{},{},{photos++},{},{},null,{menus++},{open=false})
        }}
        ui.onNodeWithContentDescription("Quick actions").assertIsDisplayed()
        ui.onNodeWithContentDescription("Escape").assertIsDisplayed()
        ui.runOnIdle {keyboardVisible=true}
        ui.onNodeWithContentDescription("Escape").assertIsDisplayed()
        ui.onNodeWithContentDescription("Quick actions").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Photo").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Photo").assertDoesNotExist()
        ui.runOnIdle {assertEquals(1,photos)}
        ui.onNodeWithContentDescription("Quick actions").performClick()
        ui.onNodeWithText("Release control").assertDoesNotExist()
        ui.onNodeWithContentDescription("Menu").performClick()
        ui.runOnIdle {assertEquals(1,menus)}
    }
    @Test fun quickActionSwitchReflectsFunctionPanelState() {
        var expanded by mutableStateOf(false)
        ui.setContent {MaterialTheme {TerminalActionRows(listOf(
            TerminalDrawerAction("Function keys",ChromeIcon.FUNCTION_KEYS,checked=expanded) {expanded=!expanded}
        ),onRunAction={})}}
        val toggle=ui.onNodeWithText("Function keys")
        toggle.assertIsOff().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        toggle.assertIsOn().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        toggle.assertIsOff()
    }

    @Test fun expressiveQuickActionsUseConnectedShortcuts() {
        var primary=Color.Unspecified
        val calls=mutableListOf<String>()
        ui.setContent {
            RexTheme(true,ThemeCatalog.defaults[0]) {
                primary=MaterialTheme.colorScheme.primary
                QuickActionPanel(true,true,true,false,
                    listOf(TerminalDrawerAction("Split right",ChromeIcon.SPLIT_RIGHT){calls+="split"},
                        TerminalDrawerAction("Split below",ChromeIcon.SPLIT_BELOW){},TerminalDrawerAction("Float",ChromeIcon.FLOAT){},
                        TerminalDrawerAction("Swap",ChromeIcon.SWITCH_SESSIONS){}),
                    {calls+="compose"},{calls+="paste"},{calls+="photo"},{calls+="file"},
                    {calls+="keys"},{calls+="close"},{calls+="menu"},{})
            }
        }
        val compose=ui.onNodeWithText("Compose")
        val photo=ui.onNodeWithContentDescription("Photo")
        val split=ui.onNodeWithContentDescription("Split right")
        val keys=ui.onNodeWithText("F1–F12")
        val top=photo.getUnclippedBoundsInRoot()
        val face=compose.captureToImage().toPixelMap()
        assertEquals(primary,face[face.width/2,1])
        val primaryBounds=compose.getUnclippedBoundsInRoot()
        assertTrue(primaryBounds.right-primaryBounds.left>top.right-top.left)
        assertTrue(top.bottom<split.getUnclippedBoundsInRoot().top)
        assertTrue(split.getUnclippedBoundsInRoot().bottom<keys.getUnclippedBoundsInRoot().top)
        listOf(photo,ui.onNodeWithContentDescription("File"),compose,split,keys,ui.onNodeWithText("Close pane"),
            ui.onNodeWithContentDescription("Menu")).forEach {it.performClick()}
        ui.runOnIdle {assertEquals(listOf("photo","file","compose","split","keys","close","menu"),calls)}
        captureExpressiveScreen("quick-action-group")
    }

    @Test fun widePanelSendsFunctionKeysAndGroupsTabActions() {
        val calls=mutableListOf<String>()
        ui.setContent {
            val px=androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(px/800f)) {
                Box(Modifier.fillMaxSize().navigationBarsPadding(),contentAlignment=androidx.compose.ui.Alignment.BottomCenter) {
                    KeyboardToolbarTheme(true,replacingKeyboard=true) {
                        QuickActionPanel(true,true,true,false,listOf(
                            TerminalDrawerAction("Split right",ChromeIcon.SPLIT_RIGHT){}, TerminalDrawerAction("Split below",ChromeIcon.SPLIT_BELOW){},
                            TerminalDrawerAction("Float",ChromeIcon.FLOAT){},TerminalDrawerAction("Swap",ChromeIcon.SWITCH_SESSIONS){}
                        ),{},{},{},{},{},{},{},{calls+="dismiss"},onTerminalKey={calls+=it},onCloseTab={calls+="close tab"})
                    }
                }
            }
        }
        val keys=(1..12).map {ui.onNodeWithText("F$it").assertIsDisplayed()}
        val first=keys.first().fetchSemanticsNode().boundsInRoot
        val last=keys.last().fetchSemanticsNode().boundsInRoot
        val compose=ui.onNodeWithText("Compose").fetchSemanticsNode().boundsInRoot
        val split=ui.onNodeWithContentDescription("Split right").fetchSemanticsNode().boundsInRoot
        assertEquals(first.top,last.top,1f)
        val navigation=listOf("home","end","pgup","pgdn","ins","del").map {ui.onNodeWithText(it).assertIsDisplayed()}
        val home=navigation.first().fetchSemanticsNode().boundsInRoot
        assertTrue(home.top>=first.bottom && compose.top>=home.bottom && compose.right<=split.left)
        ui.onNodeWithText("F1–F12").assertDoesNotExist()
        captureExpressiveScreen("quick-panel-wide")
        keys.first().performClick()
        keys.last().performClick()
        navigation.forEach {it.performClick()}
        ui.onNodeWithText("Close tab").performClick()
        ui.runOnIdle {assertEquals(listOf("f1","f12","home","end","pageup","pagedown","insert","delete","dismiss","close tab"),calls)}
    }

    @Test fun composeKeepsDraftAndUsesTheToolbarForInsertion() {
        val draft = PromptDraft(PromptPane("server", "session", "pane"))
        var open by mutableStateOf(false)
        var composing by mutableStateOf(false)
        val inserted = mutableListOf<String>()
        ui.setContent {
            RexTheme(false, ThemeCatalog.defaults[0]) {
                Column {
                    Box(Modifier.width(260.dp).height(220.dp).testTag("Pane")) {
                        if (composing) PromptComposer(draft, remember { HazeState() }, null) { composing = false }
                    }
                    KeyboardBar(true, true, ControlKeyState.OFF, false, false, true, {}, {}, {}, {}, {},
                        draft::move, onKeyboard = null, composer = draft.takeIf { composing },
                        enterAction = ToolbarEnterAction.SEND, onEnter = { inserted.add(draft.value.text); composing = false },
                        onQuickActions = { if (composing) composing = false else open = true },
                        onCompose = { composing = true })
                }
                if (open) QuickActionPanel(true,true,true,false,emptyList(),onPaste={},onPhoto={},onFile={},onKeys={},onClosePane=null,onMenu={},
                    onCompose = { composing = true }, onDismiss = { open = false })
            }
        }
        val text = "Review this\n  Indent it."
        ui.onNodeWithContentDescription("Quick actions").performTouchInput {
            swipe(center, center - Offset(0f, 48.dp.toPx()), durationMillis = 100)
        }
        ui.onNodeWithText("Quick actions").assertDoesNotExist()
        ui.onNodeWithText("Insert").assertDoesNotExist()
        ui.onNodeWithContentDescription("Send prompt").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput(text)
        val panel = ui.onNodeWithTag("Prompt composer").fetchSemanticsNode().boundsInRoot
        val pane = ui.onNodeWithTag("Pane").fetchSemanticsNode().boundsInRoot
        val field = ui.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        val plus = ui.onNodeWithContentDescription("Add to prompt").fetchSemanticsNode().boundsInRoot
        val close = ui.onNodeWithContentDescription("Close composer").fetchSemanticsNode().boundsInRoot
        assertTrue(field.bottom <= minOf(plus.top, close.top))
        assertTrue(field.width > panel.width * .8f)
        assertTrue(panel.left >= pane.left && panel.right <= pane.right && panel.bottom <= pane.bottom)
        assertEquals(144f, with(ui.density) { panel.height.toDp().value }, 3f)
        ui.onNodeWithContentDescription("Arrow keys").performTouchInput {
            down(center)
            moveTo(center + Offset(-24.dp.toPx(), 0f))
            up()
        }
        ui.runOnIdle {
            assertEquals(TextRange(text.length - 1), draft.value.selection)
            draft.move("up")
            assertTrue(draft.value.selection.end < text.indexOf('\n') + 1)
            draft.move("down")
            assertEquals(TextRange(text.length - 1), draft.value.selection)
        }
        ui.onNodeWithContentDescription("Save draft").performClick()
        ui.onNodeWithTag("Prompt composer").assertDoesNotExist()
        ui.onNodeWithContentDescription("Quick actions").performClick()
        ui.onNodeWithText("Compose").performClick()
        ui.onNodeWithText(text).assertIsDisplayed()
        ui.onNodeWithContentDescription("Add to prompt").performClick()
        ui.onNodeWithTag("Prompt actions").assertIsDisplayed()
        val actions = ui.onNodeWithTag("Prompt actions").fetchSemanticsNode().boundsInRoot
        assertTrue(actions.left >= plus.right && actions.right <= close.left)
        val buttons = listOf("Collapse prompt actions", "Choose photo", "Attach file", "Paste").map {
            ui.onNodeWithContentDescription(it).getUnclippedBoundsInRoot()
        }
        for (button in buttons) {
            assertTrue(button.right - button.left >= 47.5.dp && button.bottom - button.top >= 47.5.dp)
        }
        for ((left, right) in buttons.zipWithNext()) {
            assertTrue(right.left - left.right >= 7.5.dp)
        }
        val paste = ui.onNodeWithContentDescription("Paste").performScrollTo().assertIsDisplayed()
        assertTrue(paste.fetchSemanticsNode().boundsInRoot.right <= close.left)
        ui.onNodeWithContentDescription("Collapse prompt actions").performClick()
        ui.onNodeWithTag("Prompt actions").assertDoesNotExist()
        ui.runOnIdle { draft.attachment = TestImageProvider.uri }
        ui.onNodeWithContentDescription("Remove attachment").performClick()
        ui.runOnIdle { assertNull(draft.attachment) }
        ui.onNodeWithContentDescription("Close composer").assertIsDisplayed()
        ui.onNodeWithContentDescription("Send prompt").performClick()
        ui.runOnIdle { assertEquals(listOf(text), inserted) }
    }
    @Test fun expressiveComposerAndUploadClearTheFloatingControls() {
        val draft=PromptDraft(PromptPane("host","session","pane"))
        val target=ImageTarget("host","https://fixture","session","pane",1,1,ProgramKind.CODEX,"Fixture")
        var composing by mutableStateOf(true)
        var controlsHeight by mutableStateOf(96.dp)
        ui.setContent {
            CompositionLocalProvider(LocalWorkspaceNoticeObstacles provides remember { mutableStateMapOf<Any,androidx.compose.ui.geometry.Rect>() }) {
                RexTheme(false,ThemeCatalog.defaults[1]) {
                    val haze=remember { HazeState() }
                    Box(Modifier.fillMaxSize().imePadding()) {
                        if(composing) PromptComposer(draft,haze,null) {}
                        else WorkspaceTransferNotices(haze) {
                            ImageUploadOverlay(ImageUploadStatus(target,ImagePhase.UPLOADING,progress=.5f),
                                {},{},Modifier.testTag("Upload"))
                        }
                        Spacer(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).fillMaxWidth().height(controlsHeight)
                            .workspaceNoticeObstacle(FloatingControlsNoticeAnchor).testTag("Controls"))
                    }
                }
            }
        }
        fun assertClear(tag: String) {
            ui.waitForIdle()
            val controls=ui.onNodeWithTag("Controls").getUnclippedBoundsInRoot()
            val panel=ui.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$tag should sit above the controls",panel.bottom <= controls.top-7.dp)
        }
        assertClear("Prompt composer")
        ui.runOnIdle {composing=false}
        assertClear("Upload")
        ui.runOnIdle {controlsHeight=60.dp}
        assertClear("Upload")
    }
    @Test fun complementaryActionReusesTheEnterSlot() {
        var action by mutableStateOf(ToolbarEnterAction.ENTER)
        val sent = mutableListOf<ToolbarEnterAction>()
        ui.setContent { RexTheme(false, ThemeCatalog.defaults[1]) {
            KeyboardBar(true, true, ControlKeyState.OFF, false, false, true, {}, {}, {}, {}, {}, {},
                toolbarKeys = listOf(ToolbarKey.ENTER), enterAction = action, onEnter = { sent += it }, onKeyboard = null)
        } }
        ui.onNodeWithContentDescription("Enter").performClick()
        ui.runOnIdle { action = ToolbarEnterAction.NEWLINE }
        ui.onNodeWithContentDescription("Insert newline").performClick()
        ui.runOnIdle { action = ToolbarEnterAction.SEND }
        ui.onNodeWithContentDescription("Send prompt").performClick()
        ui.runOnIdle {
            assertEquals(listOf(ToolbarEnterAction.ENTER, ToolbarEnterAction.NEWLINE, ToolbarEnterAction.SEND), sent)
        }
    }

    @Test fun dragSortsRemovesAddsAndReplacesAtTheLimit() {
        var saved: List<ToolbarKey>?=null
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {KeyboardToolbarSheet(ToolbarLayout.defaults,{saved=it},{})}}
        capture()
        drag("Toolbar slot 1: Escape","Toolbar slot 3: Alt")
        ui.onNodeWithContentDescription("Toolbar slot 3: Escape").assertExists()
        drag("Toolbar slot 3: Escape","Available toolbar buttons")
        ui.onNodeWithText("Your toolbar · 6/7").assertIsDisplayed()
        ui.onNodeWithContentDescription("Available button: Escape").assertExists()
        drag("Available button: Paste","Toolbar slot 1: Ctrl")
        ui.onNodeWithContentDescription("Toolbar slot 1: Paste").assertExists()
        ui.onNodeWithText("Your toolbar · 7/7").assertIsDisplayed()
        drag("Available button: Backspace","Toolbar slot 7: Enter")
        ui.onNodeWithContentDescription("Toolbar slot 7: Backspace").assertExists()
        ui.onNodeWithContentDescription("Available button: Enter").assertExists()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {
            assertEquals(7,saved!!.size);assertEquals(ToolbarKey.PASTE,saved!!.first());assertEquals(ToolbarKey.BACKSPACE,saved!!.last())
            assertFalse(ToolbarKey.ESCAPE in saved!!);assertFalse(ToolbarKey.ENTER in saved!!)
        }
    }
    @Test fun tappingAndAccessibilityCanEditWithoutDraggingAndCancelKeepsTheOrder() {
        var saved: List<ToolbarKey>?=null
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {KeyboardToolbarSheet(ToolbarLayout.defaults,{saved=it},{})}}
        ui.onNodeWithText("Remove selected").performClick()
        ui.onNodeWithContentDescription("Available button: Paste").performClick()
        val actions=ui.onNodeWithContentDescription("Toolbar slot 7: Paste").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
        ui.runOnIdle {actions.first {it.label=="Move left"}.action()}
        ui.onNodeWithContentDescription("Toolbar slot 6: Paste").assertExists()
        ui.onNodeWithContentDescription("Toolbar slot 1: Ctrl").performTouchInput {down(center);advanceEventTime(700);moveBy(androidx.compose.ui.geometry.Offset(40f,0f));cancel()}
        ui.onNodeWithContentDescription("Toolbar slot 1: Ctrl").assertExists()
        ui.onNodeWithText("Save").performClick()
        ui.runOnIdle {assertEquals(7,saved!!.size);assertEquals(ToolbarKey.PASTE,saved!![5])}
    }
    @Test fun paletteScrollingAndBoundaryFlingsNeverMoveOrDismissTheDrawer() {
        var closed=false
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {KeyboardToolbarSheet(ToolbarLayout.defaults,{}, {closed=true})}}
        val initial=ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top
        val palette=ui.onNodeWithContentDescription("Available toolbar buttons")
        repeat(3) {
            palette.performTouchInput {swipeDown(durationMillis=150)}
            ui.onNodeWithText("Keyboard toolbar").assertIsDisplayed()
            ui.runOnIdle {assertFalse(closed)}
            assertEquals("Palette overscroll must not move its drawer",initial,ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top,1f)
        }
        repeat(4) {palette.performTouchInput {swipeUp(durationMillis=150)}}
        ui.onNodeWithContentDescription("Available button: F12").assertIsDisplayed()
        repeat(5) {palette.performTouchInput {swipeDown(durationMillis=150)}}
        ui.onNodeWithContentDescription("Available button: Paste").assertIsDisplayed()
        ui.runOnIdle {assertFalse(closed)}
        assertEquals(initial,ui.onNodeWithText("Keyboard toolbar").fetchSemanticsNode().boundsInRoot.top,1f)
        ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()
        ui.runOnIdle {assertTrue(closed)}
    }
    @Test fun fixedPanelOnlyDismissesFromTheHandleOrCloseButton() {
        var dismissals=0
        var open by mutableStateOf(true)
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            if(open) KeyboardToolbarSheet(ToolbarLayout.defaults,{}, {dismissals++;open=false})
        }}
        ui.onNodeWithText("Your toolbar · 7/7").performClick()
        ui.runOnIdle {assertEquals(0,dismissals)}
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        ui.runOnIdle {assertEquals(0,dismissals)}
        ui.onNodeWithText("Keyboard toolbar").performTouchInput {click(androidx.compose.ui.geometry.Offset(center.x,-100f))}
        ui.runOnIdle {assertEquals(0,dismissals)}
        val pull=with(ui.density) {88.dp.toPx()}
        ui.onNodeWithContentDescription("Drawer handle").performTouchInput {
            swipe(center,center+androidx.compose.ui.geometry.Offset(0f,pull))
        }
        ui.runOnIdle {assertEquals(1,dismissals);open=true}
        ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()
        ui.runOnIdle {assertEquals(2,dismissals)}
    }
    private fun drag(source: String,target: String) {
        val from=ui.onNodeWithContentDescription(source).fetchSemanticsNode().boundsInRoot
        val to=ui.onNodeWithContentDescription(target).fetchSemanticsNode().boundsInRoot
        ui.onNodeWithContentDescription(source).performTouchInput {
            down(center);advanceEventTime(700)
            moveTo(to.center-from.topLeft,delayMillis=300)
            up()
        }
        ui.waitForIdle()
    }
    private fun capture() {
        ui.waitForIdle();Thread.sleep(300)
        val instrumentation=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        java.io.File(instrumentation.targetContext.cacheDir,"keyboard-toolbar-editor.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun customKeysDispatchAndKeyboardStaysAvailableWithNoSlots() {
        val layout=mutableStateOf(listOf(ToolbarKey.PASTE,ToolbarKey.ENTER,ToolbarKey.CTRL_C))
        val sent=mutableListOf<String>();var pasted=0;var keyboard=0
        ui.setContent {RexTheme(false,ThemeCatalog.defaults[1]) {
            KeyboardBar(true,true,ControlKeyState.OFF,false,false,true,{},{},{},{},{},{sent+=it},onControlShortcut={sent+="ctrl-$it"},onPaste={pasted++},toolbarKeys=layout.value,onKeyboard={keyboard++})
        }}
        ui.onNodeWithContentDescription("Paste").performClick()
        ui.onNodeWithContentDescription("Enter").performClick()
        ui.onNodeWithContentDescription("Ctrl+C").performClick()
        ui.runOnIdle {assertEquals(1,pasted);assertEquals(listOf("enter","ctrl-c"),sent);layout.value=emptyList()}
        ui.onNodeWithContentDescription("Hide keyboard").performClick()
        ui.onNodeWithContentDescription("Show extra keys").performClick()
        ui.onNodeWithContentDescription("Function key F1").assertIsDisplayed()
        ui.runOnIdle {assertEquals(1,keyboard)}
    }
}
