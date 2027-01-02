package dev.shulhi.rex

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.staticCompositionLocalOf
import dev.chrisbanes.haze.HazeState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest

private val messages=MutableSharedFlow<String>(extraBufferCapacity=1,onBufferOverflow=BufferOverflow.DROP_OLDEST)

internal fun showRexMessage(context: Context,message: String) {
    if(messages.subscriptionCount.value>0) messages.tryEmit(message)
    else Toast.makeText(context,message,Toast.LENGTH_SHORT).show()
}

internal val LocalNoticeHazeEnabled=staticCompositionLocalOf {true}

@Composable internal fun Modifier.noticeBackdrop(haze: HazeState?, tint: Color): Modifier =
    if(haze!=null && LocalNoticeHazeEnabled.current) chromeBlur(haze,tint,opacity=.76f,radius=20.dp,desaturate=false)
    else background(tint)

@Composable internal fun ExpressiveMessageHost(host: SnackbarHostState=remember {SnackbarHostState()},haze: HazeState?=null) {
    val owner=LocalLifecycleOwner.current
    LaunchedEffect(host,owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            messages.collectLatest {host.showSnackbar(it)}
        }
    }
    if(host.currentSnackbarData!=null) Box(Modifier.fillMaxSize()) {
        Popup(alignment=Alignment.TopCenter) {
            SnackbarHost(host,Modifier.statusBarsPadding().padding(12.dp)) {message->
                ExpressiveNoticePill(Modifier, haze) {
                    androidx.compose.material3.Text(message.visuals.message, Modifier.padding(horizontal=16.dp, vertical=6.dp),
                        style=ExpressiveType.group)
                }
            }
        }
    }
}
