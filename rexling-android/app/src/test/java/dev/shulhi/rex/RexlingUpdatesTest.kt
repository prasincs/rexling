package dev.shulhi.rex

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RexlingUpdatesTest {
    private val tag = "2026.12.22-build189-6d4d27bd8c"
    private val apk = "Rexling-$tag-arm64-release.apk"
    private val digest = "a".repeat(64)

    private fun release() = JSONObject().put("tag_name", tag).put(
        "assets", JSONArray()
            .put(JSONObject().put("name", "$apk.sha256"))
            .put(JSONObject().put("name", apk).put("digest", "sha256:$digest")),
    )

    @Test fun comparesBuildNumbersEvenForReleasesOnTheSameDate() {
        val update = requireNotNull(RexlingUpdates.parseRelease(release(), 188))
        assertEquals(189, update.build)
        assertEquals("2026.12.22", update.version)
        assertEquals(digest, update.sha256)
        assertEquals("${AppBuildInfo.repository}/releases/download/$tag/$apk", update.downloadUrl)
        assertNull(RexlingUpdates.parseRelease(release(), 189))
        assertNull(RexlingUpdates.parseRelease(release(), 190))
    }

    @Test fun ignoresUnpublishedReleasesAndRequiresTheMatchingApk() {
        assertNull(RexlingUpdates.parseRelease(release().put("draft", true), 188))
        assertNull(RexlingUpdates.parseRelease(release().put("prerelease", true), 188))
        assertThrows(IllegalStateException::class.java) {
            RexlingUpdates.parseRelease(release().put("assets", JSONArray()), 188)
        }
        val noDigest = release()
        noDigest.getJSONArray("assets").getJSONObject(1).remove("digest")
        assertNull(requireNotNull(RexlingUpdates.parseRelease(noDigest, 188)).sha256)
    }
}
