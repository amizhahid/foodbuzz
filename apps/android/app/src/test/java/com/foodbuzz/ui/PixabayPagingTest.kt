package com.foodbuzz.ui

import com.foodbuzz.data.PixabayImage
import org.junit.Assert.assertEquals
import org.junit.Test

class PixabayPagingTest {
    private fun img(id: Long) = PixabayImage(
        id = id, previewUrl = "https://cdn.pixabay.com/$id.jpg", fullUrl = "",
        sourcePage = "", contributor = "tester", width = 100, height = 100,
    )

    @Test fun appendedPagesDropRepeatedPhotoIds() {
        // Pixabay can repeat a hit on a later page; the picker grid keys
        // items by photo ID, so a repeat must never reach the grid.
        val page1 = (1L..12L).map(::img)
        val page2 = listOf(11L, 12L, 13L, 13L, 14L).map(::img)
        val merged = appendPixabayResults(page1, page2)
        assertEquals((1L..14L).toList(), merged.map { it.id })
        assertEquals(merged.map { it.id }.distinct(), merged.map { it.id })
    }

    @Test fun appendingEmptyPageKeepsExistingResults() {
        val page1 = (1L..3L).map(::img)
        assertEquals(page1, appendPixabayResults(page1, emptyList()))
    }
}
