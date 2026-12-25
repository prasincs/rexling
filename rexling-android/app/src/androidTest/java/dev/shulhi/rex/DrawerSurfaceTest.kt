package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.chrisbanes.haze.HazeState
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DrawerSurfaceTest {
    @get:Rule val ui=createComposeRule()

    @Test @SdkSuppress(minSdkVersion=33)
    fun lightDrawerUsesBackdropWithoutRequiringAHazeSource() {
        val backdropColor=mutableStateOf(Color.Blue)
        val glassEnabled=mutableStateOf(true)
        val theme=ThemeCatalog.defaults[1]
        ui.setContent {RexTheme(false,theme) {
            val backdrop=checkNotNull(rememberWindowLiquidBackdrop())
            CompositionLocalProvider(LocalDrawerLiquidBackdrop provides backdrop,LocalGlassEffects provides glassEnabled.value) {
                Box(Modifier.fillMaxSize()) {
                    Canvas(Modifier.matchParentSize().then(if(backdrop.visibleSurfaces>0) backdrop.source() else Modifier)) {
                        drawRect(backdropColor.value)
                    }
                    SettingsDrawer("Remote hosts","Close remote hosts",{}) {
                        Spacer(Modifier.height(52.dp))
                    }
                }
            }
        }}
        val drawer=ui.onNodeWithTag("Drawer surface").assertIsDisplayed()
        fun sample(): Color {
            val pixels=drawer.captureToImage().toPixelMap()
            return pixels[pixels.width/4,pixels.height-8]
        }
        val blue=sample()
        assertTrue("The light frost should show a softened blue backdrop: $blue",
            blue.blue>blue.green+.10f && blue.green>.55f)
        ui.runOnIdle {backdropColor.value=Color.Green}
        val green=sample()
        assertTrue("The drawer should pick up changes in the workspace: $green",green.green>green.blue+.10f)
        ui.runOnIdle {glassEnabled.value=false}
        assertEquals(rexColorScheme(false,theme.ui).surface.toArgb(),sample().toArgb())
    }

    @Test fun drawersUseAnOpaqueLightSurfaceAndFrostedDarkGlass() {
        val choice=mutableIntStateOf(-1);val dark=mutableStateOf(false);val green=mutableStateOf(false)
        val server=ServerProfile.create("Test Mac","https://fixture.example","mac")
        val window=WindowItem("w","Project",listOf(BlockItem("b","shell")))
        val dockWindow=window.copy(layout=listOf(PanePlacement("b",0f,0f,1f,1f)))
        val record=ActivityRecord.parse(JSONObject().put("session","s").put("sessionLabel","Development").put("windowLabel","Project")
            .put("block","b").put("state","blocked").put("kind","permission").put("title","Review changes").put("app","codex"))!!
        ui.setContent {RexTheme(dark.value,ThemeCatalog.defaults[if(dark.value) 0 else 1]) {
            val haze=remember {HazeState()}
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize().captureHaze(haze)) {
                    if(green.value) drawRect(Color.Green) else {
                        val stripe=2.dp.toPx()
                        repeat((size.width/stripe).toInt()+1) {x->drawRect(if(x%2==0) Color.Red else Color.Blue,
                            androidx.compose.ui.geometry.Offset(x*stripe,0f),androidx.compose.ui.geometry.Size(stripe,size.height))}
                    }
                }
                when(choice.intValue) {
                    0->ActivitySheet(listOf(ActivitySource(server,true,false,"",false,listOf(record))),{},{},{},hazeState=haze)
                    1->AllPanesDrawer(emptyList(),"","","",{},{},hazeState=haze) {false}
                    2->ManagePanesDrawer(window,"b",mapOf("b" to ProgramIdentity.resolve(listOf("codex"))),
                        mapOf("b" to "Review changes"),mapOf("b" to "~/Dev/project"),true,true,{},{_,_->},{},{},hazeState=haze)
                    3->DockPaneSheet(dockWindow,mapOf("b" to ProgramIdentity.resolve(listOf("fish"))),emptyMap(),true,haze,
                        onDock={_,_->true},onClose={})
                }
            }
        }}
        for(isDark in listOf(false,true)) for(kind in 0..3) {
            ui.runOnIdle {choice.intValue=-1};ui.waitForIdle()
            ui.runOnIdle {dark.value=isDark;green.value=false;choice.intValue=kind};ui.waitForIdle()
            val overlay=ui.onNodeWithTag("Drawer surface")
            overlay.assertIsDisplayed()
            // The content must move with the sheet, outside any pre-offset clip.
            when(kind) {
                0->{ui.onNodeWithText("Activity").assertIsDisplayed();ui.onNodeWithText("Review changes").assertIsDisplayed()}
                1->ui.onNodeWithText("All panes").assertIsDisplayed()
                2->ui.onNodeWithContentDescription("Pane Review changes").assertIsDisplayed()
                3->ui.onNodeWithText("Dock pane").assertIsDisplayed()
            }
            if(isDark && kind in 0..1) {
                var text: androidx.compose.ui.text.TextLayoutResult?=null
                ui.onNodeWithText(if(kind==0) "Activity" else "All panes").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {get->
                    val results=mutableListOf<androidx.compose.ui.text.TextLayoutResult>();get(results);text=results.single()
                }
                assertTrue("Dark drawer headings must retain light foregrounds",text!!.layoutInput.style.color.luminance()>.3f)
            }
            val surface=rexColorScheme(isDark,ThemeCatalog.defaults[if(isDark) 0 else 1].ui).surface.toArgb()
            fun sample(): Color {
                val pixels=overlay.captureToImage().toPixelMap()
                return pixels[pixels.width/4,6]
            }
            val striped=sample()
            ui.runOnIdle {green.value=true};ui.waitForIdle()
            if(isDark) {
                val updated=sample()
                assertTrue("Drawer $kind should blur the striped backdrop: $striped",
                    (striped.red+striped.blue)/2f>striped.green+.025f)
                assertTrue("Drawer $kind should show changes in the backdrop: $striped to $updated",
                    updated.green>maxOf(updated.red,updated.blue)+.04f)
            } else {
                assertEquals(surface,striped.toArgb())
                assertEquals(surface,sample().toArgb())
            }
        }
        ui.runOnIdle {choice.intValue=-1}
    }
}
