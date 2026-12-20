package com.asmahood.sous.ai.chatgpt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.asmahood.sous.R

/**
 * Spike only (#340): a `shortService` foreground service held while the loopback listener waits,
 * so Android doesn't freeze Sous while the browser is in front. It does no work itself; the
 * listener runs in [SpikeSession]. Android stops a short service after about 3 minutes.
 */
class LoopbackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "ChatGPT spike", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Waiting for ChatGPT sign-in")
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
        SpikeSession.get(this).log("Foreground service started (shortService)")
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) = timedOut()

    override fun onTimeout(startId: Int, fgsType: Int) = timedOut()

    private fun timedOut() {
        SpikeSession.get(this).log("Foreground service hit the shortService time limit")
        stopSelf()
    }

    companion object {
        private const val CHANNEL = "chatgpt_spike"
        private const val NOTIFICATION_ID = 340

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LoopbackService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LoopbackService::class.java))
        }
    }
}
