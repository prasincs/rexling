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

    @Test fun expressiveNoticeAndConfirmationKeepTheirActions() {
        var dialog by mutableStateOf(false)
        ui.setContent {
            RexTheme(false,ThemeCatalog.defaults[1]) {
                val context=androidx.compose.ui.platform.LocalContext.current
                Box(Modifier.fillMaxSize()) {
                    Button(onClick={showRexMessage(context,"File saved")}) { Text("Notify") }
                    ExpressiveMessageHost()
                }
                if(dialog) ConfirmationDrawer("Close pane","Dismiss","Shell","Close this pane?",
                    "Close",true,null,onCancel={dialog=false},onConfirm={dialog=false})
            }
        }
        ui.onNodeWithText("Notify").performClick()
        ui.onNodeWithText("File saved").assertIsDisplayed()
        ui.runOnIdle {dialog=true}
        ui.onNodeWithText("Close this pane?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Close this pane?").assertDoesNotExist()
    }

    @Test @SdkSuppress(minSdkVersion=33)
    fun expressiveNoticeSamplesTheWorkspaceInBothThemes() {
        var dark by mutableStateOf(false)
        var backdrop by mutableStateOf(Color.Blue)
        ui.setContent {
            RexTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                val haze=remember {HazeState()}
                Box(Modifier.fillMaxSize()) {
                    Canvas(Modifier.matchParentSize().captureHaze(haze)) {drawRect(backdrop)}
                    TransferNoticeSurface(Modifier,haze,title="Backdrop sample") {
                        Spacer(Modifier.size(120.dp,40.dp))
                    }
                }
            }
        }
        for(night in listOf(false,true)) {
            for(background in listOf(Color.Blue,Color.Green)) {
                ui.runOnIdle {dark=night;backdrop=background}
                val image=ui.onRoot().captureToImage().toPixelMap()
                val pixel=image[with(ui.density){60.dp.roundToPx()},with(ui.density){20.dp.roundToPx()}]
                val difference=if(background==Color.Blue) pixel.blue-pixel.green else pixel.green-pixel.blue
                assertTrue("Notice over $background, dark=$night, rendered $pixel",difference>.06f)
            }
        }
    }

    @Test fun drawersKeepTheirMaterialSurfaceInBothThemes() {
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
                    1->AllPanesDrawer(emptyList(),"","","",{},{},hazeState=haze) {false}
                    2->ManagePanesDrawer(window,"b",mapOf("b" to ProgramIdentity.resolve(listOf("codex"))),
                        mapOf("b" to "Review changes"),mapOf("b" to "~/Dev/project"),true,true,{},{_,_->},{},{},hazeState=haze)
                    3->DockPaneSheet(dockWindow,mapOf("b" to ProgramIdentity.resolve(listOf("fish"))),emptyMap(),true,haze,
                        onDock={_,_->true},onClose={})
                }
            }
        }}
        for(isDark in listOf(false,true)) for(kind in 1..3) {
            ui.runOnIdle {choice.intValue=-1};ui.waitForIdle()
            ui.runOnIdle {dark.value=isDark;green.value=false;choice.intValue=kind};ui.waitForIdle()
            val overlay=ui.onNodeWithTag("Drawer surface")
            overlay.assertIsDisplayed()
            // The content must move with the sheet, outside any pre-offset clip.
            when(kind) {
                1->ui.onNodeWithText("All panes").assertIsDisplayed()
                2->ui.onNodeWithContentDescription("Pane Review changes").assertIsDisplayed()
                3->ui.onNodeWithText("Dock pane").assertIsDisplayed()
            }
            if(isDark && kind==1) {
                var text: androidx.compose.ui.text.TextLayoutResult?=null
                ui.onNodeWithText("All panes").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) {get->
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
            assertEquals(striped.toArgb(),sample().toArgb())
        }
        ui.runOnIdle {choice.intValue=-1}
    }
}
