package dev.shulhi.rex

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import java.io.File

class TerminalProgressUiTest {
    @get:Rule val ui=createComposeRule()
    private fun capture(name: String) {
        val instrumentation=InstrumentationRegistry.getInstrumentation();ui.waitForIdle()
        instrumentation.waitForIdleSync();Thread.sleep(300)
        File(instrumentation.targetContext.cacheDir,name).outputStream().use {instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun progressOnlyActivityRowsDoNotOfferMarkSeen() {
        val record=ActivityRecord.parse(JSONObject("""{"session":"s","sessionLabel":"Build session","windowLabel":"Build","block":"b","id":"osc9-progress","title":"Cargo build","app":"cargo","state":"working","progressOnly":true,"progress":40,"terminalProgress":{"state":"set","progress":40}}"""))!!
        val server=ServerProfile.create("Mac","https://mac.example","mac")
        ui.setContent {RexTheme(true,ThemeCatalog.defaults[0]) {
            ExpressiveActivityList(listOf(ActivitySource(server,true,false,"",false,listOf(record))),"",{},{_,_->},statuses=emptySet())
        }}
        ui.onNodeWithText("Cargo build").assertIsDisplayed()
        ui.onNodeWithContentDescription("Mark Cargo build seen").assertDoesNotExist()
        capture("progress-activity-dark.png")
    }
}
