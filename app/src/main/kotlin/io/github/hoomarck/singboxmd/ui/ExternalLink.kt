package io.github.hoomarck.singboxmd.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Opens an http(s) URL in the user's browser without letting a missing handler crash the app. */
@SuppressLint("UseKtx")
fun openExternalUrl(context: Context, url: String): Boolean {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    if (uri.scheme != "https" && uri.scheme != "http") return false
    return runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    }.isSuccess
}
