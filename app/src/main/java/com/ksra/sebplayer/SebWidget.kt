package com.ksra.sebplayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home-screen widget: Continue in SeB (opens app; offline-safe). */
class SebWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(ctx.packageName, R.layout.widget_seb)
        val open = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        views.setOnClickPendingIntent(R.id.widget_root, open)
        val recent = runCatching { Store.allProgress(ctx).values
            .maxByOrNull { it.updatedAt }?.title }.getOrNull()
        views.setTextViewText(R.id.widget_sub,
            if (recent.isNullOrBlank()) "Your media, calmly"
            else "Continue: $recent")
        ids.forEach { mgr.updateAppWidget(it, views) }
    }
}
