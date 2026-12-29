package io.github.hoomarck.singboxmd.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap

/**
 * Small bounded cache of package icons keyed by package name. Icons are decoded
 * lazily on an IO dispatcher when a visible row misses; the main thread only
 * calls [getCached] so scrolling never performs PackageManager IPC or decoding.
 */
object AppIconCache {
    // Most devices have 150-350 installed packages; keeping decoded icons only
    // for rows the user actually saw avoids eagerly decoding hundreds of icons.
    private const val MAX_ENTRIES = 512
    private val cache = LruCache<String, ImageBitmap>(MAX_ENTRIES)

    /** Pure in-memory lookup: never touches PackageManager. */
    fun getCached(packageName: String?): ImageBitmap? {
        if (packageName.isNullOrBlank()) return null
        return cache.get(packageName)
    }

    /** Loads a missing icon; call from an IO dispatcher, never from composition. */
    fun get(context: Context, packageName: String?): ImageBitmap? {
        if (packageName.isNullOrBlank()) return null
        cache.get(packageName)?.let { return it }
        val loaded = load(context.applicationContext, packageName)
        if (loaded != null) cache.put(packageName, loaded)
        return loaded
    }

    private fun load(context: Context, packageName: String): ImageBitmap? {
        return try {
            context.packageManager.getApplicationIcon(packageName).toImageBitmap(96)
        } catch (_: Exception) {
            null
        }
    }

    private fun Drawable.toImageBitmap(sizePx: Int): ImageBitmap {
        if (this is BitmapDrawable && bitmap != null && !bitmap.isRecycled) {
            val source = bitmap
            if (source.width == sizePx && source.height == sizePx) return source.asImageBitmap()
            val scaled = Bitmap.createScaledBitmap(source, sizePx, sizePx, true)
            return scaled.asImageBitmap()
        }
        val target = createBitmap(sizePx, sizePx)
        val canvas = Canvas(target)
        setBounds(0, 0, sizePx, sizePx)
        draw(canvas)
        return target.asImageBitmap()
    }
}
