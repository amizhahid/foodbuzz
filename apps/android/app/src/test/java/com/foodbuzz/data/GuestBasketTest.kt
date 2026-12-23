package com.foodbuzz.data

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GuestBasketTest {
    @Test fun restoresGroupedCartAndKeepsSeparateOptionsAndNotes() = runBlocking {
        var persisted: String? = null
        fun open() = GuestBasket(persisted) { persisted = it }
        suspend fun add(id: String, option: String? = null, note: String? = null) =
            open().add(JSONObject().put("menuItemId",id).put("qty",1).put("note",note)
                .put("optionIds",JSONArray(listOfNotNull(option)))) { request ->
                val vendor = if (id == "rice") "restaurant" else "grocery"
                JSONObject().put("menuItemId",id).put("name",id).put("restaurantId",vendor)
                    .put("restaurantName",vendor).put("businessType",vendor)
                    .put("unitPricePoisha",if (option == null) 1000 else 1500)
                    .put("modifiers",JSONArray(listOfNotNull(option?.let { JSONObject().put("optionId",it) })))
                    .also { assertFalse(request.has("note")) }
            }
        add("rice")
        add("rice")
        add("rice","large")
        add("rice",note="no salt")
        add("milk")
        val restored = open().read()
        assertEquals(5, restored.itemCount)
        assertEquals(4, restored.items.size)
        assertEquals(5500, restored.subtotalPoisha)
        assertEquals(listOf(4500,1000), restored.businesses.map { it.subtotalPoisha })
        assertNull(restored.restaurantId)
        open().edit(restored.items.first().id,qty=3)
        open().edit(restored.items.last().id,qty=0)
        val single = open().read()
        assertEquals("restaurant",single.restaurantId)
        assertEquals(5500,single.subtotalPoisha)
        assertEquals("no salt",single.items.last().note)
        open().clear()
        assertTrue(open().read().items.isEmpty())
    }
}
