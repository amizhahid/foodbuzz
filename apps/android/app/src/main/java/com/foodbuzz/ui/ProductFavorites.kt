package com.foodbuzz.ui

import com.foodbuzz.R
import androidx.compose.runtime.*
import com.foodbuzz.data.ApiClient
import com.foodbuzz.data.FavoritesData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal val LocalProductFavorites = staticCompositionLocalOf<ProductFavorites> {
    error(tr(R.string.msg_product_favourites_require_the_customer_workspace, "Product favourites require the customer workspace"))
}

/** Customer-shell lifetime, like CartQuantitySync. Menu item IDs are unique across stores. */
internal class ProductFavorites(
    private val scope: CoroutineScope,
    private val onError: (String) -> Unit,
    private val read: suspend () -> FavoritesData = ApiClient::fetchUnifiedFavorites,
    private val write: suspend (String, String, Boolean) -> Unit = { type, id, saved ->
        if (saved) ApiClient.addProductFavorite(type, id) else ApiClient.removeProductFavorite(type, id)
    },
) {
    var onGuestLogin: (() -> Unit)? = null
    var data by mutableStateOf<FavoritesData?>(null)
        private set
    var ids by mutableStateOf(emptySet<String>())
        private set
    var loadFailed by mutableStateOf(false)
        private set
    private val pending = mutableStateMapOf<String, Boolean>()
    private val beforeLoad = mutableMapOf<String, String>()
    val writing get() = pending.isNotEmpty()
    private var revision = 0L
    private var reading: Job? = null
    private var reconcile = false

    fun restaurantRemoved(id: String) {
        revision++
        data = data?.let { it.copy(restaurants = it.restaurants.filterNot { store -> store.id == id }) }
    }

    fun refresh() {
        if (writing) return
        val token = ++revision
        loadFailed = false
        val previous = reading
        reading = scope.launch {
            try {
                // ApiClient coalesces identical in-flight GETs. Never reuse a
                // pre-write response for a post-write navigation refresh.
                previous?.join()
                if (token != revision) return@launch
                val saved = read()
                if (token != revision) return@launch
                data = saved
                ids = (saved.food + saved.grocery).mapTo(mutableSetOf()) { it.id }
                val queued = beforeLoad.toMap()
                beforeLoad.clear()
                queued.forEach { (id, type) -> if (id !in ids) toggle(type, id) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (token == revision) {
                    loadFailed = true
                    if (beforeLoad.isNotEmpty()) {
                        beforeLoad.clear()
                        ids = emptySet()
                        onError(tr(R.string.msg_couldn_t_load_favourites_please_try_again, "Couldn't load favourites. Please try again."))
                    }
                }
            }
        }
    }

    fun toggle(type: String, id: String) {
        onGuestLogin?.let { it(); return }
        if (data == null) {
            // The first catalogue render can beat the initial favourites GET.
            if (beforeLoad.remove(id) == null) beforeLoad[id] = type
            ids = beforeLoad.keys.toSet()
            if (loadFailed) refresh()
            return
        }
        revision++
        val original = id in ids
        ids = if (original) ids - id else ids + id
        // One writer per product. Later taps update the desired state immediately.
        if (pending.put(id, !original) != null) return
        scope.launch {
            var confirmed = original
            try {
                while (confirmed != pending.getValue(id)) {
                    val target = pending.getValue(id)
                    write(type, id, target)
                    confirmed = target
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                ids = if (confirmed) ids + id else ids - id
                reconcile = true
                onError(tr(R.string.msg_couldn_t_update_favourite_please_try_again, "Couldn't update favourite. Please try again."))
            } finally {
                pending.remove(id)
                if (!writing && reconcile) {
                    reconcile = false
                    refresh()
                }
            }
        }
    }
}
