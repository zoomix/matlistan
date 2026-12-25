package se.kvrgic.matlistan

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.wear.ongoing.OngoingActivity

private const val CHANNEL_ID = "shopping"
private const val NOTIFICATION_ID = 1

/** Marks shopping as ongoing, which puts an icon on the watch face that leads back to the app. */
fun showOngoing(context: Context) {
    val notifications = NotificationManagerCompat.from(context)
    notifications.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.shopping), NotificationManager.IMPORTANCE_LOW))
    val openApp = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_ongoing)
        .setContentTitle(context.getString(R.string.shopping))
        .setContentIntent(openApp)
        .setOngoing(true)
    OngoingActivity.Builder(context, NOTIFICATION_ID, notification)
        .setStaticIcon(R.drawable.ic_ongoing)
        .setTouchIntent(openApp)
        .build()
        .apply(context)
    if (notifications.areNotificationsEnabled()) notifications.notify(NOTIFICATION_ID, notification.build())
}

fun hideOngoing(context: Context) {
    NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
}
