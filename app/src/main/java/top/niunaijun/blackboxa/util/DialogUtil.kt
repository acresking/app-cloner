package top.niunaijun.blackboxa.util

import com.afollestad.materialdialogs.MaterialDialog

/** Rounder corners for every dialog, to match the cards. */
fun MaterialDialog.rounded(): MaterialDialog = cornerRadius(literalDp = 24f)
