package com.foodbuzz.ui.profile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.foodbuzz.data.ApiClient

/**
 * THE single profile data source for every workspace.
 *
 * All mutations (details, avatar, settings, password, restaurant branding)
 * funnel through here into [ApiClient]'s shared unified-profile calls, and
 * the in-memory [cached] copy is refreshed from the server afterwards, so
 * a change made in one workspace is reflected everywhere without each
 * screen inventing its own fetch/update logic. Server-side role
 * capabilities (returned with the profile) are authoritative.
 */
object ProfileRepository {
    // Compose state so shared chrome (global header avatar) recomposes when
    // the profile syncs, without any screen doing its own fetch.
    var cached: ProfileUi? by mutableStateOf(null)
        private set

    suspend fun load(emailHint: String? = null, force: Boolean = false): ProfileUi {
        val current = cached
        if (!force && current != null && (emailHint == null || current.email == emailHint)) {
            return current
        }
        val fresh = ProfileUi.fromUnified(ApiClient.fetchUnifiedProfile())
        cached = fresh
        return fresh
    }

    /** Call on sign-out / account switch so the next account never sees stale data. */
    fun clear() {
        cached = null
    }

    suspend fun saveDetails(displayName: String, phone: String?): ProfileUi {
        val fresh = ProfileUi.fromUnified(ApiClient.patchProfileDetails(displayName, phone))
        cached = fresh
        return fresh
    }

    suspend fun saveSettings(notificationsEnabled: Boolean, offersEnabled: Boolean): ProfileUi {
        ApiClient.patchProfileSettings(notificationsEnabled, offersEnabled)
        val current = cached
        if (current != null) {
            val updated = current.copy(
                notificationsEnabled = notificationsEnabled,
                offersEnabled = offersEnabled,
            )
            cached = updated
            return updated
        }
        return load(force = true)
    }

    suspend fun deleteAvatar(): ProfileUi {
        ApiClient.deleteAvatar()
        val current = cached
        if (current != null) {
            val updated = current.copy(avatarUrl = null)
            cached = updated
            return updated
        }
        return load(force = true)
    }

    suspend fun changePassword(currentPassword: String, newPassword: String) {
        ApiClient.changePassword(currentPassword, newPassword)
    }

    suspend fun uploadAvatar(bytes: ByteArray, mime: String): ProfileUi {
        val avatarUrl = ApiClient.uploadAvatar(bytes, mime)
        val current = cached
        if (current != null) {
            val updated = current.copy(avatarUrl = avatarUrl.ifBlank { current.avatarUrl })
            cached = updated
            return updated
        }
        return load(force = true)
    }

    /** Uploads one branding image via the shared store (partner-own or admin-authorized). */
    suspend fun uploadBrandingImage(bytes: ByteArray, mime: String, adminAuthorized: Boolean): String =
        if (adminAuthorized) {
            ApiClient.uploadAdminImageId(bytes, mime)
        } else {
            ApiClient.uploadPartnerImageId(bytes, mime)
        }

    suspend fun updateBranding(
        restaurantId: String,
        logoImageId: String?,
        coverImageId: String?,
        galleryImageIds: List<String>,
        adminAuthorized: Boolean,
    ): ProfileUi {
        if (adminAuthorized) {
            ApiClient.updateAdminBranding(restaurantId, logoImageId, coverImageId, galleryImageIds)
        } else {
            ApiClient.updatePartnerBranding(logoImageId, coverImageId, galleryImageIds)
        }
        return load(force = true)
    }
}
