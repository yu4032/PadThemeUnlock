package com.hellovoid.padthemeunlock.xposed

/**
 * Rewrites Xiaomi Theme Store CDN thumbnail URLs that trigger HTTP 502 on tablet
 * widths (e.g. w1880q100, w859q90) to reliable CDN endpoints.
 *
 * Pure Kotlin so it can be unit-tested on JVM without Android or Xposed runtime classes.
 */
object WallpaperUrlRewriter {

    private val THUMBNAIL_URL_REGEX = Regex(
        "^https?://ts\\.market\\.mi-img\\.com/thumbnail/(?:webp|jpeg)/w(\\d+)q(\\d+)/(ThemeMarket/[0-9a-fA-F]+)$",
    )

    private val ANY_THUMBNAIL_URL_REGEX = Regex(
        "^https?://(?:ts\\.market\\.mi-img\\.com|t1\\.market\\.xiaomi\\.com)/thumbnail/(?:webp|jpeg)/[^/]+/(ThemeMarket/[0-9a-fA-F]+)$",
    )

    private val STANDARD_PHONE_WIDTHS = setOf(
        180, 240, 320, 360, 480, 540, 600, 720, 900, 1080, 1200, 1220, 1280, 1440,
    )

    private const val MAX_PHONE_WIDTH = 1440
    private const val HIGH_QUALITY_THRESHOLD = 90
    private const val MEDIUM_WIDTH_THRESHOLD = 500

    /**
     * Returns a rewritten URL if [url] matches a problematic Theme Store CDN thumbnail
     * pattern, or null to keep the original URL untouched.
     *
     * Strictly idempotent: already-rewritten `/download/` and `t1.market.xiaomi.com` URLs
     * return null.
     */
    fun rewrite(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val match = THUMBNAIL_URL_REGEX.matchEntire(url) ?: return null
        val width = match.groupValues[1].toIntOrNull() ?: return null
        val quality = match.groupValues[2].toIntOrNull() ?: return null
        val assetPath = match.groupValues[3]

        return when {
            width > MAX_PHONE_WIDTH ->
                "https://ts.market.mi-img.com/download/$assetPath"
            width !in STANDARD_PHONE_WIDTHS || (width >= MEDIUM_WIDTH_THRESHOLD && quality >= HIGH_QUALITY_THRESHOLD) ->
                "https://t1.market.xiaomi.com/thumbnail/webp/w1200q100/$assetPath"
            else -> null
        }
    }

    /**
     * Converts any Xiaomi Theme Store thumbnail URL (on `ts.market.mi-img.com` or
     * `t1.market.xiaomi.com`) to the direct static `/download/` object endpoint.
     * Returns null if [url] is already a `/download/` URL or unrelated (idempotent).
     */
    fun fallbackToDownload(url: String?): String? {
        if (url.isNullOrEmpty()) return null
        val match = ANY_THUMBNAIL_URL_REGEX.matchEntire(url) ?: return null
        return "https://ts.market.mi-img.com/download/${match.groupValues[1]}"
    }
}
