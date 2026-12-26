package dev.shulhi.rex

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TerminalInteractionTest {
    @Test fun verticalHistoryDragDoesNotSwitchPaneOrType() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        var lines=0;var paneDrag=false;var typed=false
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext).apply {
                screen=TerminalScreen(20,10,null,null,-1,0,emptyList(),TerminalScroll(100,90,10))
                onScroll={lines+=it};onPaneDrag={_,active->if(active) paneDrag=true};onInput={typed=true}
            }
            fun event(action: Int,x: Float,y: Float,time: Long) {
                val e=MotionEvent.obtain(0,time,action,x,y,0);view.onTouchEvent(e);e.recycle()
            }
            event(MotionEvent.ACTION_DOWN,50f,50f,0)
            event(MotionEvent.ACTION_MOVE,50f,250f,100)
            event(MotionEvent.ACTION_UP,50f,250f,200)
        }
        assertTrue(lines<0);assertFalse(paneDrag);assertFalse(typed)
    }
    @Test fun fullScreenAppDragRoutesWheelWithoutActivationOrTyping() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        var wheels=0;var activated=false;var typed=false;var local=0
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext).apply {
                screen=TerminalScreen(80,24,null,null,-1,0,emptyList(),TerminalScroll(24,0,24),inputFlags=3)
                onWheel={lines,_,_,_,_->wheels+=lines};onActivate={activated=true};onInput={typed=true};onScroll={local+=it}
            }
            fun event(action: Int,y: Float,time: Long) {val e=MotionEvent.obtain(0,time,action,50f,y,0);view.onTouchEvent(e);e.recycle()}
            event(MotionEvent.ACTION_DOWN,50f,0);event(MotionEvent.ACTION_MOVE,250f,100);event(MotionEvent.ACTION_UP,250f,200)
        }
        assertTrue(wheels<0);assertEquals(0,local);assertFalse(activated);assertFalse(typed)
    }
    @Test fun horizontalDragRoutesOnlyLiveMouseApplicationsWithHorizontalScroll() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val frame = TerminalScreen(80, 24, null, null, -1, 0, emptyList(), inputFlags = 3)
            val view = TerminalView(instrumentation.targetContext).apply { screen = frame }
            val steps = mutableListOf<Int>()
            var paneSwipes = 0
            view.onHorizontalWheel = { lines, _, _, _, _ -> steps += lines }
            view.onPaneDragEnd = { _, _ -> paneSwipes++ }
            fun drag(from: Float, to: Float, y: Float = 100f) {
                listOf(MotionEvent.ACTION_DOWN to from, MotionEvent.ACTION_MOVE to to, MotionEvent.ACTION_UP to to)
                    .forEachIndexed { index, (action, x) ->
                        val event = MotionEvent.obtain(0, index * 100L, action, x, y, 0)
                        view.onTouchEvent(event)
                        event.recycle()
                    }
            }

            drag(350f, 50f)
            drag(50f, 350f)
            assertEquals(2, steps.size)
            assertTrue(steps[0] > 0)
            assertTrue(steps[1] < 0)
            assertEquals(0, paneSwipes)

            view.screen = frame.copy(inputFlags = 0)
            drag(350f, 50f)
            assertEquals(1, paneSwipes)
            assertEquals(2, steps.size)

            view.screen = frame
            view.layout(0,0,480,360)
            view.setTerminalPaddingDp(12,8,8)
            view.reservePaneSwipeEdges=true
            drag(350f,50f,y=2f)
            drag(50f,350f,y=358f)
            drag(2f,350f,y=120f)
            assertEquals(4,paneSwipes)
            assertEquals(2,steps.size)

            drag(350f,50f,y=120f)
            assertEquals(4,paneSwipes)
            assertEquals(3,steps.size)

            view.onHorizontalWheel = null
            drag(350f, 50f)
            assertEquals(5,paneSwipes)
            assertEquals(3,steps.size)
        }
    }

    @Test fun selectionDragAtLiveBottomRoutesWheelEvenWithTerminalHistory() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            var wheels=0;var local=0
            val view=TerminalView(instrumentation.targetContext).apply {
                screen=TerminalScreen(20,10,null,null,-1,0,emptyList(),TerminalScroll(100,90,10),inputFlags=1)
                onWheel={lines,_,_,_,_->wheels+=lines};onScroll={local+=it}
            }
            view.layout(0,0,400,400)
            assertTrue(view.performLongClick())
            fun event(action: Int,y: Float,time: Long) {
                val e=MotionEvent.obtain(0,time,action,300f,y,0);view.onTouchEvent(e);e.recycle()
            }
            event(MotionEvent.ACTION_DOWN,100f,0)
            event(MotionEvent.ACTION_MOVE,250f,100)
            event(MotionEvent.ACTION_UP,250f,200)
            assertTrue(wheels<0)
            assertEquals(0,local)
            assertNotNull(view.selectedText)
        }
    }
    @Test fun onlyATapRequestsActivation() {
        val instrumentation=InstrumentationRegistry.getInstrumentation();var activations=0;var panes=0
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext).apply {onActivate={activations++};onPaneDragEnd={_,_->panes++}}
            fun event(action: Int,x: Float,time: Long) {val e=MotionEvent.obtain(0,time,action,x,50f,0);view.onTouchEvent(e);e.recycle()}
            event(MotionEvent.ACTION_DOWN,50f,0);event(MotionEvent.ACTION_UP,50f,20)
            event(MotionEvent.ACTION_DOWN,50f,100);event(MotionEvent.ACTION_MOVE,350f,200);event(MotionEvent.ACTION_UP,350f,300)
        }
        assertEquals(1,activations);assertEquals(1,panes)
    }
    @Test fun selectingTextDoesNotAcquireControlAndKeepsItsOriginalFrame() {
        val instrumentation=InstrumentationRegistry.getInstrumentation();var activations=0
        instrumentation.runOnMainSync {
            val frame=TerminalScreen(4,1,null,null,-1,0,listOf(TerminalCell(0,0,"h",-1,0,0,1),TerminalCell(1,0,"i",-1,0,0,1)))
            val view=TerminalView(instrumentation.targetContext).apply {screen=frame;onActivate={activations++}}
            view.layout(0,0,400,200)
            assertTrue(view.performLongClick());assertEquals("hi",view.selectedText)
            view.screen=frame.copy(cells=listOf(TerminalCell(0,0,"x",-1,0,0,1)),lines=listOf(listOf(TerminalCell(0,0,"x",-1,0,0,1))))
            assertEquals("hi",view.selectedText);assertEquals(0,activations)
            view.interactive=false;assertNull(view.selectedText)
        }
    }
    @Test fun selectionScrollsPastViewportAndKeepsOffscreenText() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        fun scrolledFrame(offset: Long): TerminalScreen {
            val lines=List(5) {r->
                "row-${offset+r}".mapIndexed {x,c->TerminalCell(x,r,c.toString(),-1,0,0,1)}
            }
            return TerminalScreen(20,5,null,null,-1,0,lines.flatten(),TerminalScroll(30,offset,5),lines)
        }
        var currentOffset=10L
        val scrolled=CountDownLatch(1)
        lateinit var view: TerminalView
        ActivityScenario.launch(MainActivity::class.java).use {scenario->
            scenario.onActivity {activity->
                view=TerminalView(activity).apply {
                    setTerminalPaddingDp(0,0,0)
                    screen=scrolledFrame(currentOffset)
                    onScroll={delta->
                        currentOffset=(currentOffset+delta).coerceIn(0L,25L)
                        screen=scrolledFrame(currentOffset)
                        if(currentOffset>=13L) scrolled.countDown()
                    }
                }
                // postOnAnimation requires a view attached to a window.
                activity.setContentView(FrameLayout(activity).apply {
                    addView(view,FrameLayout.LayoutParams(400,200))
                })
            }
            instrumentation.waitForIdleSync()
            fun event(action: Int,x: Float,y: Float) {
                val now=android.os.SystemClock.uptimeMillis()
                val e=MotionEvent.obtain(now,now,action,x,y,0)
                view.onTouchEvent(e);e.recycle()
            }
            scenario.onActivity {
                event(MotionEvent.ACTION_DOWN,10f,5f)
                assertTrue(view.performLongClick())
                assertEquals("row-10",view.selectedText)
                event(MotionEvent.ACTION_MOVE,120f,240f)
            }
            assertTrue("Expected selection drag to scroll into history",scrolled.await(2,TimeUnit.SECONDS))
            scenario.onActivity {
                event(MotionEvent.ACTION_UP,120f,240f)
                val selected=view.selectedText.orEmpty()
                assertTrue("Selected text should keep original offscreen row: $selected",selected.startsWith("row-10"))
                assertTrue("Selected text should include scrolled-in row: $selected",selected.contains("row-$currentOffset"))
                event(MotionEvent.ACTION_DOWN,390f,100f)
                event(MotionEvent.ACTION_UP,390f,100f)
                assertNull(view.selectedText)
            }
        }
    }
    @Test fun packagedAdaptiveLauncherIconInflatesAndDraws() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("Rexling",context.applicationInfo.loadLabel(context.packageManager).toString())
        val icon=context.applicationInfo.loadIcon(context.packageManager)
        assertTrue(icon is AdaptiveIconDrawable)
        val bitmap=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        icon.setBounds(0,0,192,192);icon.draw(Canvas(bitmap))
        var colored=0
        for(y in 0 until 192) for(x in 0 until 192) {
            val pixel=bitmap.getPixel(x,y)
            if(android.graphics.Color.alpha(pixel)>200 && android.graphics.Color.blue(pixel)>android.graphics.Color.red(pixel)+30) colored++
        }
        assertTrue("Dinosaur artwork missing from launcher icon",colored>1000)
        File(context.cacheDir,"rexlet-launcher-preview.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun launcherPortraitReachesTheBottomOfTheMaskWithoutAWhiteGap() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val icon=context.applicationInfo.loadIcon(context.packageManager) as AdaptiveIconDrawable
        val size=384;icon.setBounds(0,0,size,size)
        val foreground=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(foreground);val bounds=icon.foreground.bounds
        canvas.translate((size-bounds.width())/2f-bounds.left,(size-bounds.height())/2f-bounds.top)
        icon.foreground.draw(canvas)
        val mask=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
        Canvas(mask).drawPath(icon.iconMask,android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {color=android.graphics.Color.WHITE})
        var checked=0;var gaps=0
        for(y in size-8 until size-2) for(x in size/2-12..size/2+12) {
            if(android.graphics.Color.alpha(mask.getPixel(x,y))>250) {
                checked++
                if(android.graphics.Color.alpha(foreground.getPixel(x,y))<200) gaps++
            }
        }
        val rendered=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);icon.draw(Canvas(rendered))
        File(context.cacheDir,"rexlink-portrait-launcher.png").outputStream().use {rendered.compress(Bitmap.CompressFormat.PNG,100,it)}
        assertTrue("No bottom mask pixels checked",checked>100)
        assertEquals("White gap below dinosaur: $gaps of $checked bottom pixels",0,gaps)
    }

}
