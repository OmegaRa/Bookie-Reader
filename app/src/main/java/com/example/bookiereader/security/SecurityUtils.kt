package com.example.bookiereader.security

import java.io.File

object SecurityUtils {

    private const val TRUSTED_RELEASE_PREFIX = "https://github.com/OmegaRa/Bookie-Reader/"

    private val SCRIPT_TAG_REGEX = Regex(
        "<script\\b[^>]*>.*?</script>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val DANGEROUS_CONTAINER_REGEX = Regex(
        "<(iframe|object|embed|form|meta|base)\\b[^>]*>.*?</\\1>|<\\s*(iframe|object|embed|meta|base)\\b[^>]*?/?>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val INLINE_EVENT_HANDLER_REGEX = Regex(
        "\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)",
        RegexOption.IGNORE_CASE
    )
    private val JAVASCRIPT_URI_REGEX = Regex(
        "(href|src)\\s*=\\s*([\"']?)\\s*javascript:[^\"'\\s>]*\\2",
        RegexOption.IGNORE_CASE
    )

    /**
     * Strips executable scripts, dangerous embedded elements, inline event handlers,
     * and `javascript:` URIs from untrusted EPUB/MOBI HTML before rendering in WebView.
     */
    fun sanitizeHtmlForReader(html: String): String {
        return html
            .replace(SCRIPT_TAG_REGEX, "")
            .replace(DANGEROUS_CONTAINER_REGEX, "")
            .replace(INLINE_EVENT_HANDLER_REGEX, "")
            .replace(JAVASCRIPT_URI_REGEX, "$1=$2#$2")
    }

    /**
     * Strips directory components and unsafe characters from an imported file name
     * to prevent path traversal attacks.
     */
    fun sanitizeFileName(rawName: String?, fallback: String): String {
        val baseName = rawName
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9._\\- ()]"), "_")
            ?.trimStart('.')
            .orEmpty()

        return baseName.ifBlank { fallback }
    }

    /**
     * Ensures a destination file stays strictly inside [parentDir] after canonicalization.
     */
    fun isFileInsideDirectory(parentDir: File, targetFile: File): Boolean {
        val parentPath = parentDir.canonicalPath
        val targetPath = targetFile.canonicalPath
        val prefix = if (parentPath.endsWith(File.separator)) parentPath else parentPath + File.separator
        return targetPath.startsWith(prefix)
    }

    /**
     * Sanitizes a file extension to strictly lowercase alphanumeric characters.
     */
    fun sanitizeFileExtension(rawExt: String?, fallback: String = "epub"): String {
        val cleaned = rawExt
            ?.lowercase()
            ?.filter { it in 'a'..'z' || it in '0'..'9' }
            ?.take(10)
            .orEmpty()
        return cleaned.ifEmpty { fallback }
    }

    /**
     * Formats a user-entered server URL into a normalized `/api/` base URL for Retrofit.
     */
    fun formatServerBaseUrl(url: String): String {
        var formatted = url.trim()
        if (formatted.isEmpty()) return ""

        if (!formatted.startsWith("http://", ignoreCase = true) &&
            !formatted.startsWith("https://", ignoreCase = true)
        ) {
            formatted = "https://$formatted"
        }

        if (!formatted.endsWith("/")) {
            formatted += "/"
        }

        if (!formatted.contains("/api/", ignoreCase = true)) {
            formatted += "api/"
        }

        while (formatted.endsWith("//")) {
            formatted = formatted.substring(0, formatted.length - 1)
        }
        if (!formatted.endsWith("/")) {
            formatted += "/"
        }

        return formatted
    }

    /**
     * Returns true if the URL explicitly uses unencrypted HTTP.
     */
    fun isCleartextHttpUrl(url: String): Boolean {
        return url.trim().startsWith("http://", ignoreCase = true)
    }

    /**
     * Validates that a GitHub release URL points to this repository over HTTPS.
     */
    fun isTrustedUpdateUrl(url: String?): Boolean {
        return !url.isNullOrBlank() && url.startsWith(TRUSTED_RELEASE_PREFIX)
    }
}
