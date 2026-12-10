package io.github.catlinux.keynexa.app

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

/**
 * The *Codes* launcher shortcut (ADR-0017): it exists only while some vault has a copy, and its intent asks
 * [MainActivity] to open the codes, which always means the fingerprint first.
 */
object CodesShortcut {
    /** The action of the shortcut, which never carries a vault, a location or a code. */
    const val ACTION = "io.github.catlinux.keynexa.action.CODES"

    private const val ID = "codes"

    /** Shows the shortcut while there is a copy and takes it away when there is none. */
    fun update(
        context: Context,
        hasCopies: Boolean,
    ) {
        if (hasCopies) push(context) else ShortcutManagerCompat.removeDynamicShortcuts(context, listOf(ID))
    }

    private fun push(context: Context) {
        val intent = Intent(context, MainActivity::class.java).setAction(ACTION)
        val shortcut =
            ShortcutInfoCompat
                .Builder(context, ID)
                .setShortLabel(context.getString(R.string.codes_shortcut_short))
                .setLongLabel(context.getString(R.string.codes_title))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_content_copy))
                .setIntent(intent)
                .build()
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }
}
