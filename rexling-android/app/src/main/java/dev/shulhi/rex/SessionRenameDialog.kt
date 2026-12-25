package dev.shulhi.rex

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

internal fun sessionNameError(raw: String): String? {
    val name=raw.trim()
    return when {
        name.isEmpty()->"Enter a session name"
        name.codePointCount(0,name.length)>128->"Use at most 128 characters"
        name.any {it.isISOControl()}->"Session names cannot contain control characters"
        else->null
    }
}

@Composable internal fun SessionRenameSheet(target: SessionTarget,enabled: Boolean,onSave: (String)->Unit,onDismiss: ()->Unit,
    hazeState: HazeState?,submitError: String?=null) {
    var value by remember(target.key) {mutableStateOf(TextFieldValue(target.session.label,TextRange(0,target.session.label.length)))}
    val error=sessionNameError(value.text)
    val displayedError=error ?: submitError
    val canSave=enabled && error==null && value.text.trim()!=target.session.label
    val focus=remember {FocusRequester()}
    CompositionLocalProvider(LocalNestedDrawer provides true) {
        SettingsDrawer("Rename session","Cancel renaming session",onDismiss,hazeState,subtitle=target.server.label) {
            Column(Modifier.fillMaxWidth().weight(1f,fill=false).verticalScroll(rememberScrollState())
                    .padding(horizontal=16.dp,vertical=12.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value,{value=it},Modifier.fillMaxWidth().focusRequester(focus),label={Text("Session name")},singleLine=true,
                    enabled=enabled,isError=displayedError!=null,supportingText={displayedError?.let {Text(it)}},
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Done),keyboardActions=KeyboardActions(onDone={if(canSave) onSave(value.text.trim())}))
                LaunchedEffect(target.key) {focus.requestFocus()}
                DrawerActionRow("Save",canSave,onDismiss,{onSave(value.text.trim())})
            }
        }
    }
}
