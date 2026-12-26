package dev.shulhi.rex

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Renders the workspace from fixed sample frames, with no Rex server, and saves PNGs for CI to
 * compare against `rexling-android/screenshots/baseline/`. Sizes follow a Pixel Fold: the cover
 * display (portrait) and the unfolded inner display (landscape).
 *
 * Output: `<app external files>/screenshots/<name>.png`, pulled by `.github/workflows/screenshots.yml`.
 */
@RunWith(AndroidJUnit4::class)
class WorkspaceScreenshotTest {
    @get:Rule val ui=createComposeRule()

    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private val out: File get()=File(instrumentation.targetContext.getExternalFilesDir(null),"screenshots").apply {mkdirs()}

    private fun save(name: String) {
        ui.waitForIdle()
        val bitmap=ui.onNodeWithTag("Screenshot").captureToImage().asAndroidBitmap()
        File(out,"$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
    }

    // ---- Sample terminal content: plain text with a few colored spans, no real hosts or data. ----

    private data class Span(val text: String,val color: Int=-1,val bold: Boolean=false)
    private fun line(vararg spans: Span)=spans.toList()
    private fun t(text: String)=Span(text)

    private fun frame(columns: Int,rows: Int,dark: Boolean,content: List<List<Span>>,cursor: Pair<Int,Int>?=null): TerminalScreen {
        val fg=if(dark) 0xffe6e6e6.toInt() else 0xff1f2328.toInt()
        val bg=if(dark) 0xff0e1116.toInt() else 0xffffffff.toInt()
        val cells=ArrayList<TerminalCell>(columns*rows)
        for(y in 0 until rows) {
            val chars=ArrayList<Pair<Char,Span>>()
            content.getOrNull(y)?.forEach {span->span.text.forEach {chars+=it to span}}
            for(x in 0 until columns) {
                val (c,span)=chars.getOrNull(x) ?: (' ' to Span(""))
                // Cells carry explicit ARGB colors: -1 is white, not "default".
                cells+=TerminalCell(x,y,if(c==' ') "" else c.toString(),if(span.color==-1) fg else span.color,bg,if(span.bold) 1 else 0,1)
            }
        }
        return TerminalScreen(columns,rows,cursor?.first,cursor?.second,fg,bg,cells)
    }

    private val green=0xff2da44e.toInt();private val blue=0xff4c8dff.toInt()
    private val amber=0xffd29922.toInt();private val muted=0xff8b949e.toInt();private val red=0xffcf222e.toInt()

    private fun prompt(dir: String,command: String)=line(Span("~/$dir ",blue,bold=true),Span("❯ ",green,bold=true),t(command))

    private fun agentPane(rows: Int)=listOf(
        prompt("rexling","claude"),
        line(),
        line(Span("> ",muted),t("Show the mirror at once on pane switch.")),
        line(),
        line(Span("● ",green),t("Read MultiPaneLayout.kt, engine.rs")),
        line(Span("● ",green),t("The pane is already mirrored, so it can")),
        line(t("  be shown before Rex's view round trip.")),
        line(),
        line(Span("● ",amber),t("Update(engine.rs)")),
        line(Span("  + ",green),t("self.mark(\"early-render\");")),
        line(Span("  + ",green),t("self.publish();")),
        line(),
        line(Span("● ",green),t("Confirm to first frame: ~230 → ~11 ms.")),
        line(),
        line(Span("> ",muted),Span("",-1)),
    ).take(rows)

    private fun buildPane(rows: Int)=listOf(
        prompt("rexling","./selfhost/rebuild.sh"),
        line(Span("==> ",blue),t("gradle_test_lint_and_build")),
        line(t("> Task :app:testDebugUnitTest")),
        line(t("> Task :app:lintRelease")),
        line(t("> Task :app:assembleRelease")),
        line(Span("BUILD SUCCESSFUL",green,bold=true),t(" in 8m 41s")),
        line(Span("==> ",blue),t("jni_smoke_test")),
        line(t("test result: "),Span("ok",green),t(". 89 passed; 0 failed")),
        line(Span("==> ",blue),t("verify_apk_unsigned")),
        line(t("signed APK identical: "),Span("327292d7…f6db7d3c",muted)),
    ).take(rows)

    private fun shellPane(rows: Int)=listOf(
        prompt("rexling","git log --oneline -5"),
        line(Span("5c60a4f ",amber),t("Keep the background connection")),
        line(Span("b8f0a5e ",amber),t("Read the live frame for Copy")),
        line(Span("a2bb2bc ",amber),t("Pass font weights as literals")),
        line(Span("0984ab3 ",amber),t("Merge upstream (builds 180-193)")),
        line(Span("7b85a39 ",amber),t("Site: Chromebooks and foldables")),
        prompt("rexling","git status --short"),
        line(Span(" M ",red),t("FORK.md")),
        prompt("rexling",""),
    ).take(rows)

    // ---- Scenes ----

    private fun withClient(block: (RexConnection)->Unit) {
        val app=instrumentation.targetContext.applicationContext as Application
        val scope=CoroutineScope(Dispatchers.Main)
        lateinit var client: RexConnection
        ui.runOnUiThread {client=RexConnection(app,scope,"")}
        try {block(client)} finally {ui.runOnIdle {client.close();scope.cancel()}}
    }

    private fun threePanes(dark: Boolean,width: Dp,height: Dp,name: String)=withClient {client->
        val placements=listOf(
            PanePlacement("agent",0f,0f,.5f,1f),
            PanePlacement("build",.5f,0f,.5f,.5f),
            PanePlacement("shell",.5f,.5f,.5f,.5f),
        )
        val splits=listOf(
            PaneSplitLine("columns",true,.5f,0f,0f,1f,1f,"agent","build"),
            PaneSplitLine("rows",false,.5f,.5f,0f,.5f,1f,"build","shell"),
        )
        ui.runOnIdle {client.showPaneFramesForTest(mapOf(
            "agent" to frame(52,30,dark,agentPane(30),cursor=2 to 14),
            "build" to frame(52,14,dark,buildPane(14)),
            "shell" to frame(52,14,dark,shellPane(14)),
        ))}
        val windows=listOf(WindowItem("tab","rexling",listOf(BlockItem("agent","claude"),BlockItem("build","bash"),BlockItem("shell","fish"))),
            WindowItem("notes","notes",listOf(BlockItem("n1","nvim"))))
        ui.setContent {RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
            Column(Modifier.size(width,height).background(MaterialTheme.colorScheme.background).testTag("Screenshot")) {
                Box(Modifier.fillMaxWidth().height(48.dp)) {
                    TerminalTabs(windows,"tab",true,{},panePrograms={listOf(ProgramIdentity.resolve(listOf(if(it.id=="tab") "claude" else "nvim")))},
                        selectedPane={0}) {TerminalActions(true,true,{},{})}
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    MultiPaneLayout(client,"session","tab",placements,focused="agent",liveBlock="agent",
                        controlled=true,programs=emptyMap(),waiting=emptySet(),fontSize=11f,
                        onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                        keyboardChrome={0},extendsUnderNavigation=false,hazeState=remember {HazeState()},
                        captureBackdrop=false,splits=splits)
                }
            }
        }}
        ui.mainClock.advanceTimeBy(1000)
        save(name)
    }

    private fun singlePane(dark: Boolean,width: Dp,height: Dp,name: String)=withClient {client->
        ui.runOnIdle {client.showPaneFramesForTest(mapOf("agent" to frame(44,40,dark,agentPane(40),cursor=2 to 14)))}
        ui.setContent {RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
            Box(Modifier.size(width,height).background(MaterialTheme.colorScheme.background).testTag("Screenshot")) {
                MultiPaneLayout(client,"session","tab",listOf(PanePlacement("agent",0f,0f,1f,1f)),focused="agent",liveBlock="agent",
                    controlled=true,programs=emptyMap(),waiting=emptySet(),fontSize=11f,
                    onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                    keyboardChrome={0},extendsUnderNavigation=false,hazeState=remember {HazeState()},captureBackdrop=false)
            }
        }}
        ui.mainClock.advanceTimeBy(1000)
        save(name)
    }

    private val sidebarWindows=listOf(
        WindowItem("tab","rexling",listOf(BlockItem("agent","claude"),BlockItem("shell","fish"))),
        WindowItem("notes","notes",listOf(BlockItem("n1","nvim"))),
        WindowItem("server","updatehost",listOf(BlockItem("s1","bash"))),
    )
    private fun programsFor(window: WindowItem)=window.blocks.map {ProgramIdentity.resolve(listOf(it.label))}

    /** Unfolded portrait: the sidebar with tab titles beside two stacked panes. */
    private fun sidebarTwoPanes(dark: Boolean,width: Dp,height: Dp,name: String)=withClient {client->
        ui.runOnIdle {client.showPaneFramesForTest(mapOf(
            "agent" to frame(56,24,dark,agentPane(24),cursor=2 to 14),
            "shell" to frame(56,16,dark,shellPane(16)),
        ))}
        ui.setContent {SceneTheme(dark,glass=false) {
            Row(Modifier.size(width,height).background(MaterialTheme.colorScheme.background).testTag("Screenshot")) {
                Box(Modifier.fillMaxHeight()) {
                    TerminalTabRail(sidebarWindows,"tab",true,{},::programsFor,{0},TabBarPosition.LEFT,TabRailStyle.TITLES,
                        paneTitle={w,i->w.blocks.getOrNull(i)?.label.orEmpty()},windowWidthDp=width.value.toInt()) {}
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    MultiPaneLayout(client,"session","tab",listOf(PanePlacement("agent",0f,0f,1f,.6f),PanePlacement("shell",0f,.6f,1f,.4f)),
                        focused="agent",liveBlock="agent",controlled=true,programs=emptyMap(),waiting=emptySet(),fontSize=11f,
                        onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                        keyboardChrome={0},extendsUnderNavigation=false,hazeState=remember {HazeState()},captureBackdrop=false,
                        splits=listOf(PaneSplitLine("rows",false,.6f,0f,0f,1f,1f,"agent","shell")))
                }
            }
        }}
        ui.mainClock.advanceTimeBy(1000)
        save(name)
    }

    /**
     * Cover display with the quick actions drawer open over the terminal. The drawer is a Dialog in
     * its own window, so this captures the screen and crops it to the app's area: run_screenshots.sh runs these tests in a
     * second pass with the display resized to the cover's size and System UI in demo mode (fixed
     * clock and status icons). On a larger display they are skipped.
     */
    private fun coverQuickActions(dark: Boolean,name: String) {
        assumeTrue("needs the cover-sized display from run_screenshots.sh",
            instrumentation.targetContext.resources.configuration.screenWidthDp<600)
        withClient {client->
            ui.runOnIdle {client.showPaneFramesForTest(mapOf("agent" to frame(44,40,dark,agentPane(40),cursor=2 to 14)))}
            ui.setContent {SceneTheme(dark,glass=false) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("Screenshot")) {
                    MultiPaneLayout(client,"session","tab",listOf(PanePlacement("agent",0f,0f,1f,1f)),focused="agent",liveBlock="agent",
                        controlled=true,programs=emptyMap(),waiting=emptySet(),fontSize=11f,
                        onFocus={_,_->},onView={},onImage={_,_->false},onPaste={false},imeEnterSubmits=false,
                        keyboardChrome={0},extendsUnderNavigation=false,hazeState=remember {HazeState()},captureBackdrop=false)
                    QuickActionsDrawer(true,true,true,null,{},{},{},{},{},paneActions=listOf(
                        TerminalDrawerAction("Pane list",ChromeIcon.SPLIT) {},
                        TerminalDrawerAction("Close pane",ChromeIcon.CLOSE,destructive=true) {},
                    ))
                }
            }}
            ui.mainClock.advanceTimeBy(1000)
            ui.waitForIdle()
            // The drawer must be on screen, not still animating in or covered.
            ui.waitUntil(5000) {ui.onAllNodesWithText("Quick actions").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithText("Quick actions").assertIsDisplayed()
            Thread.sleep(1000) // let the dialog window's frame reach the screen
            // Crop the screen to the app's area: drops the status bar and the emulator's taskbar.
            val node=ui.onNodeWithTag("Screenshot").fetchSemanticsNode()
            val x=node.positionOnScreen.x.toInt();val y=node.positionOnScreen.y.toInt()
            val screen=instrumentation.uiAutomation.takeScreenshot()
            val bitmap=Bitmap.createBitmap(screen,x,y,minOf(node.size.width,screen.width-x),minOf(node.size.height,screen.height-y))
            File(out,"$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        }
    }

    /**
     * The app theme, optionally with glass effects off (Appearance > Glass effects). The sidebar and
     * drawer scenes turn them off: their lens and blur shaders have crashed the CI emulator's
     * software renderer.
     */
    @Composable private fun SceneTheme(dark: Boolean,glass: Boolean=true,content: @Composable ()->Unit) {
        RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
            CompositionLocalProvider(LocalGlassEffects provides glass,content=content)
        }
    }

    // Pixel Fold inner display in landscape and cover display, in dp.
    @Test fun unfoldedThreePanesLight()=threePanes(false,840.dp,700.dp,"unfolded-three-panes-light")
    @Test fun unfoldedThreePanesDark()=threePanes(true,840.dp,700.dp,"unfolded-three-panes-dark")
    @Test fun coverSinglePaneLight()=singlePane(false,412.dp,780.dp,"cover-single-pane-light")
    @Test fun coverSinglePaneDark()=singlePane(true,412.dp,780.dp,"cover-single-pane-dark")
    @Test fun unfoldedPortraitSidebarLight()=sidebarTwoPanes(false,700.dp,840.dp,"unfolded-portrait-sidebar-light")
    @Test fun unfoldedPortraitSidebarDark()=sidebarTwoPanes(true,700.dp,840.dp,"unfolded-portrait-sidebar-dark")
    @Test fun coverQuickActionsLight()=coverQuickActions(false,"cover-quick-actions-light")
    @Test fun coverQuickActionsDark()=coverQuickActions(true,"cover-quick-actions-dark")
}
