package dev.shulhi.rex

import android.content.Context
import android.content.res.Resources
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import androidx.annotation.RequiresApi
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import java.io.File
import kotlin.math.ceil

data class TerminalMetrics(val cellWidth: Float, val cellHeight: Float, val baseline: Float)

internal enum class TerminalFontWeight(val label: String, val upright: Int, val italic: Int) {
    REGULAR("Regular",R.font.jetbrains_nerd_regular,R.font.jetbrains_nerd_italic),
    MEDIUM("Medium",R.font.jetbrains_mono_medium,R.font.jetbrains_mono_medium_italic),
    SEMIBOLD("Semibold",R.font.jetbrains_mono_semibold,R.font.jetbrains_mono_semibold_italic);

    val resources=listOf(upright,R.font.jetbrains_nerd_bold,italic,R.font.jetbrains_nerd_bold_italic)
}

internal enum class TerminalFontFamily(
    val label: String,private val regular: List<Int?>,
    private val medium: Pair<Int,Int?>?=null,private val semibold: Pair<Int,Int?>?=null,
) {
    JETBRAINS("JetBrains Mono Nerd Font",TerminalFontWeight.REGULAR.resources,
        TerminalFontWeight.MEDIUM.upright to TerminalFontWeight.MEDIUM.italic,
        TerminalFontWeight.SEMIBOLD.upright to TerminalFontWeight.SEMIBOLD.italic),
    FIRA_MONO("Fira Mono",listOf(R.font.fira_mono_regular,R.font.fira_mono_bold,null,null),
        R.font.fira_mono_medium to null),
    SOURCE_CODE_PRO("Source Code Pro",
        listOf(R.font.source_code_pro_regular,R.font.source_code_pro_bold,R.font.source_code_pro_italic,R.font.source_code_pro_bold_italic),
        R.font.source_code_pro_medium to R.font.source_code_pro_medium_italic,
        R.font.source_code_pro_semibold to R.font.source_code_pro_semibold_italic),
    DEJAVU_SANS_MONO("DejaVu Sans Mono",
        listOf(R.font.dejavu_sans_mono_regular,R.font.dejavu_sans_mono_bold,R.font.dejavu_sans_mono_italic,R.font.dejavu_sans_mono_bold_italic)),
    GEIST_MONO("Geist Mono",
        listOf(R.font.geist_mono_regular,R.font.geist_mono_bold,R.font.geist_mono_italic,R.font.geist_mono_bold_italic),
        R.font.geist_mono_medium to R.font.geist_mono_medium_italic,
        R.font.geist_mono_semibold to R.font.geist_mono_semibold_italic);

    val weights=buildList {
        add(TerminalFontWeight.REGULAR)
        if(medium!=null) add(TerminalFontWeight.MEDIUM)
        if(semibold!=null) add(TerminalFontWeight.SEMIBOLD)
    }

    fun resources(weight: TerminalFontWeight): List<Int?> {
        val alternate=when(weight) {
            TerminalFontWeight.REGULAR -> null
            TerminalFontWeight.MEDIUM -> medium
            TerminalFontWeight.SEMIBOLD -> semibold
        } ?: return regular
        return listOf(alternate.first,regular[1],alternate.second,regular[3])
    }
}

internal data class TerminalTypography(
    val font: File?=null,
    val family: TerminalFontFamily=TerminalFontFamily.JETBRAINS,
    val weight: TerminalFontWeight=TerminalFontWeight.MEDIUM,
    val lineHeight: Int=100,
)

internal val TerminalLineHeights=100..130 step 5

private val nerdFont=listOf(
    R.font.jetbrains_nerd_regular,R.font.jetbrains_nerd_bold,R.font.jetbrains_nerd_italic,R.font.jetbrains_nerd_bold_italic,
)

/** The selected monospace face defines the grid. Keep Nerd glyphs available as a fallback. */
class TerminalFonts(private val context: Context,private val compositeFallback: Boolean=true) {
    companion object {
        /** Loads the default terminal fonts (~11 MB) into their cache; call off the main thread at startup. */
        fun preload(context: Context) {Api29.faces(context.resources,nerdFont)}
    }
    private val resources=context.resources
    private var family=TerminalFontFamily.JETBRAINS
    private var weight=TerminalFontWeight.REGULAR
    private var importedFont: File?=null
    private val nerdFaces by lazy {nerdFont.map(resources::getFont)}
    private val symbols by lazy {resources.getFont(R.font.noto_sans_symbols2)}
    private val probe by lazy {Paint().apply {textSize=32f}}
    private var faces=StartupTrace.section("terminal fonts") {loadFaces(nerdFont)}
    val regular: Typeface get()=faces[0]
    val bold: Typeface get()=faces[1]
    val italic: Typeface get()=faces[2]
    val boldItalic: Typeface get()=faces[3]

    private val fallback=object: LinkedHashMap<Pair<Int,String>,Typeface>(64,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Int,String>,Typeface>?)=size>512
    }

    /** Android 9 has no custom font chains; resolve missing non-ASCII cells explicitly. */
    fun typefaceFor(style: Int,text: String): Typeface {
        val index=style and 3
        val primary=faces[index]
        if(compositeFallback || text.all {it in ' '..'~'}) return primary
        return fallback.getOrPut(index to text) {
            listOf(primary,nerdFaces[index],symbols).firstOrNull {face->
                probe.typeface=face
                probe.hasGlyph(text)
            } ?: primary
        }
    }

    private fun loadFaces(ids: List<Int?>): List<Typeface> {
        if(compositeFallback) return Api29.faces(resources,ids)
        if(ids==nerdFont) return nerdFaces
        return ids.mapIndexed {index,id->
            if(id!=null) resources.getFont(id)
            else Typeface.create(resources.getFont(requireNotNull(ids[index and 1])),
                if(index and 1!=0) Typeface.BOLD_ITALIC else Typeface.ITALIC)
        }
    }

    @RequiresApi(29)
    private object Api29 {
        private val cached=mutableMapOf<List<Int?>,List<Typeface>>()

        fun faces(resources: Resources,ids: List<Int?>): List<Typeface> = synchronized(cached) {
            cached.getOrPut(ids) { withFallback(resources,bundledFamily(resources,ids),ids!=nerdFont) }
        }

        fun importedFaces(resources: Resources,file: File): List<Typeface> {
            val faces=List(terminalFontFaceCount(file)) {index->Font.Builder(file).setTtcIndex(index).build()}
                .distinctBy {it.style}
            val primary=FontFamily.Builder(faces.first()).apply {faces.drop(1).forEach {addFont(it)}}.build()
            return withFallback(resources,primary,includeNerd=true)
        }

        private fun bundledFamily(resources: Resources,ids: List<Int?>): FontFamily {
            val faces=ids.mapIndexedNotNull {index,id->
                id?.let {
                    Font.Builder(resources,it).setWeight(styleWeight(index)).setSlant(style(index).slant).build()
                }
            }
            return FontFamily.Builder(faces.first()).apply {faces.drop(1).forEach {addFont(it)}}.build()
        }

        private fun withFallback(resources: Resources,primary: FontFamily,includeNerd: Boolean): List<Typeface> {
            val nerd=if(includeNerd) bundledFamily(resources,nerdFont) else null
            val symbols=FontFamily.Builder(Font.Builder(resources,R.font.noto_sans_symbols2).build()).build()
            return List(4) {index->
                Typeface.CustomFallbackBuilder(primary).apply {
                    if(nerd!=null) addCustomFallback(nerd)
                    addCustomFallback(symbols)
                }.setSystemFallback("monospace").setStyle(style(index)).build()
            }
        }

        // A literal 400 or 700: lint cannot prove FontStyle.weight is in setWeight's 1..1000 range.
        @androidx.annotation.IntRange(from=1,to=1000)
        private fun styleWeight(index: Int): Int = if(index and 1!=0) 700 else 400
        private fun style(index: Int)=FontStyle(styleWeight(index),
            if(index and 2!=0) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT)
    }

    internal fun importedFaces(file: File): List<Typeface> =
        if(compositeFallback) Api29.importedFaces(resources,file)
        else legacyImportedFaces(file)

    private var advancePerPx=0f

    private fun select(typography: TerminalTypography) {
        if(family!=typography.family || weight!=typography.weight || importedFont!=typography.font) {
            family=typography.family
            weight=typography.weight
            importedFont=typography.font
            faces=typography.font?.let {file->
                runCatching {importedFaces(file)}.getOrNull()
            } ?: loadFaces(family.resources(weight))
            fallback.clear()
            advancePerPx=0f
        }
        if(advancePerPx>0f) return
        // Measure at a reference size where rasterization cannot distort the design advance.
        val referenceSize=1000f
        val reference=Paint().apply {
            typeface=regular
            textSize=referenceSize
            isLinearText=true
            hinting=Paint.HINTING_OFF
        }
        advancePerPx=reference.getRunAdvance("M",0,1,0,1,false,1)/referenceSize
    }

    internal fun configure(paint: Paint, sizeSp: Float,typography: TerminalTypography=TerminalTypography()): TerminalMetrics {
        select(typography)
        paint.typeface = regular
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, context.resources.displayMetrics)
        paint.textScaleX = 1f
        paint.isAntiAlias = true
        paint.isSubpixelText = true
        paint.isLinearText = true
        paint.hinting = Paint.HINTING_OFF
        paint.fontFeatureSettings = "'liga' 0, 'calt' 0, 'kern' 0"
        // Match the glyph to its design advance without rounding the cell to a whole pixel.
        val advance = paint.getRunAdvance("M",0,1,0,1,false,1).coerceAtLeast(1f)
        paint.textScaleX = (paint.textSize*advancePerPx).coerceAtLeast(1f) / advance
        // Use the actual scaled advance so batched text, cursor positions and column edges agree.
        val width = paint.getRunAdvance("M",0,1,0,1,false,1).coerceAtLeast(1f)
        val metrics = paint.fontMetrics
        val naturalHeight=(metrics.descent-metrics.ascent).coerceAtLeast(1f)
        val height=ceil(naturalHeight*typography.lineHeight/100f)
        val extraLeading=(height-ceil(naturalHeight))/2f
        return TerminalMetrics(width,height,-metrics.ascent+extraLeading)
    }
}
