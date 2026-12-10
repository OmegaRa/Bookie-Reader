package com.example.bookiereader

import android.app.Application
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

class BookieReaderApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    lateinit var imageLoader: ImageLoader
        private set

    override fun onCreate() {
        super.onCreate()
        // Initialize with default unauthenticated client; updated after login
        imageLoader = buildImageLoader(OkHttpClient())
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun updateAuthenticatedClient(client: OkHttpClient) {
        val oldLoader = if (::imageLoader.isInitialized) imageLoader else null
        imageLoader = buildImageLoader(client)
        if (oldLoader != null) {
            oldLoader.memoryCache?.clear()
            appScope.launch {
                try {
                    oldLoader.diskCache?.clear()
                } catch (_: Exception) {}
                oldLoader.shutdown()
            }
        }
    }

    fun resetToUnauthenticatedClient() {
        updateAuthenticatedClient(OkHttpClient())
    }

    private fun buildImageLoader(client: OkHttpClient): ImageLoader {
        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizePercent(0.02)
                    .build()
            }
            .crossfade(true)
            .build()
    }
}
