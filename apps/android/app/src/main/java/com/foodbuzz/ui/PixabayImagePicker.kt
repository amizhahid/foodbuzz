package com.foodbuzz.ui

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.PixabayImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Appends a newly loaded Pixabay page, dropping photos whose ID is already
 * present. Pixabay occasionally repeats a hit across page boundaries; the
 * picker grid keys items by photo ID, and a duplicated key crashes the app
 * ("Key … was already used") — typically a few "See more" taps in.
 */
internal fun appendPixabayResults(existing: List<PixabayImage>, incoming: List<PixabayImage>): List<PixabayImage> =
    (existing + incoming).distinctBy { it.id }

/**
 * Shared Pixabay image picker for partner product/menu photos.
 * Search goes through the backend (key stays server-side, results cached
 * 24h there); selecting imports the photo into permanent FoodBuzz storage
 * server-side and returns its FoodBuzz URL — Pixabay CDN URLs are never
 * saved as product images. Nothing is applied until the owner confirms.
 */
@Composable
fun PixabayImagePickerDialog(
    initialQuery: String,
    onDismiss: () -> Unit,
    onSelected: (String) -> Unit,
) {
    var query by remember { mutableStateOf(initialQuery) }
    var results by remember { mutableStateOf<List<PixabayImage>>(emptyList()) }
    var totalHits by remember { mutableStateOf(0) }
    var page by remember { mutableStateOf(1) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun search(pageToLoad: Int) {
        if (loadingMore) return
        val q = query.trim()
        if (q.length < 2) {
            error = tr(R.string.msg_enter_at_least_2_characters_to_search, "Enter at least 2 characters to search.")
            return
        }
        searchJob?.cancel()
        val append = pageToLoad > 1
        if (append) loadingMore = true else loading = true
        error = null
        android.util.Log.d("FBPixabay", "search_start q='$q' page=$pageToLoad")
        searchJob = scope.launch {
            try {
                val res = ApiClient.searchPixabayImages(q, pageToLoad)
                android.util.Log.d("FBPixabay", "search_ok page=$pageToLoad total=${res.totalHits} returned=${res.results.size}")
                if (currentCoroutineContext().isActive) {
                    results = if (append) appendPixabayResults(results, res.results) else res.results.distinctBy { it.id }
                    totalHits = res.totalHits
                    page = res.page
                    searched = true
                    if (!append) selectedId = null
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.d(
                    "FBPixabay",
                    "search_error ${if (e is com.foodbuzz.data.ApiException) e.code else e.javaClass.simpleName}",
                )
                if (currentCoroutineContext().isActive) error = friendlyNetworkError(e)
            } finally {
                if (currentCoroutineContext().isActive) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        android.util.Log.d("FBPixabay", "dialog_opened initialQueryLen=${initialQuery.length}")
        if (initialQuery.isNotBlank()) search(1)
    }

    val selected = results.firstOrNull { it.id == selectedId }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            modifier = Modifier.fillMaxWidth(),
        ) {
            PixabayPickerContent(
                query = query,
                onQueryChange = { query = it },
                onSearch = { search(1) },
                results = results,
                selectedId = selectedId,
                onSelect = { selectedId = it },
                loading = loading,
                loadingMore = loadingMore,
                error = error,
                canLoadMore = results.isNotEmpty() && results.size < totalHits,
                onLoadMore = { search(page + 1) },
                onCancel = onDismiss,
                confirming = confirming,
                confirmEnabled = selected != null && !confirming,
                onConfirm = {
                    val sel = selected ?: return@PixabayPickerContent
                    confirming = true
                    error = null
                    android.util.Log.d("FBPixabay", "import_start pixabayId=${sel.id}")
                    scope.launch {
                        runCatching { ApiClient.selectPixabayImage(sel.id) }
                            .onSuccess { url ->
                                android.util.Log.d("FBPixabay", "import_ok urlPath=${url.take(40)}")
                                onSelected(url)
                            }
                            .onFailure { e ->
                                if (e is kotlinx.coroutines.CancellationException) throw e
                                android.util.Log.d(
                                    "FBPixabay",
                                    "import_error ${if (e is com.foodbuzz.data.ApiException) e.code else e.javaClass.simpleName}",
                                )
                                error = friendlyNetworkError(e)
                            }
                        confirming = false
                    }
                },
            )
        }
    }
}

/** Pure rendering of the picker (state hoisted by [PixabayImagePickerDialog]). */
@Composable
internal fun PixabayPickerContent(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<PixabayImage>,
    selectedId: Long?,
    onSelect: (Long) -> Unit,
    loading: Boolean,
    loadingMore: Boolean,
    error: String?,
    canLoadMore: Boolean,
    onLoadMore: () -> Unit,
    onCancel: () -> Unit,
    confirming: Boolean,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
) {
    val selected = results.firstOrNull { it.id == selectedId }
    Column(
        modifier = Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.msg_find_images),
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold,
                color = BuzzInk,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                FoodBuzzIcon(FoodBuzzIcons.Close, tint = BuzzSecondary, size = 20.dp)
            }
        }
        Text(
            stringResource(R.string.msg_photos_from_pixabay_tap_a_photo_to_preview_then_conf),
            fontSize = 12.5.sp,
            color = BuzzSecondary,
            lineHeight = 17.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Buzz.gap), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.msg_search_food_photos), color = Color(0xFF9A909D)) },
                leadingIcon = { FoodBuzzIcon(FoodBuzzIcons.Search, tint = Maroon, size = 18.dp) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.weight(1f).bringFocusedIntoView(),
            )
            Button(
                onClick = onSearch,
                enabled = !loading && !loadingMore,
                shape = Buzz.pill,
                colors = ButtonDefaults.buttonColors(containerColor = Maroon, contentColor = Color.White),
                modifier = Modifier.height(48.dp),
            ) { Text(stringResource(R.string.search), fontWeight = FontWeight.Bold) }
        }

        when {
            loading && results.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().height(220.dp),
                contentAlignment = Alignment.Center,
            ) { BrandLoader() }
            error != null && results.isEmpty() -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(error, fontSize = 13.5.sp, color = Buzz.error, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = onSearch) { Text(stringResource(R.string.retry), fontWeight = FontWeight.Bold, color = Maroon) }
            }
            results.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().height(160.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.msg_no_photos_found_try_another_search),
                    fontSize = 13.5.sp,
                    color = BuzzSecondary,
                )
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(Buzz.gap),
                    verticalArrangement = Arrangement.spacedBy(Buzz.gap),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                ) {
                    items(results.distinctBy { it.id }, key = { it.id }) { img ->
                        val isSel = img.id == selectedId
                        Column {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFF8EFD9))
                                    .then(
                                        if (isSel) Modifier.border(2.5.dp, Maroon, RoundedCornerShape(12.dp))
                                        else Modifier,
                                    )
                                    .clickable { onSelect(img.id) },
                                contentAlignment = Alignment.Center,
                            ) {
                                AsyncImage(
                                    model = img.previewUrl,
                                    contentDescription = img.contributor,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (isSel) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(5.dp)
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Maroon)
                                            .border(2.dp, Color.White, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 12.dp)
                                    }
                                }
                            }
                            Text(
                                "@${img.contributor}",
                                fontSize = 10.sp,
                                color = Color(0xFF9A909D),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (canLoadMore) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        TextButton(onClick = onLoadMore, enabled = !loadingMore) {
                            if (loadingMore) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Maroon, strokeWidth = 2.5.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.msg_loading), color = Maroon, fontWeight = FontWeight.Bold)
                            } else {
                                Text(stringResource(R.string.msg_load_more_photos), color = Maroon, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (error != null && results.isNotEmpty()) {
            Text(error, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Buzz.error)
        }

        Text(
            if (selected != null) {
                tr(R.string.msg_photo_by_1_via_pixabay_tap_use_this_photo_to_save_it, "Photo by @%1\$s via Pixabay · tap “Use this photo” to save it to your product.", selected.contributor)
            } else {
                tr(R.string.msg_photos_via_pixabay_pixabay_com_credited_on_selection, "Photos via Pixabay · pixabay.com — credited on selection.")
            },
            fontSize = 11.5.sp,
            color = Color(0xFF9A909D),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(Buzz.pill)
                    .background(Color.White)
                    .border(1.5.dp, Maroon, Buzz.pill)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.cancel), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Maroon)
            }
            Button(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = Modifier.weight(1.3f).height(48.dp),
                shape = Buzz.pill,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Maroon,
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFFF3E4D8),
                    disabledContentColor = Color(0xFF9A909D),
                ),
            ) {
                if (confirming) {
                    CircularProgressIndicator(modifier = Modifier.size(17.dp), color = Color.White, strokeWidth = 2.5.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.msg_saving_photo), fontWeight = FontWeight.Bold)
                } else {
                    FoodBuzzIcon(FoodBuzzIcons.Check, tint = Color.White, size = 17.dp)
                    Spacer(Modifier.width(7.dp))
                    Text(stringResource(R.string.msg_use_this_photo), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
