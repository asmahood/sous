package com.asmahood.sous.ai.chatgpt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.asmahood.sous.MainActivity
import com.asmahood.sous.R
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runInterruptible

/**
 * A short foreground service held while Sign in with ChatGPT waits for the browser's redirect.
 * Without it Android freezes Sous a minute or so after the browser comes to the front, and the
 * loopback listener never answers. It does no work itself; [ChatGptAuth] runs the listener.
 * Android stops a short service after about 3 minutes and calls [onTimeout]: the sign-in times out.
 */
@AndroidEntryPoint
class ChatGptSignInService : Service() {

    @Inject
    lateinit var auth: ChatGptAuth

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.chatgpt_sign_in_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.chatgpt_sign_in_notification))
            .setOngoing(true)
            .setSilent(true)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.i(TAG, "Short service time limit reached")
        auth.onKeepAliveTimeout()
        stopSelf()
    }

    companion object {
        private const val TAG = "ChatGptSignIn"
        private const val CHANNEL_ID = "chatgpt_sign_in"
        private const val NOTIFICATION_ID = 346
    }
}

/** [SignInHost] on Android: starts and stops [ChatGptSignInService], and brings MainActivity back. */
@Singleton
class AndroidSignInHost @Inject constructor(
    @ApplicationContext private val context: Context,
) : SignInHost {

    override fun startKeepAlive() {
        try {
            context.startForegroundService(Intent(context, ChatGptSignInService::class.java))
        } catch (e: IllegalStateException) {
            // Not allowed from the background; the sign-in can still finish if the redirect comes soon.
            Log.w(TAG, "Couldn't start the sign-in service: ${e.javaClass.simpleName}")
        }
    }

    override fun stopKeepAlive() {
        context.stopService(Intent(context, ChatGptSignInService::class.java))
    }

    /** The Custom Tab is in Sous's task, so Android lets Sous come back to the front over it. */
    override fun bringToFront() {
        try {
            context.startActivity(
                Intent(context, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                ),
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't bring Sous to the front: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "ChatGptSignIn"
    }
}

/** [CallbackListener] over [LoopbackServer], waiting on the IO dispatcher. */
class LoopbackCallbackListener(private val io: CoroutineDispatcher) : CallbackListener {

    private val server = try {
        LoopbackServer()
    } catch (e: SecurityException) {
        throw IOException(e)
    }

    override val port: Int get() = server.port

    override suspend fun await(timeoutMillis: Int, page: String): String? =
        runInterruptible(io) { server.awaitCallback(timeoutMillis, page) }

    override fun close() = server.close()
}
