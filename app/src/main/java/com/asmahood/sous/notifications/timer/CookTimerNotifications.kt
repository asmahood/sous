package com.asmahood.sous.notifications.timer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.asmahood.sous.MainActivity
import com.asmahood.sous.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A cook timer's notifications: a quiet ongoing countdown with Cancel on the "Running timers"
 * channel, then "Timer done" with the alarm sound on the "Cook timers" channel. Both are posted under
 * [TAG] with the timer's id, so the done alert replaces that timer's countdown and neither clashes
 * with the digest's or the nudge's notifications.
 */
interface CookTimerNotifications {

    /** True when a "Timer done" alert would be shown: permission granted, notifications on, "Cook timers" on. */
    fun canPostDone(): Boolean

    /** True when the countdown would be shown: as [canPostDone], for the "Running timers" channel. */
    fun canPostRunning(): Boolean

    /** Posts [timer]'s ongoing countdown to its end, with Cancel. Does nothing if [canPostRunning] is false. */
    fun showRunning(timer: CookTimer)

    /** Alerts that [timer] is done, replacing its countdown. Does nothing if [canPostDone] is false. */
    fun showDone(timer: CookTimer)

    /** Takes the timer [id]'s notification away, whichever is showing. */
    fun dismiss(id: Int)
}

@Singleton
class SystemCookTimerNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) : CookTimerNotifications {

    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun canPostDone(): Boolean = canPost(DONE_CHANNEL_ID)

    override fun canPostRunning(): Boolean = canPost(RUNNING_CHANNEL_ID)

    private fun canPost(channelId: String): Boolean = canPostOn(context, channelId)

    override fun showRunning(timer: CookTimer) {
        if (!canPostRunning()) return
        createRunningChannel()
        val notification = NotificationCompat.Builder(context, RUNNING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(timer.label)
            .setWhen(timer.endsAt.toEpochMilli())
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(openTimerPendingIntent(context, timer))
            .addAction(0, context.getString(R.string.cook_timer_cancel), cancelPendingIntent(context, timer.id))
            .build()
        notify(timer.id, notification)
    }

    override fun showDone(timer: CookTimer) {
        if (!canPostDone()) return
        createDoneChannel()
        val notification = NotificationCompat.Builder(context, DONE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.cook_timer_done_title))
            .setContentText(timer.label)
            .setWhen(timer.endsAt.toEpochMilli())
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openTimerPendingIntent(context, timer))
            .setAutoCancel(true)
            .build()
        notify(timer.id, notification)
    }

    override fun dismiss(id: Int) {
        manager.cancel(TAG, id)
    }

    private fun notify(id: Int, notification: Notification) {
        try {
            manager.notify(TAG, id, notification)
        } catch (e: SecurityException) {
            // The permission went away since canPost(): nothing to show.
        }
    }

    private fun createRunningChannel() {
        val channel = NotificationChannel(
            RUNNING_CHANNEL_ID,
            context.getString(R.string.cook_timer_running_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = context.getString(R.string.cook_timer_running_channel_description) }
        manager.createNotificationChannel(channel)
    }

    private fun createDoneChannel() = createCookAlertChannel(context)

    companion object {
        const val DONE_CHANNEL_ID = "cook_timers_done"
        const val RUNNING_CHANNEL_ID = "cook_timers_running"

        /** The tag of every cook timer notification; the id is the timer's. */
        const val TAG = "cook_timer"
    }
}

/**
 * True when a notification on [channelId] would be shown: the permission granted, notifications on
 * and the channel not turned off. Cook reminders (#395) check the "Cook timers" channel with it.
 */
internal fun canPostOn(context: Context, channelId: String): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val channelOff = manager.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE
    return granted && manager.areNotificationsEnabled() && !channelOff
}

/**
 * Creates the "Cook timers" channel ([SystemCookTimerNotifications.DONE_CHANNEL_ID]): high
 * importance with the alarm sound. A timer's "Timer done" and a cook reminder (#395) go on it.
 */
internal fun createCookAlertChannel(context: Context) {
    val channel = NotificationChannel(
        SystemCookTimerNotifications.DONE_CHANNEL_ID,
        context.getString(R.string.cook_timer_done_channel_name),
        NotificationManager.IMPORTANCE_HIGH,
    ).apply {
        description = context.getString(R.string.cook_timer_done_channel_description)
        setSound(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build(),
        )
        enableVibration(true)
    }
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
}

/** The running notification's Cancel: a broadcast to [CookTimerAlarmReceiver] for the timer [id]. */
internal fun cancelPendingIntent(context: Context, id: Int): PendingIntent = PendingIntent.getBroadcast(
    context,
    id,
    Intent(context, CookTimerAlarmReceiver::class.java)
        .setAction(CookTimerAlarmReceiver.ACTION_CANCEL_TIMER)
        .putExtra(CookTimerAlarmReceiver.EXTRA_TIMER_ID, id),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/**
 * What tapping [timer]'s notification opens: its cook mode ([ACTION_OPEN_COOK_MODE], which
 * [MainActivity], on top, gets in onNewIntent), or, for a timer without a target, the app as the
 * launcher brings it forward. The request code is the timer's id, so each keeps its own target.
 */
internal fun openTimerPendingIntent(context: Context, timer: CookTimer): PendingIntent {
    val target = timer.target ?: return openAppPendingIntent(context)
    return PendingIntent.getActivity(
        context,
        timer.id,
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_COOK_MODE)
            .putCookModeTarget(target)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** Brings the app forward as the launcher does, so it shows where it was. */
internal fun openAppPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** The action of a timer notification's tap that opens its cook mode. */
const val ACTION_OPEN_COOK_MODE = "com.asmahood.sous.action.OPEN_COOK_MODE"

private const val EXTRA_RECIPE_ID = "cook_recipe_id"
private const val EXTRA_MEAL_ID = "cook_meal_id"
private const val EXTRA_PORTIONS = "cook_portions"
private const val EXTRA_SUBSTITUTES = "cook_substitutes"
private const val EXTRA_SEASONING_ID = "cook_seasoning_id"
private const val EXTRA_SIDE_RECIPE_IDS = "cook_side_recipe_ids"
private const val EXTRA_SIDE_SEASONING_IDS = "cook_side_seasoning_ids"
private const val EXTRA_EAT_AT = "cook_eat_at"

internal fun Intent.putCookModeTarget(target: CookTimerTarget): Intent = apply {
    target.recipeId?.let { putExtra(EXTRA_RECIPE_ID, it) }
    target.mealId?.let { putExtra(EXTRA_MEAL_ID, it) }
    target.portions?.let { putExtra(EXTRA_PORTIONS, it) }
    target.substitutes?.let { putExtra(EXTRA_SUBSTITUTES, it.toLongArray()) }
    target.seasoningId?.let { putExtra(EXTRA_SEASONING_ID, it) }
    putExtra(EXTRA_SIDE_RECIPE_IDS, target.sideRecipeIds.toLongArray())
    putExtra(EXTRA_SIDE_SEASONING_IDS, target.sideSeasoningIds.toLongArray())
    target.eatAt?.let { putExtra(EXTRA_EAT_AT, it) }
}

/**
 * The cook mode a timer notification's tap opens, or null for any other intent, or one naming
 * neither a recipe nor a meal.
 */
fun Intent?.cookModeTarget(): CookTimerTarget? {
    if (this?.action != ACTION_OPEN_COOK_MODE) return null
    val target = CookTimerTarget(
        recipeId = longExtraOrNull(EXTRA_RECIPE_ID),
        mealId = longExtraOrNull(EXTRA_MEAL_ID),
        portions = if (hasExtra(EXTRA_PORTIONS)) getIntExtra(EXTRA_PORTIONS, 0) else null,
        substitutes = getLongArrayExtra(EXTRA_SUBSTITUTES)?.toList(),
        seasoningId = longExtraOrNull(EXTRA_SEASONING_ID),
        sideRecipeIds = getLongArrayExtra(EXTRA_SIDE_RECIPE_IDS)?.toList().orEmpty(),
        sideSeasoningIds = getLongArrayExtra(EXTRA_SIDE_SEASONING_IDS)?.toList().orEmpty(),
        eatAt = longExtraOrNull(EXTRA_EAT_AT),
    )
    return target.takeIf { it.recipeId != null || it.mealId != null }
}

private fun Intent.longExtraOrNull(name: String): Long? = if (hasExtra(name)) getLongExtra(name, 0) else null
