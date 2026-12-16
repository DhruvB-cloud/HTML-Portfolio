package app.checkout

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class CheckoutApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LISTEN, "Mirror mode", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shown while Checkout listens for \"click\""
        })
        nm.createNotificationChannel(NotificationChannel(CH_WAKE, "Outfit check", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Opens the outfit check when you say \"click\""
        })
    }

    companion object {
        const val CH_LISTEN = "listen"
        const val CH_WAKE = "wake"
    }
}
