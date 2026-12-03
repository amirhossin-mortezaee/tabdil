package ir.tabdil.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class TabdilApp : Application() {

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_RECORDING,
                "ضبط و تبدیل زنده",
                NotificationManager.IMPORTANCE_LOW,
            )
            channel.description = "وضعیت ضبط صدا در پس‌زمینه"
            channel.setShowBadge(false)
            manager?.createNotificationChannel(channel)

            val jobs = NotificationChannel(
                CHANNEL_JOBS,
                "تبدیل فایل به متن",
                NotificationManager.IMPORTANCE_LOW,
            )
            jobs.description = "پیشرفت تبدیل فایل‌ها در پس‌زمینه"
            jobs.setShowBadge(false)
            manager?.createNotificationChannel(jobs)
        }
    }

    companion object {
        const val CHANNEL_RECORDING = "recording"
        const val CHANNEL_JOBS = "jobs"
    }
}
