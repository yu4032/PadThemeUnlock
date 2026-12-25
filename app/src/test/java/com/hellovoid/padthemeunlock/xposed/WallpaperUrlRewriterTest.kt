package com.hellovoid.padthemeunlock.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WallpaperUrlRewriterTest {

    private val hash = "0373340476b3380b7fa0308ec3d9f51c59942587f"

    @Test
    fun rewrite_tabletFullWidth_usesDownloadEndpoint() {
        val expected = "https://ts.market.mi-img.com/download/ThemeMarket/$hash"
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w1880q100/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w2560q100/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w3008q100/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/jpeg/w1880q100/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("http://ts.market.mi-img.com/thumbnail/webp/w1880q90/ThemeMarket/$hash"),
        )
    }

    @Test
    fun rewrite_tabletCardAndHighQuality_usesT1W1200Endpoint() {
        val expected = "https://t1.market.xiaomi.com/thumbnail/webp/w1200q100/ThemeMarket/$hash"
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w859q90/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w1200q100/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w1080q90/ThemeMarket/$hash"),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w500q70/ThemeMarket/$hash"),
        )
    }

    @Test
    fun rewrite_smallStandardLowQuality_returnsNull() {
        assertNull(
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w320q80/ThemeMarket/$hash"),
        )
        assertNull(
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/thumbnail/webp/w480q80/ThemeMarket/$hash"),
        )
    }

    @Test
    fun rewrite_alreadyRewrittenOrUnrelated_returnsNull() {
        assertNull(
            WallpaperUrlRewriter.rewrite("https://t1.market.xiaomi.com/thumbnail/webp/w1200q100/ThemeMarket/$hash"),
        )
        assertNull(
            WallpaperUrlRewriter.rewrite("https://ts.market.mi-img.com/download/ThemeMarket/$hash"),
        )
        assertNull(WallpaperUrlRewriter.rewrite("https://example.com/image.png"))
        assertNull(WallpaperUrlRewriter.rewrite(""))
        assertNull(WallpaperUrlRewriter.rewrite(null))
    }

    @Test
    fun fallbackToDownload_matchesAnyThumbnailHostAndIsIdempotent() {
        val expected = "https://ts.market.mi-img.com/download/ThemeMarket/$hash"
        assertEquals(
            expected,
            WallpaperUrlRewriter.fallbackToDownload(
                "https://ts.market.mi-img.com/thumbnail/webp/w859q90/ThemeMarket/$hash",
            ),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.fallbackToDownload(
                "https://t1.market.xiaomi.com/thumbnail/webp/w1200q100/ThemeMarket/$hash",
            ),
        )
        assertEquals(
            expected,
            WallpaperUrlRewriter.fallbackToDownload(
                "http://t1.market.xiaomi.com/thumbnail/jpeg/w579q70/ThemeMarket/$hash",
            ),
        )
        assertNull(WallpaperUrlRewriter.fallbackToDownload(expected))
        assertNull(WallpaperUrlRewriter.fallbackToDownload("https://example.com/image.png"))
        assertNull(WallpaperUrlRewriter.fallbackToDownload(""))
        assertNull(WallpaperUrlRewriter.fallbackToDownload(null))
    }
}
