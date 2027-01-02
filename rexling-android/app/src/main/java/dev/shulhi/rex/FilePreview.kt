package dev.shulhi.rex

import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer

private const val MiB = 1024 * 1024
private sealed interface Preview {
    data class Image(val drawable: Drawable, val width: Int, val height: Int, val bytes: Long) : Preview
    data class Content(val lines: List<String>, val truncated: Boolean) : Preview
    data class Confirm(val bytes: Long) : Preview
    data class Error(val message: String) : Preview
    data object Binary : Preview
}

internal fun previewText(bytes: ByteArray, truncated: Boolean): String? {
    if ((0 until minOf(bytes.size,8192)).any { bytes[it] == 0.toByte() }) return null
    val input = ByteBuffer.wrap(bytes)
    val output = CharBuffer.allocate(bytes.size)
    val result = Charsets.UTF_8.newDecoder().decode(input,output,!truncated)
    return if(result.isError) null else output.flip().toString()
}

private fun readPreview(file: File, width: Int, height: Int): Preview {
    var originalWidth = 0
    var originalHeight = 0
    val image = try {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
            originalWidth = info.size.width
            originalHeight = info.size.height
            val scale = minOf(1.0,width.toDouble()/originalWidth,height.toDouble()/originalHeight)
            decoder.setTargetSize((originalWidth*scale).toInt().coerceAtLeast(1),(originalHeight*scale).toInt().coerceAtLeast(1))
        }
    } catch (_: ImageDecoder.DecodeException) { null }
    if(image!=null) return Preview.Image(image,originalWidth,originalHeight,file.length())
    val size = minOf(file.length(),2L*MiB).toInt()
    val bytes = ByteArray(size)
    java.io.DataInputStream(file.inputStream().buffered()).use { it.readFully(bytes) }
    val truncated = file.length()>size
    return previewText(bytes,truncated)?.let { Preview.Content(it.lines(),truncated) } ?: Preview.Binary
}

@Composable internal fun FilePreview(target: FileDownloadTarget,downloads: FileDownloads,textSize: Float,
    modifier: Modifier,bottomInset: Dp,onClose: ()->Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(modifier,contentAlignment=Alignment.Center) {
        val density=LocalDensity.current
        val width=with(density){maxWidth.roundToPx()}.coerceAtLeast(1)
        val height=with(density){(maxHeight-bottomInset).roundToPx()}.coerceAtLeast(1)
        var approved by remember(target) {mutableStateOf(false)}
        var preview by remember(target) {mutableStateOf<Preview?>(null)}
        LaunchedEffect(target,width,height,approved) {
            preview=null
            try {
                preview=withContext(Dispatchers.IO) {
                    val file=File.createTempFile("rex-preview-",".part",context.cacheDir)
                    try {
                        downloads.stageFile(target,file,if(approved) 200L*MiB else 25L*MiB)
                        readPreview(file,width,height)
                    } finally { file.delete() }
                }
            } catch(cancel: CancellationException) { throw cancel }
            catch(error: Exception) {
                val size=error.message?.substringAfter("preview_size:","")?.toLongOrNull()
                preview=when {
                    size==null -> Preview.Error(error.localizedMessage ?: "Could not open this file.")
                    size>200L*MiB -> Preview.Binary
                    else -> Preview.Confirm(size)
                }
            }
        }
        val shown=preview
        val viewport=if(shown is Preview.Content) Modifier.fillMaxSize() else Modifier.fillMaxSize().padding(bottom=bottomInset)
        Box(viewport,contentAlignment=Alignment.Center) {
            when(shown) {
                null -> WorkingTile(Modifier.size(36.dp),colors.primary)
                Preview.Binary -> Column(horizontalAlignment=Alignment.CenterHorizontally) {
                    ChromeSymbol(ChromeIcon.FILE,Modifier.size(52.dp),colors.secondary)
                    Text("No preview for this file",fontSize=15.sp)
                }
                is Preview.Error -> Text(shown.message,Modifier.padding(14.dp),fontSize=15.sp)
                is Preview.Confirm -> RexAlertDialog(onDismissRequest=onClose,title={Text("Open ${(shown.bytes+MiB-1)/MiB} MB file?")},
                    text={},confirmButton={TextButton(onClick={approved=true}) { Text("Open") }},
                    dismissButton={TextButton(onClick=onClose) { Text("Cancel") }})
                is Preview.Content -> FileTextLines(shown.lines,shown.truncated,textSize,bottomInset)
                is Preview.Image -> Column(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    var scale by remember(shown) {mutableFloatStateOf(1f)}
                    var offset by remember(shown) {mutableStateOf(Offset.Zero)}
                    val transform=rememberTransformableState { zoom,pan,_ ->
                        scale=(scale*zoom).coerceIn(1f,6f)
                        offset=if(scale==1f) Offset.Zero else Offset(
                            (offset.x+pan.x).coerceIn(-width*(scale-1)/2,width*(scale-1)/2),
                            (offset.y+pan.y).coerceIn(-height*(scale-1)/2,height*(scale-1)/2))
                    }
                    val shape=RoundedCornerShape(12.dp)
                    Box(Modifier.weight(1f,fill=false).aspectRatio(shown.width.toFloat()/shown.height).clip(shape).border(1.dp,colors.outlineVariant,shape)
                        .clipToBounds().pointerInput(shown){detectTapGestures(onDoubleTap={scale=if(scale>1f) 1f else 2f;offset=Offset.Zero})}
                        .transformable(transform,canPan={scale>1f})) {
                        AndroidView(factory={ImageView(it).apply {scaleType=ImageView.ScaleType.FIT_CENTER}},
                            modifier=Modifier.fillMaxSize().graphicsLayer {scaleX=scale;scaleY=scale;translationX=offset.x;translationY=offset.y},
                            update={if(it.drawable!==shown.drawable) {it.setImageDrawable(shown.drawable);(shown.drawable as? Animatable)?.start()}})
                    }
                    Text("${shown.width} × ${shown.height} · ${android.text.format.Formatter.formatShortFileSize(context,shown.bytes)}",
                        Modifier.padding(top=6.dp),fontSize=13.sp,color=colors.secondary)
                }
            }
        }
    }
}

@Composable internal fun FileTextLines(lines: List<String>,truncated: Boolean,textSize: Float,bottomInset: Dp=0.dp) {
    val colors=MaterialTheme.colorScheme
    val density=LocalDensity.current
    val dockLeft=LocalFilesWorkspace.current?.dockLeft?.value
    var paneLeft by remember {mutableFloatStateOf(0f)}
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned {paneLeft=it.positionInRoot().x}) {
        val relativeLeft=dockLeft?.let {with(density) {(it-paneLeft).toDp()}}
        val inset=relativeLeft?.takeIf {it>=0.dp && it<maxWidth/2} ?: DockHorizontalInset
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=inset,end=12.dp,top=6.dp,bottom=bottomInset)) {
                items(lines.size) { index ->
                    Row(Modifier.fillMaxWidth()) {
                        androidx.compose.foundation.text.selection.DisableSelection {
                            Text((index+1).toString(),Modifier.alignByBaseline().widthIn(min=36.dp).padding(end=4.dp),
                                color=colors.secondary,fontSize=12.sp,fontFamily=MonoUi,softWrap=false)
                        }
                        Text(lines[index],Modifier.weight(1f).alignByBaseline(),color=colors.onSurface,fontSize=textSize.sp,
                            lineHeight=(textSize*1.35f).sp,fontFamily=MonoUi)
                    }
                }
                if(truncated) item {Text("Showing the first 2 MB.",Modifier.padding(vertical=12.dp),fontSize=13.sp,color=colors.secondary)}
            }
        }
    }
}
