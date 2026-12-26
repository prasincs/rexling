package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeaderLineLayoutTest {
    @get:Rule val ui=createComposeRule()
    private val titles=listOf("Task title","* Task title","✳ Task title","✻ Task title","✽ Task title","✢ Task title","✳️ Task title","⠋ Task title","🚀 Task title")
    private fun header(title: State<String>,scale: State<Float>) {
        ui.setContent {
            val density=LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density,scale.value)) {MaterialTheme {
                Box(Modifier.width(340.dp).testTag("header")) {
                    SessionHeader(listOf(SessionItem("a","alpha · Mac")),"a",true,true,
                        listOf(ProgramIdentity(ProgramKind.CLAUDE,"Claude Code")),0,{},{},{},title=title.value,
                        serverIcons=mapOf("a" to ServerIcon.MACBOOK),iconSlotWidth=tabRailWidth(TabRailStyle.ICONS),menu={})
                }
            }}
        }
    }
    private fun bounds(node: SemanticsNodeInteraction)=node.fetchSemanticsNode().boundsInRoot
    private fun text(value: String)=ui.onNodeWithText(value,useUnmergedTree=true)
    private fun fontSize(node: SemanticsNodeInteraction): androidx.compose.ui.unit.TextUnit {
        val layouts=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {it(layouts)}
        return layouts.single().layoutInput.style.fontSize
    }
    private fun baseline(node: SemanticsNodeInteraction): Float {
        val coordinates=node.fetchSemanticsNode().layoutInfo.coordinates
        return coordinates.positionInRoot().y+coordinates[FirstBaseline]
    }
    @Test fun claudeSpinnerChangesKeepBothHeaderRowsAndTheirBaselinesInPlace() {
        val title=mutableStateOf(titles.first());val scale=mutableFloatStateOf(1f)
        header(title,scale)
        for(fontScale in listOf(1f,1.5f,2f)) {
            ui.runOnIdle {scale.floatValue=fontScale;title.value=titles.first()}
            val initial=text(title.value).fetchSemanticsNode().layoutInfo
            val original=initial.width to initial.height;val base=baseline(text(title.value))
            val stripNode=ui.onNodeWithContentDescription("Session strip",useUnmergedTree=true)
            val strip=bounds(stripNode);val root=bounds(ui.onNodeWithTag("header"))
            val iconSlot=ui.onNodeWithContentDescription("Session program icon").assertWidthIsEqualTo(tabRailWidth(TabRailStyle.ICONS))
            val icon=ui.onNodeWithContentDescription("Claude Code",useUnmergedTree=true)
            assertEquals(with(ui.density) {2.dp.roundToPx().toFloat()},bounds(icon).left-bounds(iconSlot).left,.5f)
            val titleBottom=initial.coordinates.positionInRoot().y+initial.height
            val stripTop=stripNode.fetchSemanticsNode().layoutInfo.coordinates.positionInRoot().y
            assertTrue("Header rows overlap at font scale $fontScale: $titleBottom > $stripTop",titleBottom<=stripTop+1f)
            for(value in titles.drop(1)) {
                ui.runOnIdle {title.value=value}
                // Glyph bounds can vary; the allocated line and placed baseline must not.
                val line=text(value).fetchSemanticsNode().layoutInfo
                assertEquals(value,original,line.width to line.height)
                assertEquals(value,base,baseline(text(value)),.6f)
                assertEquals(value,strip,bounds(stripNode))
                assertEquals(value,root,bounds(ui.onNodeWithTag("header")))
            }
        }
    }
    @Test fun textOpensTheSessionDrawerInBothHeaderLayouts() {
        var keyboard by mutableIntStateOf(0)
        var compact by mutableStateOf(CompactHeaderMode.NEVER)
        var drawerOpens=0
        var menuOpens=0
        var overlap=0
        val title="Task title"
        val session="Shipyard · ShipPDF"
        val target=SessionTarget(ServerProfile.create("Shipyard","https://shipyard","shipyard"),SessionItem("a","ShipPDF"))
        ui.setContent {MaterialTheme {
            val haze=remember {HazeState()}
            Column(Modifier.width(340.dp).height(150.dp)) {
                SessionHeader(SessionCatalog.strip(emptyList(),target),target.key,true,true,emptyList(),0,
                    onSessions={drawerOpens++},onSelect={},onLast={},title=title,
                    collapseForIme=if(compact!=CompactHeaderMode.NEVER) WindowInsets(bottom=keyboard) else null,
                    alwaysCompact=compact==CompactHeaderMode.ALWAYS,
                    serverIcons=mapOf(target.key to ServerIcon.CLOUD),headerHaze=haze,onHeaderOverlap={overlap=it},
                    modifier=Modifier.testTag("header").zIndex(1f),
                    menu={ChromeButton(ChromeIcon.MORE,"Terminal menu") {menuOpens++}})
                Box(Modifier.weight(1f).fillMaxWidth().underWorkspaceHeader {overlap}.hazeSource(haze)) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(Color.Red)
                        drawRect(Color.Blue,topLeft=Offset(size.width/2f,0f),size=Size(size.width/2f,size.height))
                    }
                }
            }
        }}
        val header=ui.onNodeWithTag("header").assertHeightIsEqualTo(44.dp)
        val fullHeight=bounds(header).height
        val strip=ui.onNodeWithContentDescription("Session strip",useUnmergedTree=true)
        ui.onNode(hasText(title) and hasText(session) and hasClickAction()).assertIsDisplayed()
        listOf(title,session).forEach {label->text(label).performTouchInput {click()}}
        ui.runOnIdle {assertEquals(2,drawerOpens);keyboard=300}
        strip.assertIsDisplayed()
        assertEquals(fullHeight,bounds(header).height)
        ui.runOnIdle {compact=CompactHeaderMode.WITH_KEYBOARD}
        strip.assertIsNotDisplayed()
        header.assertHeightIsEqualTo(36.dp)
        val inCompact=hasAnyAncestor(hasTestTag("Compact session header"))
        ui.onNode(hasContentDescription("Cloud") and inCompact,useUnmergedTree=true).assertIsDisplayed()
        val backdrop=header.captureToImage().toPixelMap()
        val y=backdrop.height-8
        val left=backdrop[backdrop.width/4,y]
        val edge=backdrop[backdrop.width/2,y]
        val right=backdrop[backdrop.width*3/4,y]
        assertTrue("The collapsed header should blur the backdrop edge: $left, $edge, $right",
            left.red>edge.red && edge.red>right.red)
        ui.onNode(hasText(title) and hasText(session) and inCompact).assertIsDisplayed().performTouchInput {click()}
        ui.onNode(hasContentDescription("Terminal menu") and inCompact).performClick()
        ui.runOnIdle {
            assertEquals(3,drawerOpens)
            assertEquals(1,menuOpens)
            keyboard=0
        }
        strip.assertIsDisplayed()
        assertEquals(fullHeight,bounds(header).height)
        ui.runOnIdle {compact=CompactHeaderMode.ALWAYS}
        strip.assertDoesNotExist()
        header.assertHeightIsEqualTo(36.dp)
        val compactHeight=bounds(header).height
        assertTrue(compactHeight<fullHeight)
        ui.onNode(hasText(title) and hasText(session) and inCompact).performTouchInput {click()}
        ui.runOnIdle {assertEquals(4,drawerOpens);keyboard=300}
        assertEquals(compactHeight,bounds(header).height)
        ui.runOnIdle {assertTrue(overlap>0);keyboard=0}
        assertEquals(compactHeight,bounds(header).height)
    }

    @Test fun theScrollbackHeaderAndCollapsedSidebarUseTheSameNeutralBlur() {
        var showTerminalDetail by mutableStateOf(false)
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            val haze=remember {HazeState()}
            val sidebarBackdrop=remember {PaneSwipeBackdrop(TabBarPosition.LEFT).apply {reveal={1f}}}
            Box(Modifier.size(300.dp,180.dp).testTag("Glass workspace")) {
                Canvas(Modifier.fillMaxSize().hazeSource(haze)) {
                    if(showTerminalDetail) {
                        drawRect(Color(0xff111111))
                        val lineWidth=12.dp.toPx()
                        drawRect(Color.White,topLeft=Offset(size.width*.75f-lineWidth/2f,0f),size=Size(lineWidth,size.height))
                    } else drawRect(Color.Green)
                }
                TerminalTabRail(emptyList(),"",true,{},{emptyList()},{0},TabBarPosition.LEFT,TabRailStyle.ICONS,
                    swipeBackdrop=sidebarBackdrop,hazeState=haze) {}
                SessionHeader(listOf(SessionItem("a","Work")),"a",true,true,emptyList(),0,
                    onSessions={},onSelect={},onLast={},alwaysCompact=true,
                    headerHaze=haze,scrollbackHaze=true,modifier=Modifier.zIndex(2f),menu={})
            }
        }}
        val pixels=ui.onNodeWithTag("Glass workspace").captureToImage().toPixelMap()
        val header=pixels[pixels.width*3/4,with(ui.density) {8.dp.roundToPx()}]
        val sidebar=pixels[with(ui.density) {26.dp.roundToPx()},pixels.height/2]
        assertTrue("The green backdrop should stay visible without tinting the chrome green: $header",
            header.red>.15f && kotlin.math.abs(header.green-header.red)<.05f)
        assertEquals(sidebar.red,header.red,.02f)
        assertEquals(sidebar.green,header.green,.02f)
        assertEquals(sidebar.blue,header.blue,.02f)

        ui.runOnIdle {showTerminalDetail=true}
        val detail=ui.onNodeWithTag("Glass workspace").captureToImage().toPixelMap()
        val y=with(ui.density) {8.dp.roundToPx()}
        assertTrue("A 12 dp feature should remain visible through the header",
            detail[detail.width*3/4,y].red>detail[detail.width*3/5,y].red+.14f)
    }

    @Test fun theImmersiveHeadingAndMenuFitBesideTheCamera() {
        ui.setContent {MaterialTheme {
            val cutout=with(LocalDensity.current) {IntRect(160.dp.roundToPx(),0,184.dp.roundToPx(),46.dp.roundToPx())}
            Box(Modifier.width(360.dp).testTag("header")) {
                SessionHeader(listOf(SessionItem("a","ShipPDF · Shipyard")),"a",true,true,emptyList(),0,
                    onSessions={},onSelect={},onLast={},title="A long pane title that should stay clear of the camera",
                    topCutout=cutout,menu={ChromeButton(ChromeIcon.MORE,"Terminal menu") {}})
            }
        }}
        val header=bounds(ui.onNodeWithTag("header"))
        val strip=bounds(ui.onNodeWithContentDescription("Session strip",useUnmergedTree=true))
        val menu=bounds(ui.onNodeWithContentDescription("Terminal menu"))
        with(ui.density) {
            assertTrue(strip.right<=header.left+160.dp.toPx() && menu.left>=header.left+184.dp.toPx())
            assertEquals(46.dp.toPx(),header.height,1f)
        }
    }

    @Test fun theDirectoryShowsItsFullPathThenItsTailThenHidesAsTheHeaderNarrows() {
        var width by mutableStateOf(400.dp)
        var compact by mutableStateOf(false)
        val title="Rexling client"
        val session="Shipyard · Work"
        val target=SessionTarget(ServerProfile.create("Shipyard","https://shipyard","shipyard"),SessionItem("a","Work"))
        val path="~/Projects/ShipPDF/rexling"
        val tail="…/rexling"
        ui.setContent {MaterialTheme {
            Box(Modifier.width(width)) {
                SessionHeader(SessionCatalog.strip(emptyList(),target),target.key,true,true,emptyList(),0,
                    onSessions={},onSelect={},onLast={},title=title,alwaysCompact=compact,
                    directory=path,serverIcons=mapOf(target.key to ServerIcon.CLOUD),
                    menu={ChromeButton(ChromeIcon.MORE,"Terminal menu") {}})
            }
        }}
        text(path).assertIsDisplayed()
        assertEquals(13.sp,fontSize(text(title)))
        ui.runOnIdle {width=290.dp}
        text(path).assertDoesNotExist()
        text(tail).assertIsDisplayed()
        ui.runOnIdle {width=190.dp}
        text(tail).assertDoesNotExist()
        text(session).assertIsDisplayed()

        ui.runOnIdle {width=400.dp;compact=true}
        val icon=ui.onNodeWithContentDescription("Cloud",useUnmergedTree=true)
        assertEquals(13.sp,fontSize(text(title)))
        val order=listOf(icon,text(title),text(session),text(path)).map(::bounds)
        for((left,right) in order.zipWithNext()) assertTrue(left.right<=right.left)
        assertEquals(baseline(text(title)),baseline(text(session)),.5f)
        assertEquals(baseline(text(title)),baseline(text(path)),.5f)
    }
}
