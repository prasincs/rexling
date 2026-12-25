package dev.shulhi.rex

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import kotlin.math.abs

private const val MaxTerminalFontBytes=16L*1024*1024

internal fun terminalFontDirectory(context: Context)=File(context.filesDir,"terminal-fonts")

internal fun terminalFontLabel(file: File)=file.name.substringAfter('_').removeSuffix(".font")

internal fun terminalFontFaceCount(file: File): Int = RandomAccessFile(file,"r").use {input->
    when(input.readInt()) {
        0x00010000,0x4f54544f,0x74727565 -> 1
        0x74746366 -> {
            input.readInt()
            input.readInt().also {require(it in 1..32) {"Unsupported font collection."}}
        }
        else -> error("Choose a TrueType or OpenType font.")
    }
}

internal fun legacyImportedFaces(file: File): List<Typeface> {
    val faces=List(terminalFontFaceCount(file)) {index->
        checkNotNull(Typeface.Builder(file).setTtcIndex(index).build()) {"Couldn’t open the font."}
    }
    val regular=faces.filterNot {it.isItalic}.minByOrNull {abs(it.weight-400)} ?: faces.first()
    return List(4) {index->
        val weight=if(index and 1!=0) 700 else 400
        val italic=index and 2!=0
        faces.filter {it.isItalic==italic && (it.weight>=600)==(weight==700)}
            .minByOrNull {abs(it.weight-weight)} ?: Typeface.create(regular,weight,italic)
    }
}

internal fun importTerminalFont(context: Context, uri: Uri): File {
    val resolver=context.contentResolver
    val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
        if(it.moveToFirst()) it.getString(0) else null
    }.orEmpty()
    val label=name.substringBeforeLast('.').filter {it.isLetterOrDigit() || it in " -_."}
        .trim().take(60).ifBlank {"Imported font"}
    val directory=terminalFontDirectory(context)
    check(directory.isDirectory || directory.mkdirs()) {"Couldn’t open the font directory."}
    val pending=File.createTempFile(".import-",".tmp",directory)
    try {
        val stream=checkNotNull(resolver.openInputStream(uri)) {"Couldn’t read the font."}
        stream.use {input->
            pending.outputStream().buffered().use {output->
                val buffer=ByteArray(16*1024)
                var total=0L
                while(true) {
                    val count=input.read(buffer)
                    if(count<0) break
                    total+=count
                    require(total<=MaxTerminalFontBytes) {"Choose a font smaller than 16 MB."}
                    output.write(buffer,0,count)
                }
            }
        }
        val paint=Paint().apply {textSize=1000f;isLinearText=true;hinting=Paint.HINTING_OFF}
        val faces=legacyImportedFaces(pending)
        paint.typeface=faces[0]
        val advance=paint.measureText("M")
        require(advance>0f && faces.all {face->
            paint.typeface=face
            (' '..'~').all {abs(paint.measureText(it.toString())-advance)<1f}
        }) {"Choose a monospace font with matching character widths."}
        TerminalFonts(context).importedFaces(pending)
        val target=File(directory,"${UUID.randomUUID()}_${label}.font")
        check(pending.renameTo(target)) {"Couldn’t save the font."}
        return target
    } finally {
        pending.delete()
    }
}
