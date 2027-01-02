package dev.shulhi.rex

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import java.io.File
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ControlShortcutsTest {
    @get:Rule val ui=createComposeRule()
    private var toggles=0;private val sent=mutableListOf<String>()

    @Test @SdkSuppress(minSdkVersion=33)
    fun keyboardPopupKeepsItsFrostAndSamplesTheTerminalAcrossWindowPositions() {
        val position=mutableStateOf(Alignment.TopCenter)
        val overlayLevel=mutableIntStateOf(0)
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                val haze=remember {dev.chrisbanes.haze.HazeState()}
                val backdrop=rememberKeyboardPopupBackdrop(haze)
                CompositionLocalProvider(LocalKeyboardPopupBackdrop provides backdrop,
                    LocalOverlayGlassLevel provides overlayLevel.intValue) {
                    Box(Modifier.size(240.dp,360.dp).padding(top=40.dp)) {
                        Canvas(Modifier.matchParentSize()
                            .then(if(backdrop.visiblePanels>0) backdrop.source() else Modifier)) {
                            drawRect(Color.Red,size=Size(size.width,size.height/2f))
                            drawRect(Color.Blue,topLeft=Offset(0f,size.height/2f),size=Size(size.width,size.height/2f))
                        }
                        Popup(alignment=position.value,properties=PopupProperties(focusable=false)) {
                            KeyboardPopupPanel(Modifier.size(120.dp,60.dp).testTag("Backdrop popup")) {}
                        }
                    }
                }
            }
        }
        fun sample(): Color {
            val pixels=ui.onNodeWithTag("Backdrop popup").captureToImage().toPixelMap()
            return pixels[pixels.width/2,pixels.height/2]
        }
        val high=sample()
        assertTrue("The frosted popup should pick up red above the terminal midpoint: $high",high.red>high.blue+.12f)
        ui.runOnIdle {overlayLevel.intValue=100}
        assertEquals(high,sample())
        ui.runOnIdle {position.value=Alignment.BottomCenter}
        val low=sample()
        assertTrue("The frosted popup should pick up blue below the terminal midpoint: $low",low.blue>low.red+.12f)
    }

    private fun fixture(enabled: Boolean=true,alignment: Alignment=Alignment.BottomCenter) {
        ui.setContent {var control by remember {mutableStateOf(ControlKeyState.OFF)}
            MaterialTheme {Box(Modifier.size(320.dp,320.dp).padding(top=40.dp)) {
                ControlDockKey(enabled,control,true,Modifier.align(alignment).size(36.dp),
                    {toggles++;control=it},{sent+=it})
            }}
        }
    }
    private fun bounds(description: String): Rect {
        val automation=InstrumentationRegistry.getInstrumentation().uiAutomation
        val info=automation.serviceInfo;info.flags=info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;automation.serviceInfo=info
        fun find(node: AccessibilityNodeInfo?): Rect? {
            if(node==null) return null
            if(node.contentDescription?.toString()==description) {
                val rect=Rect();node.getBoundsInScreen(rect);if(!rect.isEmpty) return rect
            }
            for(i in 0 until node.childCount) find(node.getChild(i))?.let {return it}
            return null
        }
        val deadline=SystemClock.uptimeMillis()+4000
        while(SystemClock.uptimeMillis()<deadline) {
            for(window in automation.windows) find(window.root)?.let {return it}
            // A native popup may still need a frame to publish its accessibility tree.
            if(!ui.mainClock.autoAdvance) {ui.mainClock.advanceTimeByFrame();ui.waitForIdle()}
            SystemClock.sleep(20)
        }
        error("No visible shortcut node: $description")
    }
    private fun touch(action: Int,x: Float,y: Float,down: Long) {
        val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        InstrumentationRegistry.getInstrumentation().sendPointerSync(event);event.recycle()
    }
    @Test fun singleTapIsConsumedAndDoubleTapLocksUntilTappedAgain() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as android.app.Application
        val scope=CoroutineScope(Dispatchers.Main)
        lateinit var client: RexConnection
        ui.runOnUiThread {
            client=RexConnection(app,scope,"")
            // Keep the synthetic pane under control without opening a remote connection.
            scope.cancel()
            (client.state as MutableStateFlow<AppState>).value=AppState(controlled=true,selectedBlock="test")
        }
        try {
            ui.setContent {MaterialTheme {
                ControlDockKey(true,client.controlState,true,Modifier.size(44.dp),
                    client::changeControl,{client.controlShortcut(it)})
            }}
            val control=ui.onNodeWithContentDescription("Control")
            control.performTouchInput {click()}.assertIsSelected()
            ui.runOnIdle {
                assertEquals(ControlKeyState.NEXT,client.controlState)
                client.type("c")
                assertFalse(client.controlModifier)
            }
            control.assertIsNotSelected().performTouchInput {doubleClick()}
            control.assertIsSelected().assert(SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.StateDescription,"Locked"))
            ui.runOnIdle {
                client.type("c")
                assertEquals(ControlKeyState.LOCKED,client.controlState)
                client.toggleAlt()
                client.toggleShift()
                client.keyForTarget("right",client.keyTarget())
                assertTrue(client.controlModifier)
                assertFalse(client.altModifier)
                assertFalse(client.shiftModifier)
                client.controlShortcut("j")
                assertEquals(ControlKeyState.LOCKED,client.controlState)
            }
            control.assertIsSelected().performTouchInput {click()}
            control.assertIsNotSelected()
            ui.runOnIdle {assertFalse(client.controlModifier)}
        } finally {ui.runOnUiThread {client.close()}}
    }

    @Test fun tapStillTogglesCtrlWithoutOpeningThePopup() {
        fixture();ui.onNodeWithContentDescription("Control").performTouchInput {click()}
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(1,toggles);assertTrue(sent.isEmpty())}
    }
    @Test fun holdSlideAndReleaseSendsExactlyOneShortcut() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        val target=bounds("Control W")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control W").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("w"),sent);assertEquals(0,toggles)}
    }
    @Test fun holdSlideAndReleaseCanReachTheNewControlJCell() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        val target=bounds("Control J")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control J").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("j"),sent);assertEquals(0,toggles)}
    }
    @Test fun popupBelowAnEdgeTriggerStillSelectsTheCorrectRow() {
        fixture(alignment=Alignment.TopStart)
        val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        assertTrue(bounds("Control shortcuts").top>start.bottom)
        capture("below-edge")
        val target=bounds("Control W")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control W").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {assertEquals(listOf("w"),sent);assertEquals(0,toggles)}
    }
    private fun capture(name: String) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        File(context.cacheDir,"control-bubble-$name.png").outputStream().use {
            ui.onNodeWithContentDescription("Control shortcuts").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun releasingOutsideThePopupCancelsWithoutTogglingOrTyping() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        touch(MotionEvent.ACTION_UP,start.exactCenterX(),start.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(0,toggles)}
    }
    @Test fun holdSlideAndReleaseSendsControlRightBracketExactlyOnce() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        val target=bounds("Control ]")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control ]").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("]"),sent);assertEquals(29,TerminalInput.modified(sent.single(),true,false).single().code);assertEquals(0,toggles)}
    }
    @Test fun releasingInAnEmptyGridCellDoesNotSendAShortcut() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        val last=bounds("Control ]")
        val density=InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val x=last.exactCenterX()+last.width()+4*density
        touch(MotionEvent.ACTION_MOVE,x,last.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        touch(MotionEvent.ACTION_UP,x,last.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(0,toggles)}
    }
    @Test fun readOnlyCtrlCannotOpenOrSendShortcuts() {
        fixture(enabled=false);ui.onNodeWithContentDescription("Control").assertIsNotEnabled().performTouchInput {longClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(0,toggles)}
    }
    @Test fun holdingLockedControlStillOpensShortcutsAndPreservesTheLock() {
        fixture()
        val control=ui.onNodeWithContentDescription("Control")
        control.performTouchInput {doubleClick()}.assertIsSelected()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        control.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        ui.onNodeWithContentDescription("Control J").performClick()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        control.assertIsSelected()
        ui.runOnIdle {assertEquals(listOf("j"),sent)}
        control.performTouchInput {click()}.assertIsNotSelected()
    }

    private fun nativeTapControl() {
        val start=bounds("Control");val down=SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        SystemClock.sleep(35)
        touch(MotionEvent.ACTION_UP,start.exactCenterX(),start.exactCenterY(),down)
        ui.waitForIdle()
    }
    @Test fun nativeTriggerTapClosesPopupWithoutSelectingCtrl() {
        fixture()
        val control=ui.onNodeWithContentDescription("Control")
        control.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        nativeTapControl()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        control.assertIsNotSelected()
        nativeTapControl()
        control.assertIsSelected()
    }

    @Test fun nativeOutsideDismissalDoesNotConsumeTheNextCtrlTap() {
        fixture()
        ui.onNodeWithContentDescription("Control").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnLongClick)
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        val start=bounds("Control");val down=SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN,1f,start.exactCenterY(),down)
        SystemClock.sleep(35)
        touch(MotionEvent.ACTION_UP,1f,start.exactCenterY(),down)
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.onNodeWithContentDescription("Control").assertIsNotSelected()
        nativeTapControl()
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.runOnIdle {assertEquals(1,toggles);assertTrue(sent.isEmpty())}
    }

}
