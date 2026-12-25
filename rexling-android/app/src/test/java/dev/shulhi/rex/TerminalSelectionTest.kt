package dev.shulhi.rex

import org.junit.Assert.*
import org.junit.Test

class TerminalSelectionTest {
    private val frame=TerminalScreen(12,2,null,null,-1,0,listOf(
        TerminalCell(0,0,"h",-1,0,0,1),TerminalCell(1,0,"i",-1,0,0,1),TerminalCell(3,0,"🦖",-1,0,0,2),TerminalCell(4,0,"",-1,0,0,0),
        TerminalCell(0,1,"o",-1,0,0,1),TerminalCell(1,1,"k",-1,0,0,1)))
    @Test fun wordSelectionKeepsWideGlyphsWhole() {
        val selection=TerminalSelection(frame,4,0);selection.word()
        assertEquals("🦖",selection.text());assertEquals(3,selection.first.column);assertEquals(5,selection.endColumn(selection.last))
    }
    @Test fun reversedMultilineSelectionPreservesSpacesAndLineBreaks() {
        val selection=TerminalSelection(frame,1,1);selection.move(0,0)
        assertEquals("hi 🦖\nok",selection.text())
    }
    @Test fun selectAllIncludesSparseCellsWithoutCopyingWideSpacers() {
        val selection=TerminalSelection(frame,0,0);selection.all()
        assertEquals("hi 🦖\nok",selection.text())
    }
    @Test fun eitherHandleCanCrossTheOtherAndBoundsAreClamped() {
        val selection=TerminalSelection(frame,0,0);selection.word();assertEquals("hi",selection.text())
        selection.move(1,1,true);assertEquals("i 🦖\nok",selection.text())
        selection.move(-50,-50,true);selection.move(100,100);assertEquals("hi 🦖\nok",selection.text())
    }
    @Test fun lineSelectionTakesTheWholeRow() {
        val selection=TerminalSelection(frame,1,1);selection.line();assertEquals("ok",selection.text())
        val top=TerminalSelection(frame,5,0);top.line();assertEquals("hi 🦖",top.text())
    }
    @Test fun containsCoversTheSelectedCellsOnly() {
        val selection=TerminalSelection(frame,1,0);selection.move(0,1)
        assertTrue(selection.contains(1,0));assertTrue(selection.contains(11,0));assertTrue(selection.contains(0,1))
        assertFalse(selection.contains(0,0));assertFalse(selection.contains(1,1))
    }
    @Test fun clickCounterCountsNearbyQuickClicks() {
        val c=ClickCounter(300,10f)
        assertEquals(1,c.down(1000,50f,50f));c.up(1050)
        assertEquals(2,c.down(1200,52f,49f));c.up(1250)
        assertEquals(3,c.down(1400,50f,50f));c.up(1450)
        assertEquals(1,c.down(2000,50f,50f));c.up(2050)
        assertEquals(1,c.down(2100,90f,50f))
    }
}
