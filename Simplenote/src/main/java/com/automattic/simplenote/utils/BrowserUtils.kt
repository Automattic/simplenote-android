package com.automattic.simplenote.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ContextThemeWrapper
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.webkit.WebViewCompat
import com.automattic.simplenote.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object BrowserUtils {
    const val URL_WEB_VIEW = "https://play.google.com/store/apps/details?id=com.google.android.webview"

    private var sIsWebViewInstalled: Boolean? = null

    @JvmStatic
    fun isBrowserInstalled(context: Context): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(context.getString(R.string.simperium_url)))
        return intent.resolveActivity(context.packageManager) != null
    }

    @JvmStatic
    fun isWebViewInstalled(context: Context): Boolean {
        if (sIsWebViewInstalled == null) {
            sIsWebViewInstalled = try {
                WebViewCompat.getCurrentWebViewPackage(context) != null
            } catch (exception: Exception) {
                false
            }
        }
        return sIsWebViewInstalled == true
    }

    @VisibleForTesting
    @JvmStatic
    fun resetIsWebViewInstalledForTesting() {
        sIsWebViewInstalled = null
    }

    @JvmStatic
    fun copyToClipboard(base: Context, url: String?): Boolean {
        val context = ContextThemeWrapper(base, base.theme)
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = ClipData.newPlainText(context.getString(R.string.app_name), url)
            if (clipboard != null) {
                clipboard.setPrimaryClip(clip)
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    @JvmStatic
    fun launchBrowserOrShowError(context: Context, url: String) {
        if (isBrowserInstalled(context)) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } else {
            showDialogErrorBrowser(context, url)
        }
    }

    @JvmStatic
    fun showDialogErrorBrowser(base: Context, url: String) {
        val context = ContextThemeWrapper(base, base.theme)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.simperium_dialog_title_error_browser)
            .setMessage(R.string.simperium_error_browser)
            .setNeutralButton(R.string.simperium_dialog_button_copy_url) { _, _ ->
                if (copyToClipboard(context, url)) {
                    Toast.makeText(context, R.string.simperium_error_browser_copy_success, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, R.string.simperium_error_browser_copy_failure, Toast.LENGTH_SHORT).show()
                }
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    @JvmStatic
    fun showDialogErrorException(base: Context, url: String) {
        val context = ContextThemeWrapper(base, base.theme)
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.dialog_browser_exception_title)
            .setMessage(R.string.dialog_browser_exception_message)
            .setNeutralButton(R.string.dialog_browser_exception_button_copy_url) { _, _ ->
                if (copyToClipboard(context, url)) {
                    Toast.makeText(
                        context,
                        R.string.dialog_browser_exception_toast_copy_success,
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        context,
                        R.string.dialog_browser_exception_toast_copy_failure,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }
}
