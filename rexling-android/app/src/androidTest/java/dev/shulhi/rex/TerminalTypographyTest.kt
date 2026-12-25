package dev.shulhi.rex

import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalTypographyTest {
    private fun advance(paint: Paint,text: String): Float =
        paint.getRunAdvance(text,0,text.length,0,text.length,false,text.length)

    @Test fun adjacentFontSizesKeepProportionalCellWidthsAroundTwelveSp() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val fonts=TerminalFonts(context)
        val paint=Paint()
        // JetBrains Mono's regular glyphs occupy 600 of the font's 1000 units per em.
        for(size in listOf(11f,11.5f,12f,12.5f,13f)) {
            val grid=fonts.configure(paint,size)
            val expected=paint.textSize*.6f
            assertEquals("Grid width at $size sp",expected,grid.cellWidth,.02f)
            assertEquals("Drawn advance at $size sp",grid.cellWidth,advance(paint,"M"),.001f)
        }
    }

    @Test fun nerdIconsArePresentAndUseTheSameSingleCellAdvanceAsText() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val fonts=TerminalFonts(context)
        val paint=Paint()
        val glyphs=listOf(0xe0a0,0xe0b0,0xf07b,0xf120,0xe7a8,0xf031d).map {String(Character.toChars(it))}
        for(size in listOf(8f,10f,10.5f,11.5f,12f,14f,16f,18f,20f)) {
            val grid=fonts.configure(paint,size)
            for(style in listOf(fonts.regular,fonts.bold,fonts.italic,fonts.boldItalic)) {
                paint.typeface=style
                for(glyph in glyphs) {
                    assertTrue("Missing Nerd Font glyph ${glyph.codePointAt(0).toString(16)}",paint.hasGlyph(glyph))
                    assertEquals("Nerd glyph advance at $size sp",grid.cellWidth,advance(paint,glyph),.03f)
                }
            }
        }
    }
    @Test fun terminalWeightAndLineHeightKeepColumnWidthsAndNerdGlyphs() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val fonts=TerminalFonts(context)
        val paint=Paint()
        val original=fonts.configure(paint,12f)
        for(weight in TerminalFontWeight.entries) {
            val grid=fonts.configure(paint,12f,TerminalTypography(weight=weight,lineHeight=120))
            assertEquals(original.cellWidth,grid.cellWidth,.02f)
            assertTrue(grid.cellHeight>original.cellHeight)
            for((style,face) in listOf(fonts.regular,fonts.bold,fonts.italic,fonts.boldItalic).withIndex()) {
                paint.typeface=face
                assertEquals(grid.cellWidth,advance(paint,"M"),.02f)
                val icon=""
                paint.typeface=fonts.typefaceFor(style,icon)
                assertTrue(paint.hasGlyph(icon))
            }
        }
    }

    @Test fun bundledAlternativesKeepAsciiAndNerdGlyphsAligned() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val sample="iW@0 ".repeat(40)
        for(composite in listOf(true,false)) {
            val fonts=TerminalFonts(context,compositeFallback=composite)
            val paint=Paint()
            for(family in TerminalFontFamily.entries.filterNot {it==TerminalFontFamily.JETBRAINS}) {
                for(weight in family.weights) {
                    val grid=fonts.configure(paint,12f,TerminalTypography(family=family,weight=weight))
                    for((style,face) in listOf(fonts.regular,fonts.bold,fonts.italic,fonts.boldItalic).withIndex()) {
                        paint.typeface=face
                        assertEquals("$family $weight style $style",sample.length*grid.cellWidth,advance(paint,sample),.25f)
                        paint.typeface=fonts.typefaceFor(style,"")
                        assertTrue("$family lost its Nerd glyph fallback",paint.hasGlyph(""))
                    }
                }
            }
        }
    }

    @Test fun importedMonospaceUsesItsOwnFaceAndKeepsNerdGlyphFallback() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val file=java.io.File.createTempFile("terminal-font-", ".ttf",context.cacheDir)
        try {
            context.resources.openRawResource(R.font.jetbrains_mono_medium).use {input->
                file.outputStream().use {input.copyTo(it)}
            }
            assertEquals(1,terminalFontFaceCount(file))
            val fonts=TerminalFonts(context)
            val paint=Paint()
            val grid=fonts.configure(paint,12f,TerminalTypography(font=file))
            assertEquals(grid.cellWidth*5,advance(paint,"iW@0 "),.02f)
            paint.typeface=fonts.typefaceFor(0,"")
            assertTrue(paint.hasGlyph(""))
        } finally {
            file.delete()
        }
    }

    @Test fun bundledStylesKeepAsciiAlignedToTheGridAtEverySupportedSize() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fonts = TerminalFonts(context)
        val paint = Paint()
        for (size in listOf(8f, 10f, 10.5f, 11.5f, 12f, 14f, 16f, 18f, 20f)) {
            val grid = fonts.configure(paint, size)
            assertTrue(grid.cellWidth>0f)
            assertTrue(grid.cellHeight > 0f && grid.baseline in 0f..grid.cellHeight)
            for (style in listOf(fonts.regular, fonts.bold, fonts.italic, fonts.boldItalic)) {
                paint.typeface = style
                for (code in 32..126) assertEquals("ASCII $code at $size sp", grid.cellWidth, advance(paint,code.toChar().toString()), 0.02f)
                assertEquals(240f * grid.cellWidth, advance(paint,"iW@0 ".repeat(48)), .25f)
            }
        }
        fonts.configure(paint, 10f)
        paint.typeface = fonts.regular
        assertTrue(paint.hasGlyph("λ")); assertTrue(paint.hasGlyph("│")); assertTrue(paint.hasGlyph("❯"))
        val oem = Paint().apply { typeface = Typeface.create("monospace", Typeface.NORMAL); textSize = paint.textSize }
        Log.i("RexTypography", "OEM advances M=${oem.measureText("M")} i=${oem.measureText("i")}; bundled M=${paint.measureText("M")} i=${paint.measureText("i")}")
    }
}
