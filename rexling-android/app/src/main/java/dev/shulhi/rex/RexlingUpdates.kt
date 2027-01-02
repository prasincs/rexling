package dev.shulhi.rex

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.coroutineContext

internal data class RexlingUpdate(
    val build: Int,
    val version: String,
    val tag: String,
    val fileName: String,
    val sha256: String?,
) {
    val releaseUrl get() = "${AppBuildInfo.repository}/releases/tag/$tag"
    val downloadUrl get() = "${AppBuildInfo.repository}/releases/download/$tag/$fileName"
}

internal object RexlingUpdates {
    private val releaseTag = Regex("""(\d{4}\.\d{2}\.\d{2})-build(\d+)-([0-9a-f]{10})""")
    private val sha256Pattern = Regex("[0-9a-fA-F]{64}")
    private const val latestRelease = "https://api.github.com/repos/shulhi/rexling/releases/latest"
    private const val maxApkBytes = 128L * 1024 * 1024

    // Fork: latestRelease is upstream's release feed, whose APKs have another app id and signing
    // key. Until this is retargeted at the fork's fork-* releases, the check does not contact it.
    internal const val enabled = false

    suspend fun check(installedBuild: Int): RexlingUpdate? = withContext(Dispatchers.IO) {
        check(enabled) { "Update checks are off in this fork. Builds come from the self-hosted update server." }
        parseRelease(JSONObject(readText(latestRelease, 512 * 1024)), installedBuild)
    }

    internal fun parseRelease(release: JSONObject, installedBuild: Int): RexlingUpdate? {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val tag = release.optString("tag_name")
        val match = releaseTag.matchEntire(tag) ?: error("GitHub returned an unrecognized Rexling release.")
        val (version, buildNumber) = match.destructured
        val build = buildNumber.toIntOrNull() ?: error("GitHub returned an invalid build number.")
        if (build <= installedBuild) return null

        val name = "Rexling-$tag-arm64-release.apk"
        val assets = release.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name") == name }
            ?: error("This release is missing its Android APK.")
        val digest = apk.optString("digest").removePrefix("sha256:")
            .takeIf(sha256Pattern::matches)?.lowercase()
        return RexlingUpdate(build, version, tag, name, digest)
    }

    suspend fun download(context: Context, update: RexlingUpdate): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "rexling-updates")
        check(directory.isDirectory || directory.mkdirs()) { "Couldn’t open the update cache." }
        val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        directory.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.delete() }
        val apk = File.createTempFile("rexling-${update.build}-", ".apk", directory)
        var ready = false
        try {
            val expected = update.sha256 ?: readText("${update.downloadUrl}.sha256", 4096).trim()
                .split(Regex("\\s+"), limit = 2)
                .takeIf { it.size == 2 && it[1].removePrefix("*") == update.fileName }
                ?.first()?.takeIf(sha256Pattern::matches)?.lowercase()
                ?: error("The release is missing a valid APK checksum.")
            val digest = MessageDigest.getInstance("SHA-256")
            val scope = coroutineContext
            read(update.downloadUrl) { input ->
                apk.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        scope.ensureActive()
                        val size = input.read(buffer)
                        if (size == -1) break
                        total += size
                        check(total <= maxApkBytes) { "The update is larger than expected." }
                        digest.update(buffer, 0, size)
                        output.write(buffer, 0, size)
                    }
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(actual == expected) { "The downloaded APK failed its checksum." }
            verifyPackage(context, apk, update.build)
            ready = true
            apk
        } finally {
            if (!ready) apk.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, apk: File, build: Int) {
        val manager = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = manager.getPackageInfo(context.packageName, flags)
        val update = manager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error("Android couldn’t read the downloaded APK.")
        check(update.packageName == context.packageName && update.longVersionCode == build.toLong() &&
            update.longVersionCode > installed.longVersionCode) {
            "The downloaded APK doesn’t match this Rexling update."
        }
        val signers = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        check(signers.isNotEmpty() && signers == update.signingInfo?.apkContentsSigners.orEmpty().toSet()) {
            "The update’s signing key differs from the installed app."
        }
    }

    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    private fun readText(url: String, limit: Int): String = read(url) {
        val bytes = ByteArray(limit + 1)
        var length = 0
        while (length < bytes.size) {
            val count = it.read(bytes, length, bytes.size - length)
            if (count == -1) break
            length += count
        }
        check(length <= limit) { "GitHub’s update response is larger than expected." }
        String(bytes, 0, length, Charsets.UTF_8)
    }

    private fun <T> read(url: String, body: (InputStream) -> T): T {
        val connection = URL(url).openConnection() as HttpsURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", "Rexling")
        try {
            if (connection.responseCode != 200) {
                throw IOException("GitHub returned HTTP ${connection.responseCode}.")
            }
            return connection.inputStream.use(body)
        } finally {
            connection.disconnect()
        }
    }
}
