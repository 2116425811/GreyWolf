package com.example.pachong.data

import android.content.Context
import coil.ImageLoader
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** 图片加载器：为 B站 / 抖音图片附加防盗链 Referer */
object ImageLoaders {

    private var biliImageLoader: ImageLoader? = null
    private var douyinImageLoader: ImageLoader? = null

    /** B站图片加载器（带防盗链 Referer） */
    fun bili(context: Context): ImageLoader {
        biliImageLoader?.let { return it }
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Referer", "https://www.bilibili.com")
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                chain.proceed(req)
            }.build()
        biliImageLoader = ImageLoader.Builder(context).okHttpClient { client }.build()
        return biliImageLoader!!
    }

    /** 抖音图片加载器（带 Referer） */
    fun douyin(context: Context): ImageLoader {
        douyinImageLoader?.let { return it }
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Referer", "https://www.douyin.com/")
                    .header("User-Agent", "Mozilla/5.0")
                    .build()
                chain.proceed(req)
            }.build()
        douyinImageLoader = ImageLoader.Builder(context).okHttpClient { client }.build()
        return douyinImageLoader!!
    }
}
