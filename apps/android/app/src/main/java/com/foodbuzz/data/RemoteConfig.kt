package com.foodbuzz.data

import android.content.Context
import com.foodbuzz.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Remote configuration (both variants) — validated, data-only JSON.
 *
 * The server owns content/order/visibility; this client owns rendering,
 * navigation and interaction. Unknown features/sections are ignored,
 * invalid payloads are rejected wholesale (last-known-good kept), and a
 * config demanding a newer app than the installed build is refused.
 * Each variant fetches from its OWN environment (ApiClient.baseUrl()):
 * Next is hard-pinned to staging, Current uses its configured
 * API_BASE_URL (production in release builds), so staging configuration
 * can never leak into the standard app. Compiled-in defaults equal the
 * current branding/behaviour, so enabling this changes nothing until an
 * environment actually publishes a config.
 */

data class RemoteCardConfig(
    val variant: String = "standard",
    val density: String = "comfortable",
    val imageAspect: String = "standard",
    val imageHeightDp: Int? = null,
    val radiusDp: Int? = null,
    val showReviewCount: Boolean = true,
    val showDeliveryTime: Boolean = true,
    val showMinOrder: Boolean = true,
    val showOffer: Boolean = true,
)

/** Validated design tokens. Defaults equal current FoodBuzz branding exactly. */
data class RemoteTheme(
    val brandName: String = "FoodBuzz",
    val primaryColor: String = "#780020",
    val secondaryColor: String = "#390014",
    val orangeColor: String = "#FF7100",
    val goldColor: String = "#FFB629",
    val creamColor: String = "#FFF9F2",
    val announcementColor: String = "#780020",
    val cardRadiusDp: Int = 18,
    val sectionSpacingDp: Int = 12,
    val cardSpacingDp: Int = 12,
    val sectionTitleSp: Int = 17,
    val cardTitleSp: Int = 15,
)

data class RemoteSection(
    val id: String,
    val type: String,
    val visible: Boolean = true,
    val title: String? = null,
    val description: String? = null,
    val limit: Int? = null,
    val variant: String? = null,
    val imageUrl: String? = null,
    val layout: String = "carousel",
    val seeAll: Boolean = true,
    val emptyBehavior: String = "hide",
    val card: RemoteCardConfig? = null,
    val showMore: Boolean? = null,
    val iconStyle: String? = null,
    val categoryOrder: List<String> = emptyList(),
)

data class RemoteAnnouncement(
    val visible: Boolean = false,
    val message: String = "",
    val imageUrl: String? = null,
)

data class RemoteConfig(
    val version: Int = 1,
    val minimumAppVersion: Int = 1,
    val features: Map<String, Boolean> = DEFAULT_FEATURES,
    val sections: List<RemoteSection> = emptyList(),
    val announcement: RemoteAnnouncement = RemoteAnnouncement(),
    val theme: RemoteTheme = RemoteTheme(),
) {
    val announcementColorHex: String get() = theme.announcementColor
    fun feature(name: String): Boolean = features[name] ?: true
    fun section(id: String): RemoteSection? = sections.firstOrNull { it.id == id }
}

data class ConfigFetchResult(val status: Int, val etag: String?, val body: String?)

val DEFAULT_FEATURES: Map<String, Boolean> = mapOf(
    "featured_restaurants" to true,
    "featured_products" to true,
    "promotions" to true,
    "customer_reviews" to true,
    "time_collections" to true,
    "explore_filters" to true,
    "new_homepage" to true,
    "announcements" to true,
)

private val KNOWN_FEATURES = DEFAULT_FEATURES.keys
private val KNOWN_SECTION_TYPES = setOf(
    "restaurant_carousel",
    "restaurant_list",
    "product_carousel",
    "promo_carousel",
    "promotion_carousel",
    "time_collection",
    "time_banner",
    "announcement_banner",
    "category_shortcuts",
)
private val SLUG_REGEX = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
private val HEX_REGEX = Regex("^#[0-9a-fA-F]{6}$")
private val BRAND_NAME_REGEX = Regex("^[A-Za-z0-9 .&'-]{1,24}$")

private const val DEFAULT_CONFIG_JSON = """
{"version":1,"minimum_app_version":1,
 "features":{"featured_restaurants":true,"customer_reviews":true,"time_collections":true,"new_homepage":true,"announcements":true},
 "homepage":{"sections":[
  {"id":"nearby","type":"restaurant_carousel","visible":true,"title":"Restaurants Nearby","limit":10},
  {"id":"promotions","type":"promotion_carousel","visible":true,"title":"Promotions For You","limit":8},
  {"id":"collections","type":"time_collection","visible":true},
  {"id":"featured_restaurants","type":"restaurant_carousel","visible":true,"title":"Featured Restaurants","limit":10},
  {"id":"try_something_new","type":"restaurant_carousel","visible":true,"title":"Try Something New","limit":10},
  {"id":"featured_food","type":"product_carousel","visible":true,"title":"Featured Products","limit":10},
  {"id":"fast_delivery","type":"restaurant_carousel","visible":true,"title":"Fast Delivery","limit":10},
  {"id":"categories","type":"category_shortcuts","visible":true}],
 "announcement":{"visible":false,"message":"","imageUrl":null}},
 "theme":{"announcement_color":"#780020"}}
"""

/** Compiled-in safe default (matches server seed v1): used before first fetch.
 *  NOTE for publishers: minimum_app_version must stay <= the lowest
 *  installed variant versionCode (Current v18 < Next v24) or the older
 *  variant silently keeps its last-known-good/default config. */
val DEFAULT_REMOTE_CONFIG: RemoteConfig by lazy {
    parseRemoteConfig(DEFAULT_CONFIG_JSON) ?: RemoteConfig()
}

/**
 * Strict-but-tolerant parse: returns null on structurally invalid payloads
 * (caller keeps last-known-good). Unknown features/types/fields are ignored;
 * invalid individual sections are dropped, never crash the app.
 */
fun parseRemoteConfig(raw: String): RemoteConfig? {
    val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val body = root.optJSONObject("config") ?: root
    val version = body.optInt("version", 0)
    if (version < 1) return null
    val minimumAppVersion = body.optInt("minimum_app_version", 1).coerceAtLeast(1)

    val features = DEFAULT_FEATURES.toMutableMap()
    body.optJSONObject("features")?.let { feats ->
        for (key in KNOWN_FEATURES) {
            if (feats.has(key) && !feats.isNull(key)) features[key] = feats.optBoolean(key, true)
        }
    }

    val homepage = body.optJSONObject("homepage") ?: return null
    val sectionsJson = homepage.optJSONArray("sections") ?: return null
    val sections = mutableListOf<RemoteSection>()
    val seen = mutableSetOf<String>()
    for (i in 0 until sectionsJson.length()) {
        val s = sectionsJson.optJSONObject(i) ?: continue
        val id = s.optString("id")
        val type = s.optString("type")
        if (!SLUG_REGEX.matches(id) || type !in KNOWN_SECTION_TYPES || !seen.add(id)) continue
        val limitRaw = if (s.has("limit") && !s.isNull("limit")) s.optInt("limit", 0) else 0
        val partyCard = s.optJSONObject("card")?.let { c ->
            RemoteCardConfig(
                variant = c.optString("variant").takeIf { it in setOf("standard", "compact", "wide") } ?: "standard",
                density = c.optString("density").takeIf { it in setOf("comfortable", "compact") } ?: "comfortable",
                imageAspect = c.optString("image_aspect").takeIf { it in setOf("standard", "wide", "square", "portrait") } ?: "standard",
                imageHeightDp = if (c.has("image_height_dp")) c.optInt("image_height_dp").takeIf { it in 72..240 } else null,
                radiusDp = if (c.has("radius_dp")) c.optInt("radius_dp").takeIf { it in 4..32 } else null,
                showReviewCount = if (c.has("show_review_count")) c.optBoolean("show_review_count", true) else true,
                showDeliveryTime = if (c.has("show_delivery_time")) c.optBoolean("show_delivery_time", true) else true,
                showMinOrder = if (c.has("show_min_order")) c.optBoolean("show_min_order", true) else true,
                showOffer = if (c.has("show_offer")) c.optBoolean("show_offer", true) else true,
            )
        }
        val layoutRaw = s.optString("layout").takeIf { it in setOf("carousel", "grid") } ?: "carousel"
        val orderArr = s.optJSONArray("order")
        val categoryOrder = if (orderArr != null) List(orderArr.length()) { orderArr.optString(it) }.filter { SLUG_REGEX.matches(it) }.distinct().take(24) else emptyList()
        sections += RemoteSection(
            id = id,
            type = type,
            visible = if (s.has("visible")) s.optBoolean("visible", true) else true,
            title = s.optString("title").takeIf { it.isNotBlank() && it != "null" }?.take(80),
            description = s.optString("description").takeIf { it.isNotBlank() && it != "null" }?.take(200),
            limit = limitRaw.coerceIn(1, 50).takeIf { limitRaw in 1..50 },
            variant = s.optString("variant").takeIf { it in setOf("default", "compact", "wide") },
            imageUrl = s.optString("imageUrl").takeIf { it.startsWith("http") || it.startsWith("/v1/partner/images/") },
            layout = if (layoutRaw == "grid" && type in setOf("restaurant_carousel", "restaurant_list", "product_carousel", "promo_carousel", "promotion_carousel")) "grid" else "carousel",
            seeAll = if (s.has("see_all")) s.optBoolean("see_all", true) else true,
            emptyBehavior = s.optString("empty_behavior").takeIf { it in setOf("hide", "placeholder") } ?: "hide",
            card = partyCard,
            showMore = if (s.has("show_more")) s.optBoolean("show_more", true) else null,
            iconStyle = s.optString("icon_style").takeIf { it in setOf("tile", "circle", "plain") },
            categoryOrder = categoryOrder,
        )
    }

    val annJson = homepage.optJSONObject("announcement")
    val announcement = RemoteAnnouncement(
        visible = annJson?.optBoolean("visible", false) ?: false,
        message = (annJson?.optString("message") ?: "").take(200),
        imageUrl = annJson?.optString("imageUrl")?.takeIf { it.startsWith("http") || it.startsWith("/v1/partner/images/") },
    )

    val themeJson = body.optJSONObject("theme")
    fun themeColorToken(key: String, fallback: String): String {
        val v = themeJson?.optString(key) ?: return fallback
        return if (HEX_REGEX.matches(v)) v else fallback
    }
    fun themeIntToken(key: String, fallback: Int, range: IntRange): Int {
        if (themeJson == null || !themeJson.has(key)) return fallback
        return themeJson.optInt(key, fallback).takeIf { it in range } ?: fallback
    }
    val typoJson = themeJson?.optJSONObject("typography")
    val brandNameRaw = themeJson?.optString("brand_name") ?: ""
    val remoteTheme = RemoteTheme(
        brandName = if (BRAND_NAME_REGEX.matches(brandNameRaw)) brandNameRaw.trim() else "FoodBuzz",
        primaryColor = themeColorToken("primary_color", "#780020"),
        secondaryColor = themeColorToken("secondary_color", "#390014"),
        orangeColor = themeColorToken("orange_color", "#FF7100"),
        goldColor = themeColorToken("gold_color", "#FFB629"),
        creamColor = themeColorToken("cream_color", "#FFF9F2"),
        announcementColor = themeColorToken("announcement_color", "#780020"),
        cardRadiusDp = themeIntToken("card_radius_dp", 18, 4..32),
        sectionSpacingDp = themeIntToken("section_spacing_dp", 12, 4..40),
        cardSpacingDp = themeIntToken("card_spacing_dp", 12, 4..24),
        sectionTitleSp = typoJson?.optInt("section_title_sp", 17)?.takeIf { it in 12..24 } ?: 17,
        cardTitleSp = typoJson?.optInt("card_title_sp", 15)?.takeIf { it in 12..20 } ?: 15,
    )
    return RemoteConfig(
        version = version,
        minimumAppVersion = minimumAppVersion,
        features = features,
        sections = sections,
        announcement = announcement,
        theme = remoteTheme,
    )
}

/**
 * Maps remote homepage sections onto live discovery sections:
 * config order wins, config titles/limits apply, invisible/gated sections
 * are dropped, and any discovery section the config does not mention is
 * appended afterwards (server-side additions stay visible until configured).
 * With `new_homepage` off the discovery order is returned untouched.
 */
fun applyRemoteConfig(
    discovery: List<DiscoverySection>,
    config: RemoteConfig,
): List<DiscoverySection> {
    if (!config.feature("new_homepage")) return discovery

    fun gated(section: DiscoverySection): Boolean = when {
        section.key == "featured_restaurants" && !config.feature("featured_restaurants") -> true
        section.key == "featured_products" && !config.feature("featured_products") -> true
        section.key == "promotional_collections" && !config.feature("promotions") -> true
        section.type == "collection" && !config.feature("time_collections") -> true
        else -> false
    }

    fun matches(cfg: RemoteSection, disc: DiscoverySection): Boolean = when (cfg.id) {
        "nearby" -> disc.key == "restaurants_nearby"
        "promotions" -> disc.key == "promotional_collections"
        "collections" -> disc.type == "collection"
        "featured_food", "featured_products" -> disc.key == "featured_products"
        "fast" -> disc.key == "fast_delivery"
        else -> disc.key == cfg.id
    }

    fun applySection(cfg: RemoteSection, disc: DiscoverySection): DiscoverySection {
        var out = disc.copy(layout = cfg.layout, seeAll = cfg.seeAll, emptyBehavior = cfg.emptyBehavior, card = cfg.card)
        // Per-campaign titles/banners live in the collections engine; a remote
        // section title must not stamp one title onto every collection.
        if (disc.type != "collection") cfg.title?.let { out = out.copy(title = it) }
        cfg.description?.let { out = out.copy(description = it) }
        if (cfg.imageUrl != null && (disc.type == "collection" || disc.type == "banner")) {
            out = out.copy(bannerImageUrl = cfg.imageUrl)
        }
        cfg.limit?.let { limit ->
            out = out.copy(
                restaurants = out.restaurants.take(limit),
                products = out.products.take(limit),
                promos = out.promos.take(limit),
            )
        }
        return out
    }

    val result = mutableListOf<DiscoverySection>()
    val consumed = mutableSetOf<String>()
    for (cfg in config.sections) {
        if (!cfg.visible) continue
        for (disc in discovery) {
            if (disc.key in consumed || gated(disc)) continue
            if (matches(cfg, disc)) {
                result += applySection(cfg, disc)
                consumed += disc.key
            }
        }
    }
    for (disc in discovery) {
        if (disc.key !in consumed && !gated(disc)) result += disc
    }
    return result
}

/**
 * Last-known-good store + refresh (both variants). The fetch target is
 * ApiClient.baseUrl(), which is staging-pinned for Next and the
 * configured API_BASE_URL (production in release) for Current.
 */
object RemoteConfigRepository {
    private const val PREFS = "fb_remote_config"
    private const val KEY_JSON = "config_json"
    private const val KEY_ETAG = "etag"
    private const val KEY_VERSION = "version"
    private const val MIN_REFRESH_MS = 30_000L

    private val _config = MutableStateFlow(DEFAULT_REMOTE_CONFIG)

    /** Compose-observable current config (bundled default until first fetch). */
    val config: StateFlow<RemoteConfig> = _config

    fun current(): RemoteConfig = _config.value

    @Volatile private var etag: String? = null
    @Volatile private var lastFetchAt: Long = 0L
    @Volatile private var appContext: Context? = null
    @Volatile private var initialized = false

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            etag = prefs.getString(KEY_ETAG, null)
            val saved = prefs.getString(KEY_JSON, null)
            if (!saved.isNullOrBlank()) {
                val parsed = parseRemoteConfig(saved)
                if (parsed != null && parsed.minimumAppVersion <= BuildConfig.VERSION_CODE) {
                    _config.value = parsed
                }
            }
        }
    }

    suspend fun refresh(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastFetchAt < MIN_REFRESH_MS) return
        lastFetchAt = now
        val result = runCatching { ApiClient.fetchRemoteConfigRaw(etag) }.getOrNull() ?: return
        when (result.status) {
            304 -> Unit // last-known-good stands; ETag still current
            200 -> {
                val body = result.body ?: return
                val parsed = parseRemoteConfig(body) ?: return // invalid: keep last-good
                if (parsed.minimumAppVersion > BuildConfig.VERSION_CODE) return // too new for this build
                _config.value = parsed
                etag = result.etag ?: etag
                val ctx = appContext ?: return
                runCatching {
                    ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(KEY_JSON, body)
                        .putString(KEY_ETAG, etag)
                        .putInt(KEY_VERSION, parsed.version)
                        .apply()
                }
            }
            else -> Unit // offline/server error: keep last-known-good
        }
    }
}
