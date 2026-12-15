package com.foodbuzz.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Regression tests for missing grocery shop logos/covers: businesses that
 * configured Store Details branding (logo_image_id / cover_image_id) have
 * image_url = null (e.g. FoodBuzz Mart on staging), but the customer UI
 * keyed only off imageUrl, so logos and covers never rendered. The card
 * selectors must fall back across cover/image/logo instead.
 */
class ShopImageSelectionTest {

    private fun shop(
        imageUrl: String? = null,
        logoUrl: String? = null,
        coverUrl: String? = null,
    ) = RestaurantSummary(
        id = "s1",
        name = "FoodBuzz Mart",
        description = null,
        imageUrl = imageUrl,
        logoUrl = logoUrl,
        coverUrl = coverUrl,
        addressText = null,
        deliveryMode = "platform",
        ratingAvg = 0.0,
        ratingCount = 0,
        minOrderPoisha = 0,
    )

    @Test
    fun brandingOnlyCoverHeroUsesCover() {
        val s = shop(logoUrl = "/v1/partner/images/logo1", coverUrl = "/v1/partner/images/cover1")
        assertEquals("/v1/partner/images/cover1", ApiClient.shopCoverImageUrl(s))
    }

    @Test
    fun brandingOnlyThumbUsesLogo() {
        val s = shop(logoUrl = "/v1/partner/images/logo1", coverUrl = "/v1/partner/images/cover1")
        assertEquals("/v1/partner/images/logo1", ApiClient.shopLogoImageUrl(s))
    }

    @Test
    fun legacyPhotoUsedWhenNoBranding() {
        val s = shop(imageUrl = "https://example.com/photo.jpg")
        assertEquals("https://example.com/photo.jpg", ApiClient.shopCoverImageUrl(s))
        assertEquals("https://example.com/photo.jpg", ApiClient.shopLogoImageUrl(s))
    }

    @Test
    fun coverOnlyShopThumbFallsBackToCoverAndLogoOnlyHeroFallsBackToLogo() {
        assertEquals("/c", ApiClient.shopLogoImageUrl(shop(coverUrl = "/c")))
        assertEquals("/l", ApiClient.shopCoverImageUrl(shop(logoUrl = "/l")))
    }

    @Test
    fun blanksCountAsAbsent() {
        val s = shop(imageUrl = "", logoUrl = "  ", coverUrl = "/cover")
        assertEquals("/cover", ApiClient.shopCoverImageUrl(s))
        assertEquals("/cover", ApiClient.shopLogoImageUrl(s))
    }

    @Test
    fun noImageryAnywhereReturnsNull() {
        val s = shop()
        assertNull(ApiClient.shopCoverImageUrl(s))
        assertNull(ApiClient.shopLogoImageUrl(s))
    }
}
