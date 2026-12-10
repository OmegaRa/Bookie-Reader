package com.example.bookiereader.network

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Thread-safe [CookieJar] that enforces RFC 6265 cookie matching (host, path, secure flag,
 * and expiration) and persists the server's `session` cookie when set or rotated.
 */
class SessionCookieJar(
    initialUrl: HttpUrl? = null,
    initialSessionCookie: String? = null,
    private val onSessionCookieUpdated: ((String) -> Unit)? = null
) : CookieJar {

    private data class CookieKey(val domain: String, val path: String, val name: String)

    private val lock = Any()
    private val cookieStore = LinkedHashMap<CookieKey, Cookie>()

    init {
        if (initialUrl != null && !initialSessionCookie.isNullOrBlank()) {
            val parsed = Cookie.parse(initialUrl, initialSessionCookie)
            if (parsed != null && parsed.expiresAt > System.currentTimeMillis()) {
                synchronized(lock) {
                    cookieStore[CookieKey(parsed.domain, parsed.path, parsed.name)] = parsed
                }
            }
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val now = System.currentTimeMillis()
        var updatedSession: String? = null

        synchronized(lock) {
            for (cookie in cookies) {
                val key = CookieKey(cookie.domain, cookie.path, cookie.name)
                if (cookie.expiresAt <= now) {
                    cookieStore.remove(key)
                } else {
                    cookieStore[key] = cookie
                    if (cookie.name == "session") {
                        updatedSession = cookie.toString()
                    }
                }
            }
        }

        updatedSession?.let { onSessionCookieUpdated?.invoke(it) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val iterator = cookieStore.entries.iterator()
            val validCookies = mutableListOf<Cookie>()
            while (iterator.hasNext()) {
                val cookie = iterator.next().value
                if (cookie.expiresAt <= now) {
                    iterator.remove()
                } else if (cookie.matches(url)) {
                    validCookies.add(cookie)
                }
            }
            return validCookies
        }
    }

    fun getSessionCookieString(): String? {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            return cookieStore.values
                .firstOrNull { it.name == "session" && it.expiresAt > now }
                ?.toString()
        }
    }

    fun clear() {
        synchronized(lock) {
            cookieStore.clear()
        }
    }
}
