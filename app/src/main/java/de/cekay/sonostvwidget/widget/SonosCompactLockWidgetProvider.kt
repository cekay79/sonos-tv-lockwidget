package de.cekay.sonostvwidget.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import de.cekay.sonostvwidget.sonos.SonosController
import de.cekay.sonostvwidget.sonos.SonosPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SonosCompactLockWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val appContext = context.applicationContext
        SonosPreferences.init(appContext)
        SonosSurfaceUpdater.updateCompactWidgets(appContext)

        if (SonosPreferences.getConfig(appContext).isConfigured) {
            val pending = goAsync()
            widgetScope.launch {
                try {
                    SonosController.refreshState(appContext)
                } finally {
                    pending.finish()
                }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        SonosSurfaceUpdater.updateCompactWidgets(context.applicationContext)
    }

    companion object {
        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun requestPinWidget(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, SonosCompactLockWidgetProvider::class.java)
            return manager.requestPinAppWidget(provider, null, null)
        }
    }
}
