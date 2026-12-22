package com.foodbuzz.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Partner-panel product photos are stored server-side as API-relative paths
 * (/v1/partner/images/<id>). Coil can only load absolute URLs, so every
 * partner render site must pass the path through absoluteImageUrl first —
 * regression coverage for menu thumbnails and the edit-food preview, which
 * previously rendered placeholders despite a stored photo.
 */
class PartnerImageUrlTest {

    @Test
    fun relativePartnerImagePathBecomesAbsolute() {
        val absolute = ApiClient.absoluteImageUrl("/v1/partner/images/1404e448-f5d9-44df-b5fb-3abc")
        // Host depends on the variant (Next pins staging; Standard uses its
        // configured API base) — what matters is scheme + exact path.
        assertTrue(absolute!!.startsWith("http"))
        assertTrue(absolute.endsWith("/v1/partner/images/1404e448-f5d9-44df-b5fb-3abc"))
    }

    @Test
    fun absoluteUrlsPassThroughUnchanged() {
        val url = "https://foodbuzz-api-staging.amiz.workers.dev/v1/partner/images/ecece1d3-7954-4901-a51d-59e184c2c493"
        assertEquals(url, ApiClient.absoluteImageUrl(url))
        assertEquals(
            "https://cdn.pixabay.com/photo.jpg",
            ApiClient.absoluteImageUrl("https://cdn.pixabay.com/photo.jpg"),
        )
    }

    @Test
    fun blankPathsStayNullSoPlaceholderShows() {
        assertNull(ApiClient.absoluteImageUrl(null))
        assertNull(ApiClient.absoluteImageUrl(""))
        assertNull(ApiClient.absoluteImageUrl("   "))
    }

    @Test
    fun parsedPartnerItemKeepsRelativePathForAbsolutizingAtRender() {
        // The stored relative path must survive parsing untouched (it is also
        // the value shown/saved by the edit form); absolutizing happens at
        // render time via absoluteImageUrl.
        val raw = """{"id":"i1","category_id":null,"name":"Chicken Biriyani","description":null,"price_poisha":17000,"is_veg":0,"is_available":1,"image_url":"/v1/partner/images/abc"}"""
        val item = ApiClient.parsePartnerMenuItem(org.json.JSONObject(raw))
        assertEquals("/v1/partner/images/abc", item.imageUrl)
        assertTrue(ApiClient.absoluteImageUrl(item.imageUrl)!!.startsWith("http"))
    }
}
