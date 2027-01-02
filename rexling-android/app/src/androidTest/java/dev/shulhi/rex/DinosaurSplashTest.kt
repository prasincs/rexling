package dev.shulhi.rex

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test

class DinosaurSplashTest {
    @Test fun inkContrastsWithTheSurfaceDuringRevealAndAfterSettling() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        for (dark in listOf(false, true)) {
            val config = Configuration(app.resources.configuration)
            val night = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            val context = app.createConfigurationContext(config)
            val view = DinosaurSplash(context)
            val image = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
            view.layout(0, 0, image.width, image.height)
            val size = minOf(208f * context.resources.displayMetrics.density, 360f)
            fun sample(x: Int, y: Int): Int {
                fun coordinate(value: Int) = (300f + (value / 1254f - .5f) * size).toInt()
                return image.getPixel(coordinate(x), coordinate(y))
            }
            for (progress in listOf(.725f, 1f)) {
                view.drawFrame(Canvas(image), progress)
                val ink = sample(700, 330)
                if (dark) assertTrue("Dark splash ink at $progress", Color.luminance(ink) > .9f)
                else assertTrue("Light splash ink at $progress", Color.luminance(ink) < .05f)
                val paint = sample(628, 500)
                assertTrue("Blue paint at $progress", Color.blue(paint) - Color.red(paint) > 90)
            }
        }
    }
}
