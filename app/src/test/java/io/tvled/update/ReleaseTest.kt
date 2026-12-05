package io.tvled.update

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class ReleaseTest {
    private fun release(tag: String = "v1.0.3", name: String = "TV-LED.apk", url: String? = null, size: Long = 1_200_000) =
        JSONObject().put("tag_name", tag).put(
            "assets",
            org.json.JSONArray().put(
                JSONObject().put("name", name).put("size", size).put("digest", "sha256:abc")
                    .put("browser_download_url", url ?: "https://github.com/adolfaka/tv-led/releases/download/$tag/$name"),
            ),
        )

    @Test fun versionWithoutV() = assertEquals("1.0.3", Updates.releaseVersion(release()))

    @Test(expected = IOException::class)
    fun noTag() { Updates.releaseVersion(release(tag = "")) }

    @Test fun apkFromThisRepository() {
        val apk = Updates.releaseApk(release())
        assertEquals(1_200_000, apk.size)
        assertEquals("sha256:abc", apk.digest)
    }

    @Test(expected = IOException::class)
    fun noApkInRelease() { Updates.releaseApk(release(name = "Other.apk")) }

    @Test(expected = IOException::class)
    fun apkFromElsewhere() { Updates.releaseApk(release(url = "https://example.com/TV-LED.apk")) }

    @Test(expected = IOException::class)
    fun apkFromAFork() { Updates.releaseApk(release(url = "https://github.com/someone/tv-led/releases/download/v1.0.3/TV-LED.apk")) }

    @Test(expected = IOException::class)
    fun hugeApk() { Updates.releaseApk(release(size = 500L shl 20)) }

    @Test(expected = IOException::class)
    fun emptyApk() { Updates.releaseApk(release(size = 0)) }
}
