package net.sitekings.hermeshq.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import net.sitekings.hermeshq.MainActivity
import net.sitekings.hermeshq.R

/**
 * [tile-widgets] The Tile widget (upstream TalkActivityWidget/TileWidget.swift): the chosen tile's picture, or a quiet
 * state ("Open HQ", "No Tiles Yet", "Tile Removed", "<bot> · Drawn when you open HQ"). A tap opens HQ on that tile.
 * It only reads the store; HQ writes it while on screen (TileWidgetWriter) and in the background (TileWidgetRefresh).
 */
class TileWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val store = TileWidgetStore(context)
        ids.forEach { manager.updateAppWidget(it, views(context, store, it)) }
        TileWidgetRefresh.schedule(context) // also after a reboot: the launcher sends an update then
    }

    override fun onEnabled(context: Context) = TileWidgetRefresh.schedule(context)

    override fun onDisabled(context: Context) = TileWidgetRefresh.cancel(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) {
        manager.updateAppWidget(id, views(context, TileWidgetStore(context), id))
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val store = TileWidgetStore(context)
        ids.forEach(store::forget)
        TileWidgetRefresh.schedule(context)
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, TileWidgetProvider::class.java)) ?: return
            if (ids.isEmpty()) return
            val store = TileWidgetStore(context)
            ids.forEach { manager.updateAppWidget(it, views(context, store, it)) }
        }

        fun views(context: Context, store: TileWidgetStore, widgetId: Int): RemoteViews {
            val index = store.index()
            val chosen = store.choice(widgetId)
            val content = TileWidgetContent.of(index, chosen, store::hasPicture)
            val views = RemoteViews(context.packageName, R.layout.widget_tile)
            val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val picture = (content as? TileWidgetContent.Picture)?.let { index?.tile(chosen)?.let { t -> store.picture(t.id, dark) } }
            if (picture != null) {
                views.setViewVisibility(R.id.widget_tile_picture, View.VISIBLE)
                views.setViewVisibility(R.id.widget_tile_quiet, View.GONE)
                views.setImageViewBitmap(R.id.widget_tile_picture, picture)
                views.setContentDescription(R.id.widget_tile_picture, (content as TileWidgetContent.Picture).name)
            } else {
                views.setViewVisibility(R.id.widget_tile_picture, View.GONE)
                views.setViewVisibility(R.id.widget_tile_quiet, View.VISIBLE)
                val (symbol, title, line) = quiet(content)
                views.setViewVisibility(R.id.widget_tile_symbol, if (symbol) View.VISIBLE else View.GONE)
                views.setTextViewText(R.id.widget_tile_title, title)
                views.setTextViewText(R.id.widget_tile_line, line ?: "")
                views.setViewVisibility(R.id.widget_tile_line, if (line == null) View.GONE else View.VISIBLE)
            }
            val link = TileWidgetContent.link(index, chosen)
            val tap = Intent(Intent.ACTION_VIEW, Uri.parse(link.url()), context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            views.setOnClickPendingIntent(R.id.widget_tile_root,
                PendingIntent.getActivity(context, widgetId, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            return views
        }

        /** The quiet states' symbol (shown or not), title and line. */
        fun quiet(content: TileWidgetContent): Triple<Boolean, String, String?> = when (content) {
            is TileWidgetContent.Picture -> Triple(true, content.name, null)
            is TileWidgetContent.NotDrawn -> Triple(true, content.name, TileWidgetCopy.notDrawn(content.bot))
            TileWidgetContent.SignedOut -> Triple(false, TileWidgetCopy.OPEN, null)
            TileWidgetContent.NoTiles -> Triple(true, TileWidgetCopy.NO_TILES, TileWidgetCopy.NO_TILES_LINE)
            TileWidgetContent.Removed -> Triple(true, TileWidgetCopy.REMOVED, TileWidgetCopy.REMOVED_LINE)
        }
    }
}
