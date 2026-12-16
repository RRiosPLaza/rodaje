package cl.kintun.rodaje

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home screen widget: the red button opens Rodaje already recording, the rest opens it ready, "Looks" opens the list. */
class RodajeWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, views(context))
    }

    companion object {
        private fun intent(ctx: Context, action: String, code: Int): PendingIntent {
            val i = Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA, action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(ctx, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        fun views(ctx: Context): RemoteViews {
            val p = ctx.getSharedPreferences("rodaje", Context.MODE_PRIVATE)
            val look = Looks.byId(p.getString("look", "kodak") ?: "kodak").name
            val asp = Looks.aspectLabel(p.getString("aspect", "2.39") ?: "2.39")
            return RemoteViews(ctx.packageName, R.layout.widget_rodaje).apply {
                setTextViewText(R.id.w_sub, "$look · $asp")
                setOnClickPendingIntent(R.id.w_root, intent(ctx, "open", 1))
                setOnClickPendingIntent(R.id.w_rec, intent(ctx, "rec", 2))
                setOnClickPendingIntent(R.id.w_looks, intent(ctx, "looks", 3))
            }
        }

        fun refresh(ctx: Context) {
            val m = AppWidgetManager.getInstance(ctx)
            val ids = m.getAppWidgetIds(ComponentName(ctx, RodajeWidget::class.java))
            if (ids.isNotEmpty()) m.updateAppWidget(ids, views(ctx))
        }
    }
}
