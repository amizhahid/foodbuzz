package com.foodbuzz.data

import android.content.Context
import com.foodbuzz.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Remote configuration (FoodBuzz Next only) — validated, data-only JSON.
 *
 * The server owns content/order/visibility; this client owns rendering,
 * navigation and interaction. Unknown features/sections are ignored,
 * invalid payloads are rejected wholesale (last-known-good kept), and a
 * config demanding a newer app than the installed Next build is refused.
 * The standard app never fetches or applies remote configuration.
 */

data class RemoteSection(
    val id: String,
    val type: String,
    val visible: Boolean = true,
    val title: String? = null,
    val description: String? = null,
    val limit: Int? = null,
    val variant: String? = null,
    val imageUrl: String? = null,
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
    val announcementColorHex: String = "#780020",
) {
    fun feature(name: String): Boolean = features[name] ?: true
    fun section(id: String): RemoteSection? = sections.firstOrNull { it.id == id }
}

data class ConfigFetchResult(val status: Int, val etag: String?, val body: String?)

val DEFAULT_FEATURES: Map<String, Boolean> = mapOf(
    "featured_restaurants" to true,
    "customer_reviews" to true,
    "time_collections" to true,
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

/** Compiled-in safe default (matches server seed v1): used before first fetch. */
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
        sections += RemoteSection(
            id = id,
            type = type,
            visible = if (s.has("visible")) s.optBoolean("visible", true) else true,
            title = s.optString("title").takeIf { it.isNotBlank() && it != "null" }?.take(80),
            description = s.optString("description").takeIf { it.isNotBlank() && it != "null" }?.take(200),
            limit = limitRaw.coerceIn(1, 50).takeIf { limitRaw in 1..50 },
            variant = s.optString("variant").takeIf { it in setOf("default", "compact", "wide") },
            imageUrl = s.optString("imageUrl").takeIf { it.startsWith("http") || it.startsWith("/v1/partner/images/") },
        )
    }

    val annJson = homepage.optJSONObject("announcement")
    val announcement = RemoteAnnouncement(
        visible = annJson?.optBoolean("visible", false) ?: false,
        message = (annJson?.optString("message") ?: "").take(200),
        imageUrl = annJson?.optString("imageUrl")?.takeIf { it.startsWith("http") || it.startsWith("/v1/partner/images/") },
    )

    val themeHex = body.optJSONObject("theme")?.optString("announcement_color") ?: "#780020"
    return RemoteConfig(
        version = version,
        minimumAppVersion = minimumAppVersion,
        features = features,
        sections = sections,
        announcement = announcement,
        announcementColorHex = if (HEX_REGEX.matches(themeHex)) themeHex else "#780020",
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
        var out = disc
        cfg.title?.let { out = out.copy(title = it) }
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
 * Last-known-good store + refresh. Next-only by construction:
 * every entry point no-ops unless BuildConfig.IS_NEXT.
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
        if (!BuildConfig.IS_NEXT || initialized) return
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
        if (!BuildConfig.IS_NEXT) return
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
