package com.aide.mobilestudio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.TextView
import android.widget.Toast

/**
 * One-liner clipboard helpers so EVERY error surface can be copied.
 *
 * Usage:
 *  - `UiCopy.copy(ctx, "label", text)` from buttons/menus.
 *  - `UiCopy.enableLongPress(textView)` makes any error/status TextView
 *    long-press-to-copy (works with combined Spannable text).
 */
object UiCopy {

    /** Copies [text] under [label]; returns true when the clipboard accepted it. */
    fun copy(context: Context, label: String, text: String): Boolean {
        if (text.isBlank()) return false
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText(label, text))
            // literalOffline only: copy() runs on the UI thread, and the
            // network-backed literal() would freeze it on a pack miss.
            Toast.makeText(context, AppLanguage.literalOffline(context, "Copied"), Toast.LENGTH_SHORT).show()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Long-press on [view] copies its current text (re-read at press time). */
    fun enableLongPress(view: TextView, label: String = "error") {
        view.setOnLongClickListener {
            copy(view.context, label, view.text?.toString().orEmpty())
        }
    }
}
