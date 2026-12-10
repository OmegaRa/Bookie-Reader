package com.example.bookiereader

import com.example.bookiereader.network.SessionCookieJar
import com.example.bookiereader.security.SecurityUtils
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SecurityAndAuthTest {

    @Test
    fun sanitizeHtmlForReader_stripsScriptsEventsAndJavascriptUris() {
        val dirty = """
            <p onclick="alert(1)">Hello</p>
            <script>window.Android.onPageCountReady(999);</script>
            <a href="javascript:alert(2)">Click</a>
            <iframe src="https://evil.example"></iframe>
        """.trimIndent()

        val clean = SecurityUtils.sanitizeHtmlForReader(dirty)

        assertFalse(clean.contains("<script", ignoreCase = true))
        assertFalse(clean.contains("onclick=", ignoreCase = true))
        assertFalse(clean.contains("javascript:", ignoreCase = true))
        assertFalse(clean.contains("<iframe", ignoreCase = true))
        assertTrue(clean.contains("Hello"))
    }

    @Test
    fun sanitizeFileName_preventsPathTraversal() {
        val sanitized = SecurityUtils.sanitizeFileName("../../etc/passwd", "fallback.epub")
        assertEquals("passwd", sanitized)

        val windowsTraversal = SecurityUtils.sanitizeFileName("..\\..\\secret.epub", "fallback.epub")
        assertEquals("secret.epub", windowsTraversal)

        val hidden = SecurityUtils.sanitizeFileName("...hidden", "fallback.epub")
        assertEquals("hidden", hidden)
    }

    @Test
    fun isFileInsideDirectory_rejectsEscapingPaths() {
        val baseDir = File(System.getProperty("java.io.tmpdir"), "bookie_test_dir")
        val inside = File(baseDir, "book.epub")
        val outside = File(baseDir, "../outside.epub")

        assertTrue(SecurityUtils.isFileInsideDirectory(baseDir, inside))
        assertFalse(SecurityUtils.isFileInsideDirectory(baseDir, outside))
    }

    @Test
    fun sanitizeFileExtension_keepsOnlyAlphanumeric() {
        assertEquals("epub", SecurityUtils.sanitizeFileExtension("epub"))
        assertEquals("pdf", SecurityUtils.sanitizeFileExtension("../PDF/"))
        assertEquals("mp3", SecurityUtils.sanitizeFileExtension("../../../", "mp3"))
    }

    @Test
    fun formatServerBaseUrl_normalizesCorrectly() {
        assertEquals("https://books.example.com/api/", SecurityUtils.formatServerBaseUrl("books.example.com"))
        assertEquals("https://books.example.com/api/", SecurityUtils.formatServerBaseUrl("https://books.example.com/"))
        assertEquals("http://192.168.1.5:5000/api/", SecurityUtils.formatServerBaseUrl("http://192.168.1.5:5000"))
        assertEquals("https://books.example.com/api/", SecurityUtils.formatServerBaseUrl("https://books.example.com/api/"))
        assertEquals("", SecurityUtils.formatServerBaseUrl("   "))
    }

    @Test
    fun isTrustedUpdateUrl_onlyAllowsOfficialRepo() {
        assertTrue(SecurityUtils.isTrustedUpdateUrl("https://github.com/OmegaRa/Bookie-Reader/releases/tag/v1.3.0"))
        assertFalse(SecurityUtils.isTrustedUpdateUrl("https://evil.example.com/Bookie-Reader"))
        assertFalse(SecurityUtils.isTrustedUpdateUrl("http://github.com/OmegaRa/Bookie-Reader/releases"))
        assertFalse(SecurityUtils.isTrustedUpdateUrl(null))
    }

    @Test
    fun sessionCookieJar_isolatesHostsAndRespectsSecureAndExpiry() {
        val httpsUrl = "https://books.example.com/api/auth/login".toHttpUrl()
        val httpSameHost = "http://books.example.com/api/books".toHttpUrl()
        val otherHost = "https://other.example.com/api/books".toHttpUrl()
        var savedCookie: String? = null

        val jar = SessionCookieJar(onSessionCookieUpdated = { savedCookie = it })
        val secureSession = Cookie.parse(httpsUrl, "session=secret123; Path=/; HttpOnly; Secure")!!
        jar.saveFromResponse(httpsUrl, listOf(secureSession))

        // Session persisted and returned for matching HTTPS host
        assertTrue(savedCookie?.contains("session=secret123") == true)
        assertEquals(1, jar.loadForRequest(httpsUrl).size)

        // Secure cookie must NOT be sent over cleartext HTTP or to another host
        assertEquals(0, jar.loadForRequest(httpSameHost).size)
        assertEquals(0, jar.loadForRequest(otherHost).size)

        // Expired cookie is removed
        val expiredSession = Cookie.parse(httpsUrl, "session=; Path=/; Max-Age=0")!!
        jar.saveFromResponse(httpsUrl, listOf(expiredSession))
        assertEquals(0, jar.loadForRequest(httpsUrl).size)
        assertNull(jar.getSessionCookieString())
    }
}
