package com.foodbuzz

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * App entry point. Provides a custom Coil [ImageLoader] whose OkHttp client
 * sends a descriptive User-Agent. Wikimedia (and similar CDNs) reject Coil's
 * default "okhttp/x.y.z" user-agent with HTTP 403, which made every
 * restaurant/food photo silently fail to load on-device.
 */
class FoodBuzzApp : Application(), ImageLoaderFactory {

    override fun newImageLoader(): ImageLoader {
        val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(
                Interceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .header("User-Agent", USER_AGENT)
                            .build(),
                    )
                },
            )
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .crossfade(true)
            .build()
    }

    companion object {
        const val USER_AGENT = "FoodBuzz/1.0 (Android; com.foodbuzz; food-delivery-app)"
    }
}
