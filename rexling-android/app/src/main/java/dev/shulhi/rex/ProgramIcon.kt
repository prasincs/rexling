package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable internal fun ProgramIcon(program: ProgramIdentity, modifier: Modifier = Modifier, color: Color? = null, background: Color? = null) {
    val dark = LocalTerminalPalette.current.dark
    val key = ProgramCatalog.iconKey(program.executable)
    val resource = when (key) {
        "cua" -> R.drawable.ic_program_cua
        "delta" -> R.drawable.ic_program_delta
        else -> null
    }
    val defaultGlyph = when (program.kind) {
        ProgramKind.CLAUDE -> "claude"
        ProgramKind.CODEX -> "codex"
        ProgramKind.NEOVIM -> "neovim"
        ProgramKind.VIM -> "vim"
        ProgramKind.GIT -> "git"
        ProgramKind.PYTHON -> "python"
        ProgramKind.NODE -> "node"
        ProgramKind.CLOUDFLARE -> "cloudflare"
        ProgramKind.MONITOR -> "top"
        ProgramKind.TERMINAL -> "terminal"
        ProgramKind.SSH, ProgramKind.TMUX -> null
    }
    val programColor = color ?: when(program.kind) {
        ProgramKind.CLAUDE -> Color(if(dark) 0xffe6a28a else 0xffb65f42)
        ProgramKind.NEOVIM, ProgramKind.VIM -> Color(if(dark) 0xff81be79 else 0xff43853d)
        ProgramKind.GIT -> Color(if(dark) 0xfff2876c else 0xffc7462b)
        ProgramKind.PYTHON -> Color(if(dark) 0xff8cbde5 else 0xff326f9f)
        ProgramKind.NODE -> Color(if(dark) 0xff8bc77a else 0xff477b32)
        ProgramKind.CLOUDFLARE -> Color(if(dark) 0xffffb85c else 0xffb85b00)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val preferredTint = if (LocalMonochromeIcons.current) {
        val gray = .2126f * programColor.red + .7152f * programColor.green + .0722f * programColor.blue
        Color(gray, gray, gray, programColor.alpha)
    } else programColor
    val tint = remember(preferredTint, background) {
        if (background == null) preferredTint else Color(TerminalTextColors.readableColor(
            preferredTint.toArgb(), background.toArgb(), minimumContrast = 3.0))
    }
    val iconModifier = modifier.size(16.dp)
    if (program == ProgramIdentity.Files) {
        Icon(painterResource(R.drawable.ic_pane_files), "File browser", iconModifier, tint)
        return
    }
    if (resource != null) {
        Icon(painterResource(resource), program.label, iconModifier, tint)
        return
    }
    val assets = LocalContext.current.assets
    val ink = tint.toArgb()
    val picture = remember(assets, key, defaultGlyph, ink) {
        ProgramTilePicture.loadGlyph(assets, key, ink)
            ?: defaultGlyph?.let { ProgramTilePicture.loadGlyph(assets, it, ink) }
    }
    Canvas(iconModifier.semantics { contentDescription = program.label }) {
        if (picture != null) {
            picture.draw(drawContext.canvas.nativeCanvas, size.width, size.height)
            return@Canvas
        }
        val u=size.width/24f
        fun line(x: Float,y: Float,x2: Float,y2: Float) = drawLine(tint,Offset(x*u,y*u),Offset(x2*u,y2*u),1.8f*u,StrokeCap.Round)
        when(program.kind) {
            ProgramKind.TMUX -> {
                drawRoundRect(tint,Offset(2*u,3*u),Size(20*u,18*u),CornerRadius(2*u),style=Stroke(1.7f*u))
                line(12f,3f,12f,21f);line(12f,12f,22f,12f)
            }
            ProgramKind.SSH -> {
                drawRoundRect(tint,Offset(8*u,10*u),Size(13*u,11*u),CornerRadius(2*u),style=Stroke(1.7f*u))
                drawArc(tint,180f,180f,false,Offset(11*u,3*u),Size(7*u,12*u),style=Stroke(1.7f*u));line(3f,5f,6f,8f);line(6f,8f,3f,11f)
            }
            else -> {line(3f,5f,9f,11f);line(9f,11f,3f,17f);line(12f,18f,21f,18f)}
        }
    }
}
