package com.ytstyle.bili.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/**
 * Clipboard, share and the long-press menu used by the comment lists.
 *
 * Long-pressing a comment offers 复制 and 分享 in both the player and the dynamic
 * detail page, so the two actions live here instead of being duplicated — and
 * the toast wording stays identical wherever they are invoked from.
 */
fun copyPlainText(context: Context, text: String, toast: String = "已复制") {
    if (text.isBlank()) return
    runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("评论", text))
        Toast.makeText(context, toast, Toast.LENGTH_SHORT).show()
    }
}

/**
 * Opens the system share sheet with [text].
 *
 * A chooser is used deliberately: the sheet's own title is the only place the
 * app can say "分享评论" without inventing a custom dialog.
 */
fun sharePlainText(context: Context, text: String, subject: String = "分享评论") {
    if (text.isBlank()) return
    runCatching {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, subject))
    }
}

/**
 * The 复制 / 分享 menu behind a long press on a comment.
 *
 * Both entries act on the comment's plain text; emote tokens stay as the
 * `[大笑]` placeholders Bilibili stores, which is also what copying from the
 * official client produces.
 */
@Composable
fun CommentContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    message: String,
    context: Context,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text("复制评论") },
            onClick = {
                copyPlainText(context, message, toast = "已复制评论")
                onDismiss()
            },
        )
        DropdownMenuItem(
            text = { Text("分享") },
            onClick = {
                sharePlainText(context, message)
                onDismiss()
            },
        )
    }
}
