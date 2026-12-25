package dev.shulhi.rex

import android.os.SystemClock
import android.view.MotionEvent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyant.backdrop.backdrops.layerBackdrop
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NeovimCarouselTest {
    @get:Rule val ui=createComposeRule()
    private val shortcuts=listOf(
        NeovimShortcut("Save",":w","Files"),
        NeovimShortcut("Edit",":e","Files"),
        NeovimShortcut("Quit",":q!","Files"),
        NeovimShortcut("Next",":bn","Buffers"),
        NeovimShortcut("Previous",":bp","Buffers"),
    )
    private val sent=mutableListOf<Pair<String,String>>()
    private var ticks=0
    private val button get()=ui.onNodeWithContentDescription("Neovim shortcuts")
    private val strip get()=ui.onNodeWithContentDescription("Shortcut carousel")

    @Test fun darkThemeAccentColorsTheLauncherSelectionAndCurrentSet() {
        val accent=Color(0xFFF4AC64)
        show(colors=darkColorScheme(primary=accent,onPrimary=Color(0xFF422300)))
        button.performTouchInput {click()}
        fun sample(node: SemanticsNodeInteraction,x: Float): Color {
            val pixels=node.captureToImage().toPixelMap()
            return pixels[(pixels.width*x).toInt(),pixels.height/2]
        }
        val indicator=ui.onNodeWithContentDescription("Set 1 of 2",useUnmergedTree=true)
        for(pixel in listOf(sample(button,.18f),sample(selected("Save"),.22f),sample(indicator,.35f))) {
            assertEquals(accent.red,pixel.red,.10f)
            assertEquals(accent.green,pixel.green,.10f)
            assertEquals(accent.blue,pixel.blue,.10f)
        }
    }

    @Test fun tapOpenFlickChangeSetAndTapRun() {
        show()
        button.performTouchInput {click()}
        selected("Save").assertIsDisplayed()
        flick(-1,100)
        selected("Next").assertIsDisplayed()
        flick(1,100)
        selected("Save").assertIsDisplayed()
        ui.onNodeWithText("Files").performTouchInput {click()}
        selected("Next").performTouchInput {click()}
        strip.assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("Next" to "pane"),sent)}
        button.performTouchInput {click()}
        selected("Save").assertIsDisplayed()
    }

    @Test fun quickFlicksFromTheLabelTravelAcrossThePanelButSlowSwipesKeepTheCurrentSet() {
        show()
        button.performTouchInput {click()}
        val unit=button.fetchSemanticsNode().boundsInRoot.width/52f
        strip.performTouchInput {swipe(center,center+Offset(-28f*unit,-42f*unit),420)}
        ui.onNodeWithText("Files").assertIsDisplayed()
        strip.performTouchInput {swipe(center,center+Offset(0f,-108f*unit),490)}
        ui.onNodeWithText("Files").assertIsDisplayed()
        ui.onNodeWithText("Files").performTouchInput {
            down(center)
            moveTo(center+Offset(3f*unit,1f*unit),16)
            moveTo(center+Offset(9f*unit,104f*unit),156)
            up()
        }
        selected("Next").assertIsDisplayed()
        ui.runOnIdle {assertTrue(sent.isEmpty())}
    }

    @Test fun groupChangeSlidesTheIncomingCardBeforeItSettles() {
        show(withBackdrop=true)
        button.performTouchInput {click()}
        val baseline=selected("Save").fetchSemanticsNode().boundsInRoot.center.y
        val frame=strip.fetchSemanticsNode().boundsInRoot
        val captureFrames=InstrumentationRegistry.getArguments().getString("carouselVisuals")=="true"
        ui.mainClock.autoAdvance=false
        ui.onNodeWithText("Files").performSemanticsAction(SemanticsActions.OnClick) {it()}
        ui.mainClock.advanceTimeBy(80)
        val inMotion=selected("Next").fetchSemanticsNode().boundsInRoot.center.y
        assertEquals(frame,strip.fetchSemanticsNode().boundsInRoot)
        for(time in listOf(208,240,272,304)) {
            ui.mainClock.advanceTimeBy(if(time==208) 128 else 32)
            if(captureFrames) capture("neovim-carousel-flick-$time.png")
        }
        val settled=selected("Next").fetchSemanticsNode().boundsInRoot.center.y
        assertTrue("The commands should still be sliding mid-transition",inMotion>settled+3f)
        assertEquals(baseline,settled,1f)
    }

    @Test fun inactiveShortcutLabelsAndKeysFitEvenWithLargerSystemText() {
        show(fontScale=1.5f,withBackdrop=true)
        button.performTouchInput {click()}
        for(text in listOf("Edit",":e","Quit",":q!")) {
            val matches=ui.onAllNodesWithText(text,useUnmergedTree=true)
            val visible=(0 until matches.fetchSemanticsNodes().size).map {matches[it]}.filter {it.isDisplayed()}
            assertTrue("$text should be visible",visible.isNotEmpty())
            for(node in visible) {
                val layouts=mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {it(layouts)}
                assertFalse("$text should fit the card height",layouts.single().didOverflowHeight)
            }
        }
        capture("neovim-carousel-refined.png")
    }

    @Test fun heldDragTicksAndReleasingBackOnTheButtonCancels() {
        show()
        val bounds=button.fetchSemanticsNode().boundsInWindow
        val origin=bounds.center
        val left=origin-Offset(bounds.width*1.8f,0f)
        fun startGesture(): Long {
            val down=SystemClock.uptimeMillis()
            pointer(down,MotionEvent.ACTION_DOWN,origin)
            ui.waitUntil(3000) {strip.isDisplayed()}
            return down
        }
        val first=startGesture()
        pointer(first,MotionEvent.ACTION_MOVE,left)
        selected("Edit").assertIsDisplayed()
        pointer(first,MotionEvent.ACTION_MOVE,origin)
        pointer(first,MotionEvent.ACTION_UP,origin)
        strip.assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(2,ticks)}

        val second=startGesture()
        selected("Save").assertIsDisplayed()
        pointer(second,MotionEvent.ACTION_MOVE,left)
        pointer(second,MotionEvent.ACTION_UP,left)
        strip.assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("Edit" to "pane"),sent)}
    }

    @Test fun heldFlickChangesSetAfterHorizontalSteering() {
        show()
        val bounds=button.fetchSemanticsNode().boundsInWindow
        val left=bounds.center-Offset(bounds.width*1.8f,0f)
        val above=left-Offset(0f,bounds.height*1.9f)
        val down=SystemClock.uptimeMillis()
        pointer(down,MotionEvent.ACTION_DOWN,bounds.center)
        ui.waitUntil(3000) {strip.isDisplayed()}
        pointer(down,MotionEvent.ACTION_MOVE,left)
        selected("Edit").assertIsDisplayed()
        SystemClock.sleep(90)
        pointer(down,MotionEvent.ACTION_MOVE,above)
        ui.mainClock.advanceTimeBy(120)
        ui.waitUntil(3000) {selected("Next").isDisplayed()}
        pointer(down,MotionEvent.ACTION_UP,above)
        ui.runOnIdle {assertEquals(listOf("Next" to "pane"),sent)}
    }

    @Test fun idleDragMovesTheButtonToTheOtherEdgeWithoutSending() {
        show()
        val right=button.fetchSemanticsNode().boundsInRoot
        button.performTouchInput {swipe(center,center-Offset(width*3.8f,height.toFloat()),280)}
        val left=button.fetchSemanticsNode().boundsInRoot
        assertTrue(left.left<right.left-right.width*3f)
        strip.assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty())}
    }

    @Test fun horizontalScrollingWrapsAndOutsideTapClosesWithoutSending() {
        show()
        button.performTouchInput {click()}
        val step=strip.fetchSemanticsNode().boundsInRoot.width*.35f
        fun stepBy(delta: Float) {
            strip.performTouchInput {
                down(center)
                moveTo(center+Offset(delta,0f),150)
                advanceEventTime(180)
                up()
            }
        }
        stepBy(step)
        selected("Quit").assertIsDisplayed()
        stepBy(-step)
        selected("Save").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close Neovim shortcuts").performTouchInput {click(Offset(center.x,20f))}
        strip.assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty())}
    }

    private fun show(fontScale: Float=1f,withBackdrop: Boolean=false,colors: ColorScheme=lightColorScheme()) {
        val position=mutableStateOf(Offset(1f,.65f))
        val feedback=object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {ticks++}
        }
        ui.setContent {
            MaterialTheme(colorScheme=colors) {
                val density=LocalDensity.current
                CompositionLocalProvider(LocalHapticFeedback provides feedback,LocalDensity provides Density(density.density,fontScale)) {
                    val backdrop=rememberPaneControlBackdrop(withBackdrop,colors.surface)
                    CompositionLocalProvider(LocalWorkspaceLiquidBackdrop provides backdrop) {
                        Box(Modifier.size(360.dp,440.dp).testTag("Carousel terminal")) {
                            if(backdrop!=null) Column(Modifier.fillMaxSize().layerBackdrop(backdrop)
                                .background(MaterialTheme.colorScheme.surface).padding(14.dp)) {
                                repeat(16) {row->
                                    Text("${row+1}   set number relativenumber",fontFamily=MonoUi,
                                        fontSize=11.sp,lineHeight=17.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            NeovimShortcutButton(shortcuts,"pane",true,{item,target->sent.add(item.label to target)},{},
                                position=position.value,onPosition={position.value=it},layout=NeovimShortcutLayout.CAROUSEL)
                        }
                    }
                }
            }
        }
    }

    private fun selected(label: String)=ui.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Selected,true))

    private fun capture(name: String) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        File(context.cacheDir,name).outputStream().use {
            ui.onNodeWithTag("Carousel terminal").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }

    private fun flick(direction: Int,duration: Long) {
        val unit=button.fetchSemanticsNode().boundsInRoot.width/52f
        strip.performTouchInput {swipe(center,center+Offset(0f,direction*36f*unit),duration)}
    }

    private fun pointer(down: Long,action: Int,at: Offset) {
        val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,at.x,at.y,0)
        InstrumentationRegistry.getInstrumentation().sendPointerSync(event)
        event.recycle()
        ui.waitForIdle()
    }
}
