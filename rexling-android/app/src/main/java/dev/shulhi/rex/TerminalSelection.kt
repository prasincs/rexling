package dev.shulhi.rex

/** A scrollback-aware terminal selection. Coordinates are terminal cells, never UTF-16 offsets. */
class TerminalSelection(frame: TerminalScreen, column: Int, row: Int) {
    data class Point(val column: Int,val line: Long): Comparable<Point> {
        override fun compareTo(other: Point): Int = compareValuesBy(this,other,Point::line,Point::column)
    }
    var frame: TerminalScreen=frame;private set
    private var virtualOffset: Long=frame.scroll.offset
    private var applicationBand: IntRange?=null
    val selectableRows: IntRange get()=applicationBand ?: (0 until frame.rows)
    private val captured=HashMap<Long,List<TerminalCell>>()
    init {capture(frame)}
    var anchor=point(column,row);private set
    var extent=anchor;private set
    val first: Point get()=minOf(anchor,extent)
    val last: Point get()=maxOf(anchor,extent)
    val baseLine: Long get()=virtualOffset
    fun viewportRow(point: Point): Int = (point.line-virtualOffset).toInt()
    private fun capture(screen: TerminalScreen) {
        val offset=virtualOffset
        for(r in 0 until screen.rows) captured.putIfAbsent(offset+r,screen.lines[r])
        for(i in screen.above.indices) {
            val line=offset-(screen.above.size-i)
            if(line>=0L) captured.putIfAbsent(line,screen.above[i])
        }
        for(i in screen.below.indices) captured.putIfAbsent(offset+screen.rows+i,screen.below[i])
    }
    fun updateFrame(next: TerminalScreen): Boolean {
        if(applicationBand!=null || next.columns!=frame.columns || next.rows!=frame.rows || next.scroll.offset==frame.scroll.offset) return false
        frame=next
        virtualOffset=next.scroll.offset
        capture(next)
        return true
    }
    /**
     * Tracks an application-scrolled frame (e.g. alternate screen TUIs where scroll.offset stays 0)
     * by detecting the row shift of the scrollable interior band and capturing newly revealed lines.
     */
    fun updateApplicationFrame(next: TerminalScreen,direction: Int): Boolean {
        if(direction==0 || next.columns!=frame.columns || next.rows!=frame.rows ||
            !frame.scrollsInApplication || !next.scrollsInApplication) return false
        val rows=next.rows
        val oldText=frame.lines.map(::rowText)
        val newText=next.lines.map(::rowText)
        val changedStart=(0 until rows).firstOrNull {oldText[it]!=newText[it]} ?: return false
        val changedEnd=(rows-1 downTo changedStart).first {oldText[it]!=newText[it]}
        val changedRows=changedStart..changedEnd
        val expectedBand=applicationBand ?: changedRows
        val (band,delta)=findApplicationShift(oldText,newText,expectedBand,direction,allowPartial=applicationBand==null)
            ?: return false

        if(applicationBand==null) {
            val start=viewportRow(first)
            val end=viewportRow(last)
            if(end<band.first || start>band.last) {
                // The selection is entirely in a fixed region. Its text must still be there.
                if((start..end).any {oldText[it]!=newText[it]}) return false
                frame=next
                resetCapturedFrame()
                return true
            }
            // A selection spanning both fixed and moving rows has no single scroll offset.
            if(start !in band || end !in band) return false
            applicationBand=band
        }
        virtualOffset+=delta
        frame=next
        for(row in band) captured[virtualOffset+row]=next.lines[row]
        return true
    }
    private fun findApplicationShift(
        old: List<String>,next: List<String>,band: IntRange,direction: Int,allowPartial: Boolean
    ): Pair<IntRange,Int>? {
        var exact: Pair<IntRange,Int>?=null
        var partial: Pair<IntRange,Int>?=null
        var ambiguousPartial=false
        val uniqueOld=old.groupingBy {it}.eachCount()
        val uniqueNext=next.groupingBy {it}.eachCount()
        for(distance in 1 until (band.last-band.first)) {
            val delta=if(direction<0) -distance else distance
            val overlap=maxOf(band.first,band.first-delta)..minOf(band.last,band.last-delta)
            if(overlap.all {next[it]==old[it+delta]}) {
                val evidence=overlap.asSequence().map {next[it]}.filter {it.isNotBlank()}.distinct().take(2).count()
                if(evidence>=2) {
                    if(exact!=null) return null
                    exact=band to delta
                }
                continue
            }
            if(!allowPartial) continue

            // Codex can repaint its status line while scrolling. Use a contiguous
            // run of uniquely identifiable transcript rows to locate the moving band.
            var start=overlap.first
            var evidence=0
            for(row in overlap.first..(overlap.last+1)) {
                if(row<=overlap.last && next[row]==old[row+delta]) {
                    val line=next[row]
                    if(line.isNotBlank() && uniqueOld[line]==1 && uniqueNext[line]==1) evidence++
                    continue
                }
                if(evidence>=3) {
                    val moving=minOf(start,start+delta)..maxOf(row-1,row-1+delta)
                    if(partial!=null) ambiguousPartial=true
                    partial=moving to delta
                }
                start=row+1
                evidence=0
            }
        }
        return exact ?: partial.takeUnless {ambiguousPartial}
    }
    private fun resetCapturedFrame() {
        applicationBand=null
        virtualOffset=frame.scroll.offset
        captured.clear()
        capture(frame)
    }
    private fun rowText(cells: List<TerminalCell>): String {
        val sb=StringBuilder()
        var column=0
        for(cell in cells) {
            if(cell.width==0) continue
            if(cell.x>column) sb.append(" ".repeat(cell.x-column))
            sb.append(cell.text.ifEmpty {" "})
            column=cell.x+cell.width
        }
        return sb.toString().trimEnd()
    }
    private fun lineCells(line: Long): List<TerminalCell> =
        captured[line] ?: frame.lines.getOrNull((line-virtualOffset).toInt()).orEmpty()
    private fun cell(point: Point)=lineCells(point.line).firstOrNull {it.width>0 && point.column>=it.x && point.column<it.x+it.width}
    private fun point(column: Int,row: Int): Point {
        val p=Point(column.coerceIn(0,frame.columns-1),virtualOffset+row.coerceIn(selectableRows.first,selectableRows.last))
        return Point(cell(p)?.x ?: p.column,p.line)
    }
    fun word() {
        val origin=anchor
        val originRow=viewportRow(origin)
        fun whitespace(column: Int)=cell(point(column,originRow))?.text.orEmpty().ifEmpty {" "}.all(Char::isWhitespace)
        if(whitespace(origin.column)) return
        var left=origin.column;var right=origin.column
        while(left>0 && !whitespace(left-1)) left--
        while(right<frame.columns-1 && !whitespace(right+1)) right++
        anchor=point(left,originRow);extent=point(right,originRow)
    }
    fun move(column: Int,row: Int,moveAnchor: Boolean=false) {
        if(moveAnchor) anchor=point(column,row) else extent=point(column,row)
    }
    fun line() {val row=viewportRow(anchor);anchor=point(0,row);extent=point(frame.columns-1,row)}
    fun all() {if(applicationBand!=null) resetCapturedFrame();anchor=Point(0,virtualOffset);extent=point(frame.columns-1,frame.rows-1)}
    /** Whether the viewport cell at [column], [row] is selected. */
    fun contains(column: Int,row: Int): Boolean {
        val p=Point(column,virtualOffset+row)
        if(p<first || p.line>last.line) return false
        return p.line<last.line || p.column<endColumn(last)
    }
    fun endColumn(point: Point)=point.column+(cell(point)?.width ?: 1)
    fun text(): String = (first.line..last.line).joinToString("\n") {line->
        val start=if(line==first.line) first.column else 0
        val end=if(line==last.line) endColumn(last)-1 else frame.columns-1
        val result=StringBuilder();var column=start
        for(c in lineCells(line)) {
            if(c.width==0 || c.x+c.width<=start || c.x>end) continue
            if(c.x>column) result.append(" ".repeat(c.x-column))
            result.append(c.text.ifEmpty {" "});column=c.x+c.width
        }
        if(column<=end) result.append(" ".repeat(end-column+1))
        if(end>=frame.columns-1) result.toString().trimEnd() else result.toString()
    }.trimEnd('\n')
}

/** Mouse click counting: 1 = click, 2 = double click (word), 3+ = triple click (line). */
class ClickCounter(private val timeoutMs: Long,private val slop: Float) {
    private var count=0;private var lastUp=Long.MIN_VALUE/2;private var x=0f;private var y=0f
    fun down(timeMs: Long,atX: Float,atY: Float): Int {
        count=if(timeMs-lastUp<=timeoutMs && kotlin.math.abs(atX-x)<=slop && kotlin.math.abs(atY-y)<=slop) count+1 else 1
        x=atX;y=atY;return count
    }
    fun up(timeMs: Long) {lastUp=timeMs}
    fun reset() {count=0;lastUp=Long.MIN_VALUE/2}
}
