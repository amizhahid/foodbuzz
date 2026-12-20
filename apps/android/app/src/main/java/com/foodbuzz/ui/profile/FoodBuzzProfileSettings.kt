package com.foodbuzz.ui.profile

import com.foodbuzz.ui.tr
import com.foodbuzz.ui.asciiDigits
import androidx.compose.ui.res.stringResource
import com.foodbuzz.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.ui.FoodBuzzIcon
import com.foodbuzz.ui.FoodBuzzIcons
import com.foodbuzz.ui.FoodBuzzPasswordField
import com.foodbuzz.ui.FoodBuzzPrimaryButton
import com.foodbuzz.ui.FoodBuzzTextField
import com.foodbuzz.ui.Maroon
import com.foodbuzz.ui.Buzz
import com.foodbuzz.ui.BuzzCard
import com.foodbuzz.ui.BuzzNotice
import com.foodbuzz.ui.LanguageChoice
import com.foodbuzz.ui.BuzzSecondary
import com.foodbuzz.ui.BuzzInk
import com.foodbuzz.ui.MaroonDark
import com.foodbuzz.ui.SectionHeading
import kotlinx.coroutines.launch

/**
 * THE shared profile-settings surface for all four workspaces.
 * Sections appear only when the server-issued capabilities allow them
 * (photo, details, password, notifications for every role; restaurant
 * branding for owners/authorized admins; verification note for admins).
 * All mutations go through [ProfileRepository] -> the one backend
 * profile service; [onProfileChanged] lets the host screen re-read the
 * refreshed cache so changes appear everywhere immediately.
 */
@Composable
fun FoodBuzzProfileSettings(
    profile: ProfileUi,
    brandingRestaurants: List<BrandingTarget> = emptyList(),
    onProfileChanged: () -> Unit = {},
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    // Partner (restaurant/grocery) settings hide the admin-oriented
    // Verification section; customer/admin surfaces keep the default.
    showVerification: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    var name by remember(profile.id) { mutableStateOf(profile.displayName) }
    var phone by remember(profile.id) { mutableStateOf(profile.phone ?: "") }
    var notifications by remember(profile.id) { mutableStateOf(profile.notificationsEnabled) }
    var offers by remember(profile.id) { mutableStateOf(profile.offersEnabled) }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }

    fun run(success: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        status = null
        scope.launch {
            try {
                block()
                status = success
                onProfileChanged()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = e.message ?: tr(R.string.msg_something_went_wrong, "Something went wrong")
            } finally {
                busy = false
            }
        }
    }

    val adminAuthorized = profile.brandingAccess == "any"
    var brandingTargetId by remember(profile.id, brandingRestaurants.map { it.id }) {
        mutableStateOf(profile.restaurantId ?: brandingRestaurants.firstOrNull()?.id)
    }
    val target = brandingRestaurants.firstOrNull { it.id == brandingTargetId } ?: brandingRestaurants.firstOrNull()
    var logoId by remember(target?.id) { mutableStateOf(target?.logoImageId) }
    var coverId by remember(target?.id) { mutableStateOf(target?.coverImageId) }
    var galleryIds by remember(target?.id) { mutableStateOf(target?.galleryImageIds ?: emptyList()) }
    var galleryUrls by remember(target?.id) { mutableStateOf(target?.galleryUrls ?: emptyList()) }

    fun persistBranding(newLogo: String?, newCover: String?, newGallery: List<String>) {
        val t = target ?: return
        run(tr(R.string.msg_branding_saved, "Branding saved")) {
            ProfileRepository.updateBranding(t.id, newLogo, newCover, newGallery, adminAuthorized)
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (showHeader) {
            FoodBuzzProfileHeader(profile = profile)
        }

        if (status != null) {
            BuzzNotice(status.orEmpty(), success = true)
        }
        if (error != null) {
            BuzzNotice(error.orEmpty())
        }

        SettingsCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.language), modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                LanguageChoice(enabled = !busy)
            }
        }

        // ── Photo (all roles) ─────────────────────────────────────────
        if (profile.canEditPhoto) {
            SettingsCard {
                SectionHeading(FoodBuzzIcons.Person, stringResource(R.string.photo))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FoodBuzzAvatar(avatarUrl = profile.avatarUrl, name = profile.displayLabel, size = 64.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(stringResource(R.string.msg_shown_across_foodbuzz_for_your_account), fontSize = 12.5.sp, color = BuzzSecondary, modifier = Modifier.weight(1f), lineHeight = 17.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                    FoodBuzzImagePicker(
                        onImage = { bytes, mime ->
                            run(tr(R.string.msg_photo_updated, "Photo updated")) { ProfileRepository.uploadAvatar(bytes, mime) }
                        },
                        galleryLabel = tr(R.string.msg_change_photo, "Change photo"),
                        cameraLabel = tr(R.string.msg_camera, "Camera"),
                        squareCrop = true,
                    )
                        if (!profile.avatarUrl.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.msg_remove_photo),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFB4232E),
                                modifier = Modifier.clickable(enabled = !busy) {
                                    run(tr(R.string.msg_photo_removed, "Photo removed")) { ProfileRepository.deleteAvatar() }
                                },
                            )
                        }
                }
            }
        }

        // ── Details (all roles) ───────────────────────────────────────
        SettingsCard {
            SectionHeading(FoodBuzzIcons.Edit, stringResource(R.string.details))
            FoodBuzzTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = stringResource(R.string.display_name),
                iconRes = FoodBuzzIcons.Person,
            )
            FoodBuzzTextField(
                value = phone,
                onValueChange = { phone = it.asciiDigits() },
                placeholder = tr(R.string.msg_phone_optional, "Phone (optional)"),
                iconRes = FoodBuzzIcons.Phone,
                keyboardType = KeyboardType.Phone,
            )
            FoodBuzzPrimaryButton(
                text = if (busy) tr(R.string.msg_saving, "Saving…") else stringResource(R.string.save_details),
                enabled = !busy,
                onClick = {
                    val trimmedPhone = phone.trim().ifBlank { null }
                    run(tr(R.string.msg_details_saved, "Details saved")) { ProfileRepository.saveDetails(name.trim(), trimmedPhone) }
                },
            )
        }

        // ── Password (all roles) ──────────────────────────────────────
        if (profile.canChangePassword) {
            SettingsCard {
                SectionHeading(FoodBuzzIcons.Lock, stringResource(R.string.change_password))
                FoodBuzzPasswordField(value = currentPassword, onValueChange = { currentPassword = it }, placeholder = stringResource(R.string.current_password))
                FoodBuzzPasswordField(value = newPassword, onValueChange = { newPassword = it }, placeholder = tr(R.string.msg_new_password_8_chars, "New password (8+ chars)"))
                FoodBuzzPrimaryButton(
                    text = if (busy) tr(R.string.msg_updating, "Updating…") else stringResource(R.string.change_password),
                    enabled = !busy && currentPassword.isNotEmpty() && newPassword.length >= 8,
                    onClick = {
                        run(tr(R.string.msg_password_changed, "Password changed")) {
                            ProfileRepository.changePassword(currentPassword, newPassword)
                            currentPassword = ""
                            newPassword = ""
                        }
                    },
                )
            }
        }

        // ── Notifications (all roles) ─────────────────────────────────
        if (profile.canEditNotifications) {
            SettingsCard {
                SectionHeading(FoodBuzzIcons.Bell, stringResource(R.string.notifications))
                SettingsSwitchRow(
                    iconRes = FoodBuzzIcons.Bell,
                    label = stringResource(R.string.order_updates),
                    checked = notifications,
                    enabled = !busy,
                    onCheckedChange = { value ->
                        notifications = value
                        run(tr(R.string.msg_notification_settings_saved, "Notification settings saved")) { ProfileRepository.saveSettings(value, offers) }
                    },
                )
                SettingsSwitchRow(
                    iconRes = FoodBuzzIcons.Tag,
                    label = stringResource(R.string.promotions),
                    checked = offers,
                    enabled = !busy,
                    onCheckedChange = { value ->
                        offers = value
                        run(tr(R.string.msg_notification_settings_saved, "Notification settings saved")) { ProfileRepository.saveSettings(notifications, value) }
                    },
                )
            }
        }

        // ── Restaurant branding (owner-own / admin-any) ───────────────
        if (profile.brandingAccess != "none" && target != null) {
            SettingsCard {
                SectionHeading(FoodBuzzIcons.Store, tr(R.string.msg_restaurant_branding, "Restaurant branding"))
                Text(
                    if (adminAuthorized) tr(R.string.msg_authorized_admin_view_changes_apply_to_the_selected, "Authorized admin view — changes apply to the selected restaurant.")
                    else tr(R.string.msg_logo_cover_and_gallery_for_your_restaurant_your_acco, "Logo, cover and gallery for your restaurant. Your account photo above stays separate."),
                    fontSize = 12.5.sp,
                    color = BuzzSecondary,
                    lineHeight = 17.sp,
                )
                if (brandingRestaurants.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(brandingRestaurants, key = { _, t -> t.id }) { _, t ->
                            val selected = t.id == target.id
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) Maroon else Color.White)
                                    .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
                                    .clickable { brandingTargetId = t.id }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    t.name,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) Color.White else BuzzSecondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                BrandingImageRow(
                    label = tr(R.string.msg_logo, "Logo"),
                    onRemove = if (logoId != null) {
                        {
                            logoId = null
                            persistBranding(null, coverId, galleryIds)
                        }
                    } else {
                        null
                    },
                    url = if (logoId == target.logoImageId) target.logoUrl else logoId?.let { ApiClient.absoluteImageUrl("/v1/partner/images/$it") },
                    busy = busy,
                    onImage = { bytes, mime ->
                        run(tr(R.string.msg_logo_updated, "Logo updated")) {
                            val id = ProfileRepository.uploadBrandingImage(bytes, mime, adminAuthorized)
                            logoId = id
                            ProfileRepository.updateBranding(target.id, id, coverId, galleryIds, adminAuthorized)
                        }
                    },
                )
                BrandingImageRow(
                    label = tr(R.string.msg_cover, "Cover"),
                    onRemove = if (coverId != null) {
                        {
                            coverId = null
                            persistBranding(logoId, null, galleryIds)
                        }
                    } else {
                        null
                    },
                    url = if (coverId == target.coverImageId) target.coverUrl else coverId?.let { ApiClient.absoluteImageUrl("/v1/partner/images/$it") },
                    busy = busy,
                    onImage = { bytes, mime ->
                        run(tr(R.string.msg_cover_updated, "Cover updated")) {
                            val id = ProfileRepository.uploadBrandingImage(bytes, mime, adminAuthorized)
                            coverId = id
                            ProfileRepository.updateBranding(target.id, logoId, id, galleryIds, adminAuthorized)
                        }
                    },
                )

                Text(stringResource(R.string.msg_gallery), fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(galleryIds, key = { _, id -> id }) { idx, id ->
                        val url = galleryUrls.getOrNull(idx) ?: ApiClient.absoluteImageUrl("/v1/partner/images/$id")
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFFF8EFD9)),
                        ) {
                            AsyncImage(
                                model = url,
                                contentDescription = tr(R.string.msg_gallery_photo, "Gallery photo"),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(64.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MaroonDark.copy(alpha = 0.75f))
                                    .clickable {
                                        val newIds = galleryIds.filterIndexed { i, _ -> i != idx }
                                        val newUrls = galleryUrls.filterIndexed { i, _ -> i != idx }
                                        galleryIds = newIds
                                        galleryUrls = newUrls
                                        persistBranding(logoId, coverId, newIds)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                FoodBuzzIcon(FoodBuzzIcons.Close, tint = Color.White, size = 11.dp)
                            }
                        }
                    }
                    item {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, Color(0xFFE9E0D4), RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .padding(10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzImagePicker(
                                onImage = { bytes, mime ->
                                    if (galleryIds.size >= 12) {
                                        error = tr(R.string.msg_gallery_is_limited_to_12_photos, "Gallery is limited to 12 photos")
                                        return@FoodBuzzImagePicker
                                    }
                                    run(tr(R.string.msg_gallery_updated, "Gallery updated")) {
                                        val id = ProfileRepository.uploadBrandingImage(bytes, mime, adminAuthorized)
                                        val newIds = galleryIds + id
                                        val newUrls = galleryUrls + (ApiClient.absoluteImageUrl("/v1/partner/images/$id") ?: "")
                                        galleryIds = newIds
                                        galleryUrls = newUrls
                                        ProfileRepository.updateBranding(target.id, logoId, coverId, newIds, adminAuthorized)
                                    }
                                },
                                galleryLabel = tr(R.string.msg_add, "Add"),
                                cameraLabel = tr(R.string.msg_camera, "Camera"),
                            )
                        }
                    }
                }
            }
        }

        // ── Verification management (authorized admins) ───────────────
        if (showVerification && profile.canManageVerification) {
            SettingsCard {
                SectionHeading(FoodBuzzIcons.Shield, tr(R.string.msg_verification, "Verification"))
                Text(
                    stringResource(R.string.msg_rider_verification_is_managed_from_admin_riders_paym),
                    fontSize = 13.sp,
                    color = BuzzSecondary,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    BuzzCard(Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    iconRes: Int,
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape).background(Color(0xFFFDECEC)),
            contentAlignment = Alignment.Center,
        ) {
            FoodBuzzIcon(iconRes, tint = Maroon, size = 19.dp)
        }
        Spacer(Modifier.width(10.dp))
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = BuzzInk, modifier = Modifier.weight(1f))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Maroon,
                checkedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFFE5E0DC),
                uncheckedThumbColor = Color.White,
            ),
        )
    }
}

@Composable
private fun BrandingImageRow(
    label: String,
    url: String?,
    busy: Boolean,
    onImage: (ByteArray, String) -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    Column {
        Text(label, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = MaroonDark)
        Text(
            when {
                busy -> tr(R.string.msg_uploading, "Uploading…")
                label == tr(R.string.msg_logo, "Logo") -> tr(R.string.msg_shown_on_your_restaurant_page, "Shown on your restaurant page")
                label == tr(R.string.msg_cover, "Cover") -> tr(R.string.msg_wide_banner_on_your_restaurant_page, "Wide banner on your restaurant page")
                else -> tr(R.string.msg_shown_in_your_restaurant_gallery, "Shown in your restaurant gallery")
            },
            fontSize = 12.sp,
            color = BuzzSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(88.dp)
                    .height(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFFF8EFD9)),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.ImageIcon, tint = Maroon, size = 22.dp)
                if (!url.isNullOrBlank()) {
                    AsyncImage(
                        model = ApiClient.absoluteImageUrl(url),
                        contentDescription = label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(88.dp, 56.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FoodBuzzImagePicker(onImage = onImage, galleryLabel = tr(R.string.msg_change, "Change"), cameraLabel = tr(R.string.msg_camera, "Camera"))
        if (onRemove != null && !url.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.msg_remove_1, label),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFB4232E),
                modifier = Modifier.clickable(enabled = !busy) { onRemove() },
            )
        }
    }
}
