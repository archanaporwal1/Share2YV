package `in`.share.yourview

import `in`.share.yourview.data.PinParser
import `in`.share.yourview.network.UpdateCheckResult
import `in`.share.yourview.network.UpdateChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `extractPin parses yourview share and sharing URLs`() {
        assertEquals("YV84K2", PinParser.extractPin("https://yourview.in/share/?pin=yv84k2"))
        assertEquals("AB12CD", PinParser.extractPin("https://yourview.in/sharing/?foo=1&pin=ab12cd"))
        assertEquals("ZX90QW", PinParser.extractPin("zx90qw"))
        assertNull(PinParser.extractPin("https://yourview.in/share/?pin=123"))
        assertTrue(PinParser.isValidPin("YV84K2"))
    }

    @Test
    fun `extractGitHubRepo extracts owner and repo from release manifest URL`() {
        assertEquals(
            "owner/share2yv",
            UpdateChecker.extractGitHubRepo(
                "https://github.com/owner/share2yv/releases/latest/download/version.json"
            )
        )
        assertNull(UpdateChecker.extractGitHubRepo("https://yourview.in/share/share2yv-version.json"))
    }

    @Test
    fun `isNewerVersion handles both versionCode and semver bumps`() {
        assertTrue(UpdateChecker.isNewerVersion(3, "1.1.0", 2, "1.1.0"))
        assertTrue(UpdateChecker.isNewerVersion(2, "1.1.1", 2, "1.1.0"))
        assertTrue(UpdateChecker.isNewerVersion(0, "1.2.0", 2, "1.1.0"))
        assertFalse(UpdateChecker.isNewerVersion(2, "1.1.0", 2, "1.1.0"))
        assertFalse(UpdateChecker.isNewerVersion(1, "1.0.9", 2, "1.1.0"))
    }

    @Test
    fun `parseGitHubReleaseJson detects signed apk asset and release tag`() {
        val payload = """
            {
              "tag_name": "v1.1.1-b3",
              "draft": false,
              "body": "Fixed multi-document capture.\nAdded update push alerts.",
              "assets": [
                {
                  "name": "Share2YV-v1.1.1-signed.apk",
                  "browser_download_url": "https://github.com/owner/repo/releases/download/v1.1.1-b3/Share2YV-v1.1.1-signed.apk"
                },
                {
                  "name": "version.json",
                  "browser_download_url": "https://github.com/owner/repo/releases/download/v1.1.1-b3/version.json"
                }
              ]
            }
        """.trimIndent()

        val result = UpdateChecker.parseGitHubReleaseJson(payload, currentCode = 2, currentName = "1.1.0")
        assertTrue(result is UpdateCheckResult.UpdateAvailable)
        val info = (result as UpdateCheckResult.UpdateAvailable).info
        assertEquals(3, info.versionCode)
        assertEquals("1.1.1", info.versionName)
        assertTrue(info.apkUrl.endsWith("Share2YV-v1.1.1-signed.apk"))
    }

    @Test
    fun `parseManifestJson detects newer versionCode and reports up to date otherwise`() {
        val newerManifest = """
            {
              "versionCode": 4,
              "versionName": "1.1.2",
              "apkUrl": "https://github.com/owner/repo/releases/download/v1.1.2-b4/Share2YV-v1.1.2-signed.apk",
              "releaseNotes": "Push update notifications enabled.",
              "mandatory": false
            }
        """.trimIndent()

        val newerResult = UpdateChecker.parseManifestJson(newerManifest, currentCode = 2, currentName = "1.1.0")
        assertTrue(newerResult is UpdateCheckResult.UpdateAvailable)
        assertEquals(4, (newerResult as UpdateCheckResult.UpdateAvailable).info.versionCode)

        val sameResult = UpdateChecker.parseManifestJson(newerManifest, currentCode = 4, currentName = "1.1.2")
        assertTrue(sameResult is UpdateCheckResult.UpToDate)
    }

    @Test
    fun `blobDownloaderBridge script includes observer reattach, login visibility keepalive, and safe escaping`() {
        val js = `in`.share.yourview.webview.BlobDownloaderBridge.BRIDGE_JS_SCRIPT
        assertTrue(js.contains("__yvEnsureBridgeObservers"))
        assertTrue(js.contains("isLoggedInWorkspacePresent"))
        assertTrue(js.contains("data-yv-role"))
        assertTrue(js.contains("data-yv-nav-row"))
        assertTrue(js.contains("isActiveDrawerCandidate"))
        assertTrue(js.contains("hasVisibleOverlayModal"))
        assertTrue(js.contains("white-space: pre-wrap"))
        assertTrue(js.contains("syncNativeBackButton"))
        assertTrue(js.contains("fitMainMessageRows"))
        assertTrue(js.contains("clampFloatingMenus"))
        assertTrue(js.contains("openExternalUrl"))
        assertTrue(js.contains("ResizeObserver"))
        assertTrue(js.contains("window.__yvShowChatList"))

        val escapedCall = `in`.share.yourview.webview.BlobDownloaderBridge.buildBridgeCallForUrl(
            "blob:https://web.whatsapp.com/123",
            "report 'final'.pdf",
            "application/pdf"
        )
        assertTrue(escapedCall.contains("report \\'final\\'.pdf"))
    }
}
