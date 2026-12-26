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
    private fun scrolledFrame(offset: Long,rows: Int=3,total: Long=10): TerminalScreen {
        val lines=List(rows) {r->
            val label="line-${offset+r}"
            label.mapIndexed {x,c->TerminalCell(x,r,c.toString(),-1,0,0,1)}
        }
        return TerminalScreen(12,rows,null,null,-1,0,lines.flatten(),TerminalScroll(total,offset,rows.toLong()),lines)
    }
    @Test fun scrollingUpDuringSelectionExtendsPastTopOfViewport() {
        val selection=TerminalSelection(scrolledFrame(offset=5),0,1)
        selection.word()
        assertEquals("line-6",selection.text())
        assertTrue(selection.updateFrame(scrolledFrame(offset=4)))
        selection.move(0,0,moveAnchor=true)
        assertTrue(selection.updateFrame(scrolledFrame(offset=2)))
        selection.move(0,0,moveAnchor=true)
        assertEquals("line-2\nline-3\nline-4\nline-5\nline-6",selection.text())
        assertEquals(0,selection.viewportRow(selection.first))
        assertEquals(4,selection.viewportRow(selection.last))
    }
    @Test fun scrollingDownDuringSelectionExtendsPastBottomOfViewport() {
        val selection=TerminalSelection(scrolledFrame(offset=1),0,0)
        selection.word()
        assertTrue(selection.updateFrame(scrolledFrame(offset=3)))
        selection.move(5,2)
        assertTrue(selection.updateFrame(scrolledFrame(offset=5)))
        selection.move(5,2)
        assertEquals("line-1\nline-2\nline-3\nline-4\nline-5\nline-6\nline-7",selection.text())
        assertEquals(-4,selection.viewportRow(selection.first))
        assertEquals(2,selection.viewportRow(selection.last))
    }
    @Test fun updateFrameIgnoresSameOffsetOrResizedFrames() {
        val initial=scrolledFrame(offset=5)
        val selection=TerminalSelection(initial,0,0)
        selection.word()
        assertFalse(selection.updateFrame(initial.copy(lines=List(3) {emptyList()},cells=emptyList())))
        assertFalse(selection.updateFrame(scrolledFrame(offset=4,rows=4)))
        assertEquals("line-5",selection.text())
    }
    private fun appFrame(start: Int): TerminalScreen {
        val texts=listOf("HEADER")+(0 until 5).map {"body-${start+it}"}+listOf("FOOTER")
        val lines=texts.mapIndexed {r,label->label.mapIndexed {x,c->TerminalCell(x,r,c.toString(),-1,0,0,1)}}
        return TerminalScreen(12,lines.size,null,null,-1,0,lines.flatten(),TerminalScroll(lines.size.toLong(),0,lines.size.toLong()),lines,inputFlags=3)
    }
    @Test fun applicationScrollUpAndDownTracksContentBetweenFixedHeaderAndFooter() {
        val selection=TerminalSelection(appFrame(start=10),0,3)
        selection.word()
        assertEquals("body-12",selection.text())
        assertTrue(selection.updateApplicationFrame(appFrame(start=8),-1))
        selection.move(0,1,moveAnchor=true)
        assertEquals("body-8\nbody-9\nbody-10\nbody-11\nbody-12",selection.text())
        assertEquals(5,selection.viewportRow(selection.last))
        assertFalse(selection.updateApplicationFrame(appFrame(start=8),-1))
        assertTrue(selection.updateApplicationFrame(appFrame(start=11),1))
        selection.move(6,5)
        assertEquals("body-8\nbody-9\nbody-10\nbody-11\nbody-12\nbody-13\nbody-14\nbody-15",selection.text())
    }
    @Test fun applicationScrollKeepsFixedHeaderAndFooterSelectedAtTheirOriginalRows() {
        val initial=appFrame(10).copy(scroll=TerminalScroll(27,20,7))
        val next=appFrame(11).copy(scroll=initial.scroll)
        for((row,text) in listOf(0 to "HEADER",6 to "FOOTER")) {
            val selection=TerminalSelection(initial,0,row).apply {word()}
            assertTrue(selection.updateApplicationFrame(next,1))
            assertEquals(row,selection.viewportRow(selection.first))
            assertEquals(text,selection.text())
            assertEquals(next,selection.frame)
        }
    }
    @Test fun applicationScrollKeepsBodySelectionOutOfFixedRows() {
        val selection=TerminalSelection(appFrame(10),0,3).apply {word()}
        assertTrue(selection.updateApplicationFrame(appFrame(11),1))
        assertEquals(1..5,selection.selectableRows)
        selection.move(6,6)
        assertEquals("body-12\nbody-13\nbody-14\nbody-15",selection.text())
    }
    @Test fun applicationScrollRejectsARedrawWithOnlyOneMatchingRow() {
        val initial=appFrame(10)
        val selection=TerminalSelection(initial,0,3).apply {word()}
        val next=appFrame(11).let {it.copy(lines=it.lines.mapIndexed {row,line->
            if(row in 2..4) line.map {cell->cell.copy(text="x")} else line
        })}
        assertFalse(selection.updateApplicationFrame(next,1))
        assertEquals(initial,selection.frame)
        assertEquals("body-12",selection.text())
    }
    @Test fun applicationScrollTracksTranscriptWhenStatusLineAlsoChanges() {
        fun redraw(start: Int,status: String): TerminalScreen {
            val source=appFrame(start)
            val lines=source.lines.toMutableList()
            lines[6]=status.mapIndexed {x,c->TerminalCell(x,6,c.toString(),-1,0,0,1)}
            return source.copy(lines=lines,cells=lines.flatten())
        }
        val selection=TerminalSelection(redraw(10,"Working"),0,3).apply {word()}
        assertTrue(selection.updateApplicationFrame(redraw(11,"Thinking"),1))
        assertTrue(selection.updateApplicationFrame(redraw(12,"Done"),1))
        assertEquals(1..5,selection.selectableRows)
        assertEquals(1,selection.viewportRow(selection.first))
        selection.move(6,6)
        assertEquals("body-12\nbody-13\nbody-14\nbody-15\nbody-16",selection.text())
    }
}
