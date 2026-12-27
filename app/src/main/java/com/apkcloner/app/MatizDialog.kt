package com.apkcloner.app

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal fun matizDialog(context: Context, title: CharSequence? = null): MaterialAlertDialogBuilder {
    val ui = MatizUi(context, DashboardPreferences(context))
    return MaterialAlertDialogBuilder(context)
        .setBackground(ui.panel(20))
        .setBackgroundInsetStart(ui.dp(16))
        .setBackgroundInsetEnd(ui.dp(16))
        .apply { title?.let { setTitle(it) } }
}
