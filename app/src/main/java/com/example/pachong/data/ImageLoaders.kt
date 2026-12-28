package com.example.pachong.data

import android.content.Context
import coil.ImageLoader
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** 图片加载器：为 B站 / 抖音 / X 图片附加防盗链 Referer，X 图片走同一代理设置 */
object ImageLoaders {

    private var biliImageLoader: ImageLoader? = null
    private var douyinImageLoader: ImageLoader? = null
    private var xImageLoader: ImageLoader? = null
    private var xProxyKey: String = ""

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

    /** X 图片加载器（带 Referer / 桌面 UA；手动代理设置变化时自动重建） */
    fun x(context: Context): ImageLoader {
        val proxy = XNet.proxyOrNull()
        val key = "${XProxyPrefs.host}:${XProxyPrefs.port}"
        if (xImageLoader != null && xProxyKey == key) return xImageLoader!!
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("Referer", "https://x.com/")
                    .header("User-Agent", XApi.DESKTOP_UA)
                    .build()
                chain.proceed(req)
            }
        if (proxy != null) builder.proxy(proxy)
        xImageLoader = ImageLoader.Builder(context).okHttpClient { builder.build() }.build()
        xProxyKey = key
        return xImageLoader!!
    }
}
