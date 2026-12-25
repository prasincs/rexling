package dev.shulhi.rex

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

internal data class AppBuildInfo(val version: String,val number: Int,val type: String,val revision: String,val modified: Boolean) {
    val commit: String get()=revision+if(modified) " (local changes)" else ""
    val description: String get()="Rexling $version (build $number)\n$type · $commit"
    companion object {
        val current get()=AppBuildInfo(BuildConfig.VERSION_NAME,BuildConfig.VERSION_CODE,BuildConfig.BUILD_TYPE,BuildConfig.GIT_REVISION,BuildConfig.LOCAL_CHANGES)
        const val repository="https://github.com/shulhi/rexling"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AboutSheet(hazeState: dev.chrisbanes.haze.HazeState?=null,onClose: ()->Unit) {
    val context=LocalContext.current
    val uri=LocalUriHandler.current
    SettingsDrawer("About","Close about",onClose,hazeState,scrollUnderHeader=true) {
        AboutContent(AppBuildInfo.current,onClose,onCopy={text->
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Rexling build",text))
        },onOpen={url->
            runCatching {uri.openUri(url)}.onFailure {Toast.makeText(context,"No browser available",Toast.LENGTH_SHORT).show()}
        },showHeader=false,updates={ AboutUpdates() })
    }
}

@Composable internal fun AboutContent(info: AppBuildInfo,onClose: ()->Unit,onCopy: (String)->Unit,onOpen: (String)->Unit,showHeader: Boolean=true,updates: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().heightIn(max=600.dp).settingsVerticalScroll().padding(horizontal=16.dp).padding(top=8.dp,bottom=12.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        if(showHeader) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("About",Modifier.weight(1f),style=SettingsType.title)
            ChromeButton(ChromeIcon.CLOSE,"Close about",onClick=onClose)
        }
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Image(painterResource(R.drawable.rexlink_dinosaur),contentDescription=null,
                modifier=Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(4.dp))
            Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.app_name),style=SettingsType.title)
                Text(stringResource(R.string.app_subtitle),style=SettingsType.row,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha=.45f)).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            BuildInfoRow("Version",info.version)
            BuildInfoRow("Build","${info.number} · ${info.type}")
            BuildInfoRow("Commit",info.commit)
        }
        updates()
        OutlinedButton(onClick={onCopy(info.description)}) {ChromeSymbol(ChromeIcon.COPY,Modifier.size(16.dp));Spacer(Modifier.width(8.dp));Text("Copy build info")}
        Column {
            TextButton(onClick={onOpen(AppBuildInfo.repository)}) {Text("Source code on GitHub")}
            TextButton(onClick={onOpen("${AppBuildInfo.repository}/blob/main/LICENSE")}) {Text("Apache License 2.0")}
            TextButton(onClick={onOpen("${AppBuildInfo.repository}/blob/main/THIRD_PARTY_NOTICES.md")}) {Text("Open-source notices")}
        }
        Text("Built with Kotlin, Jetpack Compose, Rust and libghostty-vt.",style=SettingsType.row,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Provided on a best-effort basis, without warranty.",style=SettingsType.row,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable private fun BuildInfoRow(label: String,value: String) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalAlignment=Alignment.Top) {
        Text(label,Modifier.width(64.dp),style=SettingsType.row,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value,style=SettingsType.row)
    }
}


@Composable private fun AboutUpdates() {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<RexlingUpdate?>(null) }
    var apk by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun openInstaller(file: File) {
        try {
            RexlingUpdates.install(context, file)
            message = "Confirm the update in Android’s installer."
        } catch (error: Exception) {
            message = error.message ?: "Couldn’t open Android’s installer."
        }
    }

    val allowInstall = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val file = apk
        if (file != null && context.packageManager.canRequestPackageInstalls()) openInstaller(file)
        else message = "Allow installs from Rexling to continue."
    }

    fun offerInstall(file: File) {
        if (context.packageManager.canRequestPackageInstalls()) {
            openInstaller(file)
        } else {
            message = "Allow installs from Rexling to continue."
            try {
                allowInstall.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            } catch (error: Exception) {
                message = error.message ?: "Couldn’t open Android’s install settings."
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedButton(enabled = !busy, onClick = {
            busy = true
            message = "Checking GitHub…"
            update = null
            apk = null
            scope.launch {
                try {
                    update = RexlingUpdates.check(BuildConfig.VERSION_CODE)
                    message = update?.let { "Rexling ${it.version}, build ${it.build}, is available." }
                        ?: "Rexling is up to date."
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    message = error.message ?: "Couldn’t check for updates."
                } finally {
                    busy = false
                }
            }
        }) { Text("Check for updates") }

        update?.let { release ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    val cached = apk?.takeIf { it.isFile }
                    if (cached != null) {
                        offerInstall(cached)
                    } else {
                        busy = true
                        message = "Downloading and verifying update…"
                        scope.launch {
                            try {
                                val file = RexlingUpdates.download(context, release)
                                apk = file
                                offerInstall(file)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                message = error.message ?: "Couldn’t download the update."
                            } finally {
                                busy = false
                            }
                        }
                    }
                }) { Text(if (apk == null) "Download and install" else "Install update") }
                TextButton(onClick = {
                    runCatching { uri.openUri(release.releaseUrl) }.onFailure { message = "No browser available." }
                }) { Text("Release notes") }
            }
        }
        message?.let { Text(it, style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
