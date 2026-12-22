package io.github.hoomarck.singboxmd.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Small bounded cache of package icons keyed by package name. Preloading runs
 * on the controller's IO scope; rows only perform a fast lookup while scrolling.
 */
object AppIconCache {
    // Most devices have 150-350 installed packages; keeping all decoded icons
    // resident avoids main-thread PackageManager work while scrolling.
    private const val MAX_ENTRIES = 512
    private val cache = LruCache<String, ImageBitmap>(MAX_ENTRIES)

    fun preload(context: Context, packageNames: List<String>) {
        val app = context.applicationContext
        for (pkg in packageNames) {
            if (cache.get(pkg) != null) continue
            load(app, pkg)?.let { cache.put(pkg, it) }
        }
    }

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
        val target = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        setBounds(0, 0, sizePx, sizePx)
        draw(canvas)
        return target.asImageBitmap()
    }
}
