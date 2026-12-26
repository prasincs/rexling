package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A tap or hold repeats until cancelled. A press delay opts into sending on touch-down. */
internal fun Modifier.repeatKey(enabled: Boolean,target: String,repeatIntervalMillis: Long=65,
    pressRepeatDelayMillis: Long?=null,onKey: ()->Unit,
): Modifier=composed {
    val scope=rememberCoroutineScope();val configuration=LocalViewConfiguration.current
    val haptics=LocalHapticFeedback.current
    val latest by rememberUpdatedState(onKey)
    var pressed by remember {mutableStateOf(false)}
    background(if(pressed) MaterialTheme.colorScheme.primary.copy(alpha=.16f) else Color.Transparent)
        .semantics {role=Role.Button;if(enabled) onClick {latest();true} else disabled()}
        .pointerInput(enabled,target,repeatIntervalMillis,pressRepeatDelayMillis) {
            if(!enabled) return@pointerInput
            awaitEachGesture {
                val down=awaitFirstDown();down.consume();pressed=true
                val send=latest // Freeze this gesture's target even before recomposition cancels it.
                var repeated=pressRepeatDelayMillis!=null
                var moved=false
                if(repeated) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    send()
                }
                val job=scope.launch {
                    delay(pressRepeatDelayMillis ?: configuration.longPressTimeoutMillis)
                    repeated=true
                    while(isActive) {send();delay(repeatIntervalMillis)}
                }
                try {
                    while(true) {
                        val change=awaitPointerEvent().changes.firstOrNull {it.id==down.id} ?: break
                        if(change.isConsumed) break
                        if(pressRepeatDelayMillis==null &&
                            (abs(change.position.x-down.position.x)>configuration.touchSlop ||
                                abs(change.position.y-down.position.y)>configuration.touchSlop)) {
                            moved=true;pressed=false;job.cancel()
                        }
                        if(!change.pressed) {
                            job.cancel()
                            if(!moved && !repeated && change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()) send()
                            change.consume();break
                        }
                        if(pressRepeatDelayMillis!=null) change.consume()
                    }
                } finally {job.cancel();pressed=false}
            }
        }
}
