package com.foodbuzz.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// All line mutations run under ApiClient's existing cart mutex. Only confirmed
// snapshots are persisted; the authenticated cart never reads guest prices.
internal object GuestCart {
    private lateinit var prefs: SharedPreferences
    private const val CART = "lines"
    fun init(context: Context) {
        prefs = context.getSharedPreferences("guest-cart-v1", Context.MODE_PRIVATE)
    }

    private fun lines(key: String = CART) = guestRows(prefs.getString(key,null))
    private fun basket() = GuestBasket(prefs.getString(CART,null)) { prefs.edit().putString(CART,it).apply() }
    fun read() = basket().read()
    suspend fun add(body: JSONObject, preview: suspend (JSONObject) -> JSONObject) = basket().add(body,preview)
    fun edit(id: String, qty: Int? = null, note: String? = null) = basket().edit(id,qty,note)
    fun clear() = basket().clear()

    // Move the queue atomically into this account before the first network
    // request. A crash after a server commit reuses the same per-line key.
    private fun queue(email: String) = "pending:${email.lowercase()}"
    fun claim(email: String, checkout: Boolean) {
        val key = queue(email)
        val rows = lines(key) + lines()
        val editor = prefs.edit().remove(CART)
        if (rows.isNotEmpty()) editor.putString(key, JSONArray(rows).toString())
            .putBoolean("$key:checkout", checkout)
        editor.apply()
    }

    fun pending(email: String) = prefs.contains(queue(email))
    fun checkout(email: String) = prefs.getBoolean("${queue(email)}:checkout",false)
    fun firstName(email: String) = lines(queue(email)).firstOrNull()?.getString("name").orEmpty()
    fun removeFirst(email: String) {
        val key = queue(email)
        val rest = lines(key).drop(1)
        val editor = prefs.edit()
        if (rest.isEmpty()) editor.remove(key).remove("$key:checkout")
        else editor.putString(key, JSONArray(rest).toString())
        editor.apply()
    }

    suspend fun merge(email: String) {
        for (row in lines(queue(email))) {
            ApiClient.addToCart(row.getString("menuItemId"), row.getInt("qty"),
                row.optString("note").ifBlank { null }, optionIds(row), "guest:${row.getString("id")}")
            removeFirst(email)
        }
    }

    fun visit(): String {
        val now = System.currentTimeMillis()
        val old = prefs.getString("visit",null)
        if (old != null && now - prefs.getLong("started",0) in 0 until 86400000L) return old
        val id = UUID.randomUUID().toString()
        prefs.edit().putString("visit",id).putLong("started",now).putInt("stage",0).apply()
        return id
    }
    fun stage() = prefs.getInt("stage",0)
    fun reached(id: String, stage: Int) {
        if (prefs.getString("visit",null) == id && stage > stage()) prefs.edit().putInt("stage",stage).apply()
    }
    fun endVisit() = prefs.edit().remove("visit").remove("stage").apply()
}

private fun optionIds(row: JSONObject): List<String> {
    val mods = row.getJSONArray("modifiers")
    return List(mods.length()) { mods.getJSONObject(it).getString("optionId") }
}

private fun guestRows(json: String?): MutableList<JSONObject> {
    val array = JSONArray(json ?: "[]")
    return MutableList(array.length()) { array.getJSONObject(it) }
}

internal class GuestBasket(json: String?, private val save: (String) -> Unit) {
    private val rows = guestRows(json)
    fun read() = snapshot(rows)
    private fun store(rows: List<JSONObject>): CartState {
        val cart = snapshot(rows)
        save(JSONArray(rows).toString())
        return cart
    }

    private fun snapshot(rows: List<JSONObject>): CartState {
        val groups = rows.groupBy { it.getString("restaurantId") }
        val businesses = groups.map { (id, items) ->
            val first = items.first()
            JSONObject().put("id", id).put("name", first.getString("restaurantName"))
                .put("deliveryMode", first.optString("deliveryMode", "both"))
                .put("businessType", first.optString("businessType", "restaurant"))
                .put("items", JSONArray(items)).put("subtotalPoisha", items.sumOf { it.getInt("lineTotalPoisha") })
        }
        return ApiClient.parseCart(JSONObject().put("items", JSONArray(rows))
            .put("businesses", JSONArray(businesses)).put("restaurant", businesses.singleOrNull())
            .put("itemCount", rows.sumOf { it.getInt("qty") })
            .put("subtotalPoisha", rows.sumOf { it.getInt("lineTotalPoisha") }))
    }

    suspend fun add(body: JSONObject, preview: suspend (JSONObject) -> JSONObject): CartState {
        val options = body.getJSONArray("optionIds")
        val ids = List(options.length()) { options.getString(it) }.distinct().sorted()
        val note = body.optString("note").trim().take(200)
        val previous = rows.find { row ->
            row.getString("menuItemId") == body.getString("menuItemId") &&
                row.optString("note") == note && optionIds(row).sorted() == ids
        }
        val qty = body.getInt("qty") + (previous?.getInt("qty") ?: 0)
        if (qty !in 1..20) throw ApiException("qty_limit_exceeded")
        val row = preview(JSONObject().put("menuItemId", body.getString("menuItemId"))
            .put("qty", qty).put("optionIds", JSONArray(ids)))
        row.put("id", previous?.getString("id") ?: UUID.randomUUID().toString())
            .put("note", note.ifBlank { null }).put("qty", qty)
            .put("lineTotalPoisha", qty * row.getInt("unitPricePoisha"))
        if (previous == null) rows.add(row) else rows[rows.indexOf(previous)] = row
        return store(rows)
    }

    fun edit(id: String, qty: Int? = null, note: String? = null): CartState {
        val row = rows.find { it.getString("id") == id } ?: throw ApiException("item_unavailable")
        when {
            qty == null -> row.put("note", note?.trim()?.take(200)?.ifBlank { null })
            qty == 0 -> rows.remove(row)
            qty in 1..20 -> row.put("qty",qty).put("lineTotalPoisha",qty * row.getInt("unitPricePoisha"))
            else -> throw ApiException("qty_limit_exceeded")
        }
        return store(rows)
    }

    fun clear(): CartState { rows.clear(); return store(rows) }
}
