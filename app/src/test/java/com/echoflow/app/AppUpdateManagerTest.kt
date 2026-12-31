package com.echoflow.app

import com.echoflow.app.data.update.AppUpdateManager
import com.echoflow.app.data.update.UpdateInfo
import com.echoflow.app.data.update.VersionComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun versionComparatorHandlesPrefixesAndMultiDigitSegments() {
        assertTrue(VersionComparator.isNewer("v2.1.1", "2.1.0"))
        assertTrue(VersionComparator.isNewer("2.10.0", "2.2.9"))
        assertTrue(VersionComparator.isNewer("3.0", "2.9.9"))
        assertFalse(VersionComparator.isNewer("2.1.0", "v2.1.0"))
        assertFalse(VersionComparator.isNewer("2.0.9", "2.1.0"))
        assertTrue(VersionComparator.isNewer("2.1.1", "2.1.1", remoteCode = 31, currentCode = 30))
        assertFalse(VersionComparator.isNewer("2.1.1", "2.1.1", remoteCode = 30, currentCode = 30))
    }

    @Test
    fun parseLatestJsonExtractsAllFields() {
        val raw = """
            {
              "versionName": "v2.1.1",
              "versionCode": 30,
              "title": "EchoFlow v2.1.1",
              "notes": "- 新增应用内检查更新",
              "apkUrl": "https://github.com/erenyeagerfreedo-eng/EchoFlow/releases/download/v2.1.1/EchoFlow-v2.1.1.apk",
              "sizeBytes": 329144760,
              "mirrorPrefixes": ["https://gh.catmak.name/", "https://ghproxy.net"],
              "publishedAt": "2026-12-31T13:00:00Z"
            }
        """.trimIndent()
        val info = AppUpdateManager.parseLatestJson(raw)
        assertNotNull(info)
        info!!
        assertEquals("2.1.1", info.versionName)
        assertEquals(30, info.versionCode)
        assertEquals(329144760L, info.sizeBytes)
        assertEquals(2, info.mirrorPrefixes.size)
        assertEquals(2, info.modelMirrors.size)
        assertTrue(info.notes.contains("检查更新"))
    }

    @Test
    fun parseLatestJsonReadsOptionalModelMirrors() {
        val raw = """
            {
              "versionName": "2.2.0",
              "versionCode": 31,
              "apkUrl": "https://github.com/erenyeagerfreedo-eng/EchoFlow/releases/download/v2.2.0/EchoFlow-v2.2.0.apk",
              "mirrorPrefixes": ["https://a.example/"],
              "modelMirrors": ["https://m.example/"]
            }
        """.trimIndent()
        val info = AppUpdateManager.parseLatestJson(raw)!!
        assertEquals(listOf("https://a.example/"), info.mirrorPrefixes)
        assertEquals(listOf("https://m.example/"), info.modelMirrors)
    }

    @Test
    fun parseLatestJsonReturnsNullForInvalidInput() {
        assertNull(AppUpdateManager.parseLatestJson("not-json"))
        assertNull(AppUpdateManager.parseLatestJson("""{"versionName":"2.1.1"}"""))
    }

    @Test
    fun parseGithubReleaseJsonPicksApkAsset() {
        val raw = """
            {
              "tag_name": "v2.2.0",
              "name": "EchoFlow v2.2.0",
              "body": "Release notes here",
              "published_at": "2027-01-02T00:00:00Z",
              "assets": [
                { "name": "checksums.txt", "browser_download_url": "https://example.com/c.txt", "size": 120 },
                { "name": "EchoFlow-v2.2.0.apk", "browser_download_url": "https://github.com/erenyeagerfreedo-eng/EchoFlow/releases/download/v2.2.0/EchoFlow-v2.2.0.apk", "size": 330000000 }
              ]
            }
        """.trimIndent()
        val info = AppUpdateManager.parseGithubReleaseJson(raw)
        assertNotNull(info)
        info!!
        assertEquals("2.2.0", info.versionName)
        assertEquals(330000000L, info.sizeBytes)
        assertTrue(info.apkUrl.endsWith("EchoFlow-v2.2.0.apk"))
    }

    @Test
    fun buildDownloadCandidatesNormalizesSlashesAndDeduplicates() {
        val apk = "https://github.com/erenyeagerfreedo-eng/EchoFlow/releases/download/v2.1.1/EchoFlow-v2.1.1.apk"
        val info = UpdateInfo(
            versionName = "2.1.1",
            apkUrl = apk,
            mirrorPrefixes = listOf("https://gh.catmak.name/", "https://gh.catmak.name", "https://ghproxy.net")
        )
        val candidates = AppUpdateManager.buildDownloadCandidates(info)
        assertEquals(
            listOf(
                "https://gh.catmak.name/$apk",
                "https://ghproxy.net/$apk",
                apk
            ),
            candidates
        )
    }

    @Test
    fun selectNewestPicksHighestVersionAcrossStaleProxyAndRealtimeSource() {
        val stale = UpdateInfo(versionName = "2.2.4", versionCode = 35, apkUrl = "https://example.com/224.apk")
        val fresh = UpdateInfo(versionName = "2.2.5", versionCode = 36, apkUrl = "https://example.com/225.apk")
        val sameCodeNewer = UpdateInfo(versionName = "2.2.5", versionCode = 37, apkUrl = "https://example.com/225b.apk")
        assertEquals(fresh, AppUpdateManager.selectNewest(listOf(stale, fresh)))
        assertEquals(fresh, AppUpdateManager.selectNewest(listOf(fresh, stale)))
        assertEquals(sameCodeNewer, AppUpdateManager.selectNewest(listOf(stale, fresh, sameCodeNewer)))
        assertNull(AppUpdateManager.selectNewest(emptyList()))
    }
}
