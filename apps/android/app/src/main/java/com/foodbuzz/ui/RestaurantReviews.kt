package com.foodbuzz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodbuzz.data.RestaurantReview
import com.foodbuzz.data.ReviewsData

/** Star row for a single review (filled gold up to [rating]). */
@Composable
fun ReviewStars(rating: Int, size: androidx.compose.ui.unit.Dp = 15.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 1..5) {
            FoodBuzzIcon(
                FoodBuzzIcons.Star,
                tint = if (i <= rating) BrandGold else Color(0xFFD8CDBB),
                size = size,
            )
        }
    }
}

/**
 * Reviews tab content: aggregate summary with distribution, sort control,
 * write entry point, and verified-order review cards (owner replies and
 * own-review edit/delete included). Rendered inside the restaurant
 * page's Menu/Offers/Reviews/Info tab host.
 */
@Composable
fun ReviewsTabContent(
    data: ReviewsData?,
    sort: String,
    onSortChange: (String) -> Unit,
    onWriteReview: () -> Unit,
    onEditReview: (RestaurantReview) -> Unit,
    onDeleteReview: (RestaurantReview) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        // Summary card: average + count + distribution bars.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            formatRating(data?.ratingAvg ?: 0.0),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color(0xFF24132F),
                        )
                        RatingRow(ratingAvg = data?.ratingAvg ?: 0.0, ratingCount = data?.ratingCount ?: 0)
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val total = (data?.ratingCount ?: 0).coerceAtLeast(1)
                        for (stars in 5 downTo 1) {
                            val count = data?.distribution?.get(stars) ?: 0
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("$stars", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF756B78), modifier = Modifier.width(14.dp))
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xFFF0E2D6)),
                                ) {
                                    if (count > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(fraction = count.toFloat() / total)
                                                .height(8.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(BrandGold),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("$count", fontSize = 11.5.sp, color = Color(0xFF756B78), modifier = Modifier.width(22.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ExploreSortChip("Newest", sort == "newest") { onSortChange("newest") }
                    Spacer(Modifier.width(8.dp))
                    ExploreSortChip("Highest rated", sort == "highest") { onSortChange("highest") }
                    Spacer(Modifier.weight(1f))
                    FoodBuzzPrimaryButton(
                        text = "Write a review",
                        onClick = onWriteReview,
                        modifier = Modifier.width(150.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))

        if (data == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                BrandLoader()
            }
            return
        }
        if (data.items.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    modifier = Modifier.size(72.dp).clip(CircleShape).background(Color(0xFFF8EFD9)),
                    contentAlignment = Alignment.Center,
                ) {
                    FoodBuzzIcon(FoodBuzzIcons.Star, tint = BrandGold, size = 34.dp)
                }
                Spacer(Modifier.height(12.dp))
                Text("No reviews yet", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color(0xFF390014))
                Spacer(Modifier.height(4.dp))
                Text(
                    "Be the first to review this restaurant after a delivered order.",
                    fontSize = 13.sp,
                    color = Color(0xFF756B78),
                )
            }
            return
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(data.items, key = { it.id }) { review ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                review.customerName,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF24132F),
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            if (review.orderId != null) {
                                FoodBuzzIcon(FoodBuzzIcons.Shield, tint = Color(0xFF15803D), size = 13.dp)
                                Spacer(Modifier.width(3.dp))
                                Text("Verified order", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF15803D))
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(formatTime(review.createdAt), fontSize = 11.5.sp, color = Color(0xFF9A909D))
                        }
                        Spacer(Modifier.height(5.dp))
                        ReviewStars(review.rating)
                        review.comment?.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.height(6.dp))
                            Text(it, fontSize = 13.5.sp, color = Color(0xFF24132F), lineHeight = 19.sp)
                        }
                        review.ownerReply?.takeIf { it.isNotBlank() }?.let { reply ->
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFFFFF9F2))
                                    .border(1.dp, Color(0xFFF0E2D6), RoundedCornerShape(12.dp))
                                    .padding(10.dp),
                            ) {
                                Column {
                                    Text("Response from the restaurant", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                    Spacer(Modifier.height(2.dp))
                                    Text(reply, fontSize = 12.5.sp, color = Color(0xFF4A4450), lineHeight = 17.sp)
                                }
                            }
                        }
                        if (review.mine) {
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onEditReview(review) }) {
                                    Text("Edit", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Maroon)
                                }
                                TextButton(onClick = { onDeleteReview(review) }) {
                                    Text("Delete", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFFB4232E))
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
private fun ExploreSortChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Maroon else Color.White)
            .border(1.dp, if (selected) Maroon else Color(0xFFE9E0D4), RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else Color(0xFF756B78),
            maxLines = 1,
        )
    }
}

/** Star-rating + comment editor used for both writing and editing a review. */
@Composable
fun ReviewEditorDialog(
    title: String,
    initialRating: Int,
    initialComment: String,
    onDismiss: () -> Unit,
    onSubmit: (rating: Int, comment: String?) -> Unit,
) {
    var rating by remember { mutableStateOf(initialRating.coerceIn(0, 5)) }
    var comment by remember { mutableStateOf(initialComment) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (star in 1..5) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (star <= rating) Color(0xFFFFF3D9) else Color(0xFFF6EFE9))
                                .clickable { rating = star },
                            contentAlignment = Alignment.Center,
                        ) {
                            FoodBuzzIcon(
                                FoodBuzzIcons.Star,
                                tint = if (star <= rating) BrandGold else Color(0xFFC9BFB4),
                                size = 22.dp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = comment,
                    onValueChange = { if (it.length <= 500) comment = it },
                    label = { Text("Your review (optional)") },
                    placeholder = { Text("How was the food and delivery?") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth().bringFocusedIntoView(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = rating in 1..5,
                onClick = { onSubmit(rating, comment.trim().ifBlank { null }) },
            ) { Text("Submit review", fontWeight = FontWeight.ExtraBold, color = Maroon) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF756B78)) }
        },
    )
}
