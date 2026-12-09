package com.flatcode.multicolors

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.allowHardware
import coil3.request.crossfade
import io.selimdawa.multicolors.MultiColorManager
import okio.Path.Companion.toPath

class Application : Application(), SingletonImageLoader.Factory {

    override fun onCreate() {
        super.onCreate()
        //MultiColorManager.excludedThemeIds = setOf("G2_1")
        MultiColorManager.init(this)
    }

    override fun newImageLoader(context: Context): ImageLoader {
        return ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder().maxSizePercent(context, 0.25).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache").absolutePath.toPath())
                    .maxSizeBytes(50L * 1024 * 1024)
                    .build()
            }
            .crossfade(true)
            .allowHardware(false)
            .build()
    }
}