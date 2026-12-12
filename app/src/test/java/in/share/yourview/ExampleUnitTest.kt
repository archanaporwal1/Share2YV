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
    fun `blobDownloaderBridge script includes observer reattach, login visibility keepalive, drawer and search fixes`() {
        val js = `in`.share.yourview.webview.BlobDownloaderBridge.BRIDGE_JS_SCRIPT
        assertTrue(js.contains("__yvEnsureBridgeObservers"))
        assertTrue(js.contains("isLoggedInWorkspacePresent"))
        assertTrue(js.contains("data-yv-role"))
        assertTrue(js.contains("data-yv-nav-row"))
        assertTrue(js.contains("isActiveDrawerCandidate"))
        assertTrue(js.contains("isPortalOrEmptyMount"))
        assertTrue(js.contains("detectNestedRightDrawers"))
        assertTrue(js.contains("ensureOpaqueDrawerSurface"))
        assertTrue(js.contains("__yvLastMainSignature"))
        assertTrue(js.contains("hasVisibleOverlayModal"))
        assertTrue(js.contains("white-space: pre-wrap"))
        assertTrue(js.contains("syncNativeBackButton"))
        assertTrue(js.contains("fitMainMessageRows"))
        assertTrue(js.contains("clampFloatingMenus"))
        assertTrue(js.contains("marginLeft"))
        assertTrue(js.contains("openExternalUrl"))
        assertTrue(js.contains("ResizeObserver"))
        assertTrue(js.contains("window.__yvShowChatList"))
        assertTrue(js.contains("onSessionStorageSnapshot"))
        assertTrue(js.contains("onSessionStorageCleared"))
        assertTrue(js.contains("hasAuthLocalStorageKeys"))
        assertTrue(js.contains("window.__yvCaptureSessionSnapshot"))
        assertTrue(js.contains("hasStrongIdleSplashText"))
        assertTrue(js.contains("hasQuickActionHome"))
        assertTrue(js.contains("hasRealDrawerControls"))
        assertTrue(js.contains("hasHorizontalSiblingColumn"))
        assertTrue(js.contains("scheduleClearedCheck"))
        assertTrue(js.contains("__yvInLayoutUpdate"))
        assertTrue(js.contains("data-yv-has-nav"))
        assertTrue(js.contains("data-yv-nav-root"))
        assertTrue(js.contains("data-yv-main-header"))
        assertTrue(js.contains("isElementVisibleInViewport"))
        assertTrue(js.contains("__yvPreferSubOverMain"))
        assertTrue(js.contains("__yvLastNotifiedLayoutKey"))
        assertTrue(js.contains("takeRecords"))

        val escapedCall = `in`.share.yourview.webview.BlobDownloaderBridge.buildBridgeCallForUrl(
            "blob:https://web.whatsapp.com/123",
            "report 'final'.pdf",
            "application/pdf"
        )
        assertTrue(escapedCall.contains("report \\'final\\'.pdf"))

        val docStartScript = `in`.share.yourview.webview.BlobDownloaderBridge.buildDocumentStartLocalStorageScript(
            mapOf("WASecretBundle" to "{\"key\":\"abc\"}", "WALangPref" to "\"en\"")
        )
        assertTrue(docStartScript.contains("WASecretBundle"))
        assertTrue(docStartScript.contains("window.localStorage.setItem"))
    }

    @Test
    fun `resolveAcceptedMimeTypes normalizes comma-separated WhatsApp MIME types and extensions`() {
        val mimes = `in`.share.yourview.ui.resolveAcceptedMimeTypes(
            arrayOf("image/*, video/mp4", ".pdf", ".docx", "webp")
        )
        assertTrue(mimes.contains("image/*"))
        assertTrue(mimes.contains("video/mp4"))
        assertTrue(mimes.contains("application/pdf"))
        assertTrue(mimes.contains("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertTrue(mimes.contains("image/webp"))
    }

    @Test
    fun `sessionCacheStore persists cookies and localStorage across restarts and prevents unauthenticated overwrite`() {
        val tempDir = java.nio.file.Files.createTempDirectory("wa_session_test").toFile()
        try {
            val testCipher = object : `in`.share.yourview.data.SessionPayloadCipher {
                override fun encrypt(plaintext: String): String =
                    java.util.Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))

                override fun decrypt(encoded: String): String? =
                    runCatching {
                        String(java.util.Base64.getDecoder().decode(encoded), Charsets.UTF_8)
                    }.getOrNull()
            }

            val store1 = `in`.share.yourview.data.WhatsAppSessionCacheStore(tempDir, testCipher)
            store1.setLastSelectedAccount(2)
            store1.saveFromCapture(
                slot = 2,
                cookiesByUrl = mapOf("https://web.whatsapp.com" to "wa_ul=abc123; __Host-wa=xyz"),
                localStorageJson = """{"WASecretBundle":"{\"k\":\"v\"}","WABrowserId":"\"id1\""}""",
                isLoggedIn = true,
                nowEpochMs = 1000L
            )

            // Transient unauthenticated capture must NOT erase authenticated localStorage
            store1.saveFromCapture(
                slot = 2,
                cookiesByUrl = emptyMap(),
                localStorageJson = """{"WABrowserId":"\"fresh-empty\""}""",
                isLoggedIn = false,
                nowEpochMs = 2000L
            )

            // Simulate app restart with a brand new WhatsAppSessionCacheStore instance
            val store2 = `in`.share.yourview.data.WhatsAppSessionCacheStore(tempDir, testCipher)
            assertEquals(2, store2.getLastSelectedAccount())
            assertTrue(store2.hasSavedSession(2))
            val restored = store2.loadSnapshot(2)!!
            assertEquals("wa_ul=abc123; __Host-wa=xyz", restored.cookiesByUrl["https://web.whatsapp.com"])
            assertEquals("{\"k\":\"v\"}", restored.localStorage["WASecretBundle"])

            // Explicit logout clears session completely
            store2.clearSession(2)
            assertFalse(store2.hasSavedSession(2))
            assertNull(store2.loadSnapshot(2))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `buildSetCookieStrings formats host-only and domain cookies individually`() {
        val hostLines = `in`.share.yourview.data.WhatsAppSessionCacheStore.buildSetCookieStrings(
            "https://web.whatsapp.com",
            "wa_ul=token1; __Host-csrf=sec2"
        )
        assertEquals(2, hostLines.size)
        assertTrue(hostLines[0].startsWith("wa_ul=token1; Path=/; Secure"))
        assertTrue(hostLines[1].startsWith("__Host-csrf=sec2; Path=/; Secure"))
        assertFalse(hostLines[1].contains("Domain="))

        val domainLines = `in`.share.yourview.data.WhatsAppSessionCacheStore.buildSetCookieStrings(
            "https://.whatsapp.com",
            "wa_web_lang_pref=en; __Host-x=1"
        )
        assertTrue(domainLines[0].contains("Domain=.whatsapp.com"))
        assertFalse(domainLines[1].contains("Domain="))

        val parsedPairs = `in`.share.yourview.data.WhatsAppSessionCacheStore.parseCookieHeaderPairs(
            "wa_ul=tok=1; __Host-csrf=sec2; empty=; invalid"
        )
        assertEquals(listOf("wa_ul" to "tok=1", "__Host-csrf" to "sec2", "empty" to ""), parsedPairs)
        assertTrue(
            `in`.share.yourview.data.WhatsAppSessionCacheStore.hasAuthenticatedSessionKeys(
                mapOf("WAToken1" to "\"abc\"")
            )
        )
        assertFalse(
            `in`.share.yourview.data.WhatsAppSessionCacheStore.hasAuthenticatedSessionKeys(
                mapOf("WALangPref" to "\"en\"", "WAToken1" to "null")
            )
        )
    }

    @Test
    fun `theme mode enum parses stored values safely`() {
        assertEquals(
            `in`.share.yourview.data.AppThemeMode.DARK,
            `in`.share.yourview.data.AppThemeMode.fromStored("DARK")
        )
        assertEquals(
            `in`.share.yourview.data.AppThemeMode.LIGHT,
            `in`.share.yourview.data.AppThemeMode.fromStored("light")
        )
        assertEquals(
            `in`.share.yourview.data.AppThemeMode.SYSTEM,
            `in`.share.yourview.data.AppThemeMode.fromStored(null)
        )
        assertEquals(
            `in`.share.yourview.data.AppThemeMode.SYSTEM,
            `in`.share.yourview.data.AppThemeMode.fromStored("unknown")
        )
    }

    @Test
    fun `sanitizeFileName enforces safe characters and preserves extension under length cap`() {
        val cleaned = `in`.share.yourview.data.ShareStagingHelper.sanitizeFileName("report:Q4/2026*?.pdf")
        assertEquals("report_Q4_2026__.pdf", cleaned)

        val longName = "a".repeat(220) + ".docx"
        val truncated = `in`.share.yourview.data.ShareStagingHelper.sanitizeFileName(longName)
        assertTrue(truncated.length <= 140)
        assertTrue(truncated.endsWith(".docx"))
    }
}
