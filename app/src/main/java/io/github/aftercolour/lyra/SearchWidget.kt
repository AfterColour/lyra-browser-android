package io.github.aftercolour.lyra

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.view.View
import android.widget.RemoteViews

/** The search field on the home screen of the phone. */
class SearchWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val views = RemoteViews(context.packageName, R.layout.search_widget)
        views.setOnClickPendingIntent(R.id.search, open(context, ACTION_SEARCH))
        views.setOnClickPendingIntent(R.id.speak, open(context, ACTION_SPEAK))
        views.setViewVisibility(R.id.speak, if (canListen(context)) View.VISIBLE else View.GONE)
        manager.updateAppWidget(ids, views)
    }

    private fun open(context: Context, action: String) = PendingIntent.getActivity(context, 0,
        Intent(action, null, context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)

    companion object {
        const val ACTION_SEARCH = "io.github.aftercolour.lyra.SEARCH"
        const val ACTION_SPEAK = "io.github.aftercolour.lyra.SPEAK"

        fun canPin(context: Context) = AppWidgetManager.getInstance(context)?.isRequestPinAppWidgetSupported == true

        /** Android asks the user where to put it. */
        fun pin(context: Context) {
            AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, SearchWidget::class.java), null, null)
        }
    }
}

private fun listening() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)

/** Whether the phone has an app that turns speech into text. That app has the microphone, not Lyra. */
fun canListen(context: Context) = listening().resolveActivity(context.packageManager) != null

fun listeningFor(prompt: String): Intent = listening().putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
    .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
