package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun programStackPaintedWidth(count: Int,framed: Boolean=false): Dp {
    val backTiles=count.coerceIn(1,3)-1
    return if(backTiles==0) {
        if(framed) 34.dp else 22.dp
    } else {
        (if(framed) 32.dp else 21.dp)+(if(framed) 6.dp else 4.dp)*backTiles
    }
}

@Composable internal fun ProgramStack(programs: List<ProgramIdentity>, selected: Int, framed: Boolean=false, fixedSlot: Boolean=false,floatingShadow: Boolean=false,highlighted: Boolean=false,
    frontOutline: Color?=null, leadingSlotWidth: Dp?=null,unreadTag: String?=null,
    unreadOutline: Color=MaterialTheme.colorScheme.surface) {
    val floatingShape=RoundedCornerShape(5.dp)
    val tileShadow=if(floatingShadow) Modifier.shadow(4.dp,floatingShape,clip=false) else Modifier
    val tileHighlight=if(highlighted) Modifier.border(1.dp,MaterialTheme.colorScheme.primary,floatingShape) else Modifier
    val items=programs.ifEmpty {listOf(ProgramIdentity.Terminal)}
    val front=selected.coerceIn(items.indices)
    val others=(1 until minOf(items.size,3)).map {(front+it)%items.size}
    val active=items[front]
    val frontY=if(framed) 4.dp else 3.5.dp
    val step=if(framed) 6.dp else 4.dp
    val slotWidth=leadingSlotWidth ?: ((if(framed) 40.dp else 28.dp)+step*if(fixedSlot) 2 else others.size)
    val paintedWidth=programStackPaintedWidth(items.size,framed)
    val start=if(fixedSlot) (slotWidth-paintedWidth)/2 else 0.dp
    val frontWidth=if(framed) 34.dp else 22.dp
    val frontHeight=if(framed) 27.dp else 18.dp
    Box(Modifier.size(slotWidth,if(framed) 35.dp else 25.dp)) {
        Box(Modifier.matchParentSize()
            .clearAndSetSemantics {contentDescription=active.label+(if(items.size>1) ", ${items.size} panes" else "")}) {
            for((layer,index) in others.reversed().withIndex()) {
                val shift=step*(others.size-layer)
                PaneProgramTile(items[index],Modifier.offset(x=start+shift,y=frontY+1.dp)
                    .size(if(framed) 32.dp else 21.dp,if(framed) 25.dp else 16.dp).then(tileShadow),framed,3f+(others.size-layer-1)*3f)
            }
            PaneProgramTile(active,Modifier.offset(x=start,y=frontY)
                .size(frontWidth,frontHeight).then(tileShadow).then(tileHighlight),framed,
                rotation=if(others.isNotEmpty()) -6f else 0f,outline=frontOutline)
        }
        if(unreadTag!=null) {
            Box(Modifier.offset(x=start,y=frontY).size(frontWidth,frontHeight)) {
                UnreadDot(unreadTag,unreadOutline,yOffset=(-7.5).dp)
            }
        }
    }
}

@Composable internal fun PaneProgramTile(program: ProgramIdentity, modifier: Modifier, large: Boolean,rotation: Float,outline: Color?=null) {
    if(program.pending) {
        val shape=RoundedCornerShape(if(large) 7.dp else 5.dp)
        Box(modifier.graphicsLayer {rotationZ=rotation}.clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp,MaterialTheme.colorScheme.outline.copy(alpha=.5f),shape))
        return
    }
    val catalog=ProgramCatalog.tile(program.executable) ?: when(program.kind) {
        ProgramKind.CLAUDE -> "claude_code"
        ProgramKind.CODEX -> "codex"
        ProgramKind.NEOVIM -> "neovim"
        ProgramKind.VIM -> "vim"
        ProgramKind.GIT -> "git"
        ProgramKind.PYTHON -> "python"
        ProgramKind.NODE -> "node"
        ProgramKind.CLOUDFLARE -> "cloudflare"
        ProgramKind.TERMINAL -> "shell"
        ProgramKind.MONITOR -> if(program.executable=="btop") "btop" else "htop"
        else -> null
    }
    if(catalog!=null) {
        val assets=LocalContext.current.assets
        // Never parse the tile catalog on the main thread: draw nothing for the frame or two until it's ready.
        // The state is keyed on the tile name, so a pane whose program changes (shell -> claude) redraws.
        val state=remember(assets,catalog) {mutableStateOf(ProgramTilePicture.cached(catalog))}
        if(state.value==null) LaunchedEffect(state) {state.value=withContext(Dispatchers.Default) {ProgramTilePicture.load(assets,catalog)}}
        val picture=state.value
        val outlineArgb=outline?.toArgb()
        Canvas(modifier) {picture?.draw(drawContext.canvas.nativeCanvas,size.width,size.height,rotation,outlineArgb)}
        return
    }
    val dark=LocalTerminalPalette.current.dark
    val colors=when(program.kind) {
        ProgramKind.CLAUDE -> listOf(0xffffb27b,0xffee743f,0xffcb4f28)
        ProgramKind.NEOVIM,ProgramKind.VIM -> listOf(0xff8dc492,0xff4a9760,0xff296f48)
        ProgramKind.GIT -> listOf(0xffffa485,0xffdb6544,0xffad3e2d)
        ProgramKind.PYTHON -> listOf(0xff93bfe6,0xff4f8ec4,0xff305e92)
        ProgramKind.NODE -> listOf(0xffa6ce91,0xff6aa057,0xff3c7138)
        ProgramKind.TMUX -> listOf(0xffc1b6e3,0xff9183bb,0xff645487)
        ProgramKind.MONITOR -> listOf(0xff9ed8d8,0xff5da4ae,0xff326b81)
        else -> if(dark) listOf(0xff65788f,0xff3f5067,0xff253347) else listOf(0xffffffff,0xfff0f3f7,0xffd3dbe6)
    }.map {Color(it)}
    val neutral=program.kind in listOf(ProgramKind.CODEX,ProgramKind.TERMINAL,ProgramKind.SSH)
    val ink=if(neutral && !dark) Color(0xff323e50) else Color.White
    val radius=if(large) 7.dp else 5.dp
    val shape=RoundedCornerShape(radius)
    val reflection=Brush.verticalGradient(0f to Color.White.copy(alpha=.34f),.22f to Color.White.copy(alpha=.08f),
        .5f to Color.Transparent,1f to Color.Black.copy(alpha=.06f))
    Box(modifier.graphicsLayer {rotationZ=rotation}.shadow(if(large) 3.dp else 1.dp,shape).clip(shape)
        .background(Brush.verticalGradient(colors)).background(reflection)
        .border(1.dp,Color.White.copy(alpha=if(dark) .85f else 1f),shape)
        .drawWithContent {
            drawContent()
            val inset=1.5.dp.toPx()
            drawRoundRect(Brush.verticalGradient(if(outline!=null) listOf(outline,outline)
                else listOf(Color.White.copy(alpha=.65f),Color.White.copy(alpha=.05f))),
                Offset(inset,inset),Size((size.width-inset*2).coerceAtLeast(0f),(size.height-inset*2).coerceAtLeast(0f)),
                CornerRadius((radius.toPx()-inset).coerceAtLeast(0f)),style=Stroke(.65.dp.toPx()))
        },contentAlignment=Alignment.Center) {
        ProgramIcon(program,Modifier.size(if(large) 19.dp else 13.dp),ink)
    }
}
