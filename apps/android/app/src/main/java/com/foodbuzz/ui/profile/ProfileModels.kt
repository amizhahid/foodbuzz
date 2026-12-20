package com.foodbuzz.ui.profile

import com.foodbuzz.ui.tr
import com.foodbuzz.R
import com.foodbuzz.data.Me
import com.foodbuzz.data.UnifiedProfile

/** One restaurant whose branding can be managed through the shared profile system. */
data class BrandingTarget(
    val id: String,
    val name: String,
    val logoImageId: String? = null,
    val logoUrl: String? = null,
    val coverImageId: String? = null,
    val coverUrl: String? = null,
    val galleryImageIds: List<String> = emptyList(),
    val galleryUrls: List<String> = emptyList(),
)

/**
 * UI-facing unified profile (mirrors GET /v1/profile). Capabilities come from
 * the server-authoritative role configuration; [fromMe] provides a local
 * fallback mirror for screens that only have the lightweight /v1/me payload.
 */
data class ProfileUi(
    val id: String,
    val email: String,
    val displayName: String,
    val phone: String?,
    val role: String,
    val emailVerified: Boolean,
    val avatarUrl: String?,
    val notificationsEnabled: Boolean,
    val offersEnabled: Boolean,
    val canEditPhoto: Boolean,
    val canChangePassword: Boolean,
    val canEditNotifications: Boolean,
    val brandingAccess: String,
    val canManageVerification: Boolean,
    val restaurantId: String? = null,
    val restaurantName: String? = null,
    val restaurantImageUrl: String? = null,
    val logoImageId: String? = null,
    val logoUrl: String? = null,
    val coverImageId: String? = null,
    val coverUrl: String? = null,
    val galleryImageIds: List<String> = emptyList(),
    val galleryUrls: List<String> = emptyList(),
    val riderVerified: Boolean? = null,
    val riderVehicleType: String? = null,
    val riderVehicleNumber: String? = null,
) {
    val displayLabel: String get() = displayName.ifBlank { email.substringBefore("@") }

    fun ownBrandingTarget(): BrandingTarget? = restaurantId?.let { id ->
        BrandingTarget(
            id = id,
            name = restaurantName ?: tr(R.string.msg_restaurant, "Restaurant"),
            logoImageId = logoImageId,
            logoUrl = logoUrl,
            coverImageId = coverImageId,
            coverUrl = coverUrl,
            galleryImageIds = galleryImageIds,
            galleryUrls = galleryUrls,
        )
    }

    companion object {
        fun fromUnified(p: UnifiedProfile): ProfileUi = ProfileUi(
            id = p.id,
            email = p.email,
            displayName = p.displayName.orEmpty(),
            phone = p.phone,
            role = p.role.ifBlank { "customer" },
            emailVerified = p.emailVerified,
            avatarUrl = p.avatarUrl,
            notificationsEnabled = p.notificationsEnabled,
            offersEnabled = p.offersEnabled,
            canEditPhoto = p.canEditPhoto,
            canChangePassword = p.canChangePassword,
            canEditNotifications = p.canEditNotifications,
            brandingAccess = p.brandingAccess,
            canManageVerification = p.canManageVerification,
            restaurantId = p.restaurantId,
            restaurantName = p.restaurantName,
            restaurantImageUrl = p.restaurantImageUrl,
            logoImageId = p.logoImageId,
            logoUrl = p.logoUrl,
            coverImageId = p.coverImageId,
            coverUrl = p.coverUrl,
            galleryImageIds = p.galleryImageIds,
            galleryUrls = p.galleryUrls,
            riderVerified = p.riderVerified,
            riderVehicleType = p.riderVehicleType,
            riderVehicleNumber = p.riderVehicleNumber,
        )

        /** Local fallback when only the lightweight /v1/me payload is available. */
        fun fromMe(me: Me, fallbackEmail: String): ProfileUi {
            val role = me.role.ifBlank { "customer" }
            return ProfileUi(
                id = "",
                email = me.email.ifBlank { fallbackEmail },
                displayName = me.displayName.orEmpty(),
                phone = me.phone,
                role = role,
                emailVerified = me.emailVerified,
                avatarUrl = null,
                notificationsEnabled = true,
                offersEnabled = false,
                canEditPhoto = true,
                canChangePassword = true,
                canEditNotifications = true,
                brandingAccess = when (role) {
                    "restaurant" -> "own"
                    "admin" -> "any"
                    else -> "none"
                },
                canManageVerification = role == "admin",
            )
        }
    }
}

fun roleLabel(role: String): String = when (role) {
    "restaurant" -> tr(R.string.msg_restaurant, "Restaurant")
    "rider" -> tr(R.string.msg_rider, "Rider")
    "admin" -> tr(R.string.msg_admin, "Admin")
    else -> tr(R.string.msg_customer, "Customer")
}
