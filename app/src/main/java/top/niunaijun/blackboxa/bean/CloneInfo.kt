package top.niunaijun.blackboxa.bean

import android.graphics.drawable.Drawable

/**
 * One independent copy of an app. Every clone lives in its own virtual user ([userId]) so its
 * data, accounts and Google services are fully separate from every other clone.
 */
data class CloneInfo(
    val userId: Int,
    val packageName: String,
    val appLabel: String,
    val displayName: String,
    /** 1 for the first clone of this app, 2 for the second, ... */
    val ordinal: Int,
    val icon: Drawable?,
    val sourceDir: String,
    /** null = this phone has no Google services to copy, true/false = installed in this clone */
    val gmsInstalled: Boolean?,
    /** Folder this clone is filed in, null = top level */
    val folder: String? = null,
    /** When this clone was created (ms), 0 = unknown (made by an older version) */
    val createdAt: Long = 0
)
