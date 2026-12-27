package de.cekay.sonostvwidget

import android.app.Application
import com.google.firebase.FirebaseApp
import de.cekay.sonostvwidget.logging.RemoteDebugLogger
import de.cekay.sonostvwidget.sonos.SonosPreferences

class SonosWidgetApp : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)
        SonosPreferences.init(this)
        RemoteDebugLogger.init(this)
    }
}
