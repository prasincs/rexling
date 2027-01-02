package dev.shulhi.rex

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.client.android.Intents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ServerQrTest {
    @get:Rule val ui=createComposeRule()

    @Test fun scanningAnAddressConnectsWithoutPressingConnect() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
        val scanner=object : ActivityResultRegistry() {
            var payload="https://example.org/path"
            override fun <I,O> onLaunch(requestCode: Int,contract: ActivityResultContract<I,O>,input: I,options: ActivityOptionsCompat?) {
                dispatchResult(requestCode,Activity.RESULT_OK,Intent().putExtra(Intents.Scan.RESULT,payload))
            }
        }
        val owner=object : ActivityResultRegistryOwner {
            override val activityResultRegistry=scanner
        }
        var saved: Pair<String,String>?=null
        ui.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                MaterialTheme {ServerEditor(null,onClose={},scanOnOpen=true) {name,url,_->
                    saved=name to url
                    null
                }}
            }
        }
        ui.onNodeWithText("Scan a Rex pairing invitation or a host address QR code.").assertExists()
        ui.onNodeWithText("Connect").assertIsNotEnabled()
        ui.runOnIdle {
            assertEquals(null,saved)
            scanner.payload="https://studio.tail1234.ts.net/"
        }
        ui.onNodeWithContentDescription("Back from Add remote host")
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        val scan=ui.onNodeWithContentDescription("Pair via QR Code")
        val form=ui.onNodeWithText("Host address")
        val details=ui.onNodeWithText("Host details")
        val connect=ui.onNodeWithText("Connect")
        assertTrue(scan.fetchSemanticsNode().boundsInRoot.bottom<=form.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(form.fetchSemanticsNode().boundsInRoot.bottom<=details.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(details.fetchSemanticsNode().boundsInRoot.bottom<=connect.fetchSemanticsNode().boundsInRoot.top)
        scan.performClick()
        ui.waitUntil(5_000) {ui.runOnUiThread {saved==("studio" to "https://studio.tail1234.ts.net")}}
    }
}
