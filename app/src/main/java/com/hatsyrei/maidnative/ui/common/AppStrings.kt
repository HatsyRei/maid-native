package com.hatsyrei.maidnative.ui.common

import android.content.Context
import androidx.annotation.StringRes
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.data.prefs.AppLocale
import com.hatsyrei.maidnative.data.remote.HttpStatusException
import com.hatsyrei.maidnative.data.remote.NoLocalAddressException

/** A string in the app's language; below Android 13 the application context keeps the system one. */
internal fun Context.appString(@StringRes id: Int, vararg args: Any?): String =
    AppLocale.wrap(this).getString(id, *args)

/** What to tell the user about a failed request. Library messages (DNS, sockets, TLS) are passed through as worded. */
internal fun Throwable.userMessage(context: Context): String? = when (this) {
    is HttpStatusException -> when {
        code != null && detail != null -> context.appString(R.string.error_http_status_detail, code, detail)
        code != null -> context.appString(R.string.error_http_status, code)
        else -> context.appString(R.string.error_request_failed)
    }
    is NoLocalAddressException -> context.appString(R.string.error_scan_no_address)
    else -> message
}
