package com.asmahood.sous.notifications.reminder

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.asmahood.sous.MainActivity
import com.asmahood.sous.R
import com.asmahood.sous.data.cook.CookReminder
import com.asmahood.sous.data.cook.CookSessionRecord
import com.asmahood.sous.notifications.timer.ACTION_OPEN_COOK_MODE
import com.asmahood.sous.notifications.timer.SystemCookTimerNotifications
import com.asmahood.sous.notifications.timer.canPostOn
import com.asmahood.sous.notifications.timer.createCookAlertChannel
import com.asmahood.sous.notifications.timer.putCookModeTarget
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A cook reminder's notification (#395): "Time to start Rice" on the "Cook timers" channel, posted
 * under [TAG] with the reminder's id so it never replaces a timer's. Tapping it opens the session's
 * cook mode on the reminder's dish.
 */
interface CookReminderNotifications {

    /** True when a reminder would be shown: permission granted, notifications on, "Cook timers" on. */
    fun canPost(): Boolean

    /** Shows [reminder] of [session]. Does nothing if [canPost] is false. */
    fun show(session: CookSessionRecord, reminder: CookReminder)

    /** Takes reminder [id]'s notification away. */
    fun dismiss(id: Int)
}

@Singleton
class SystemCookReminderNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) : CookReminderNotifications {

    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun canPost(): Boolean = canPostOn(context, SystemCookTimerNotifications.DONE_CHANNEL_ID)

    override fun show(session: CookSessionRecord, reminder: CookReminder) {
        if (!canPost()) return
        createCookAlertChannel(context)
        val title = reminder.text ?: context.getString(R.string.cook_reminder_title, joinDishes(context, reminder.dishes))
        val notification = NotificationCompat.Builder(context, SystemCookTimerNotifications.DONE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setWhen(reminder.atMillis)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openReminderPendingIntent(context, session, reminder))
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(TAG, reminder.id, notification)
        } catch (e: SecurityException) {
            // The permission went away since canPost(): nothing to show.
        }
    }

    override fun dismiss(id: Int) {
        manager.cancel(TAG, id)
    }

    companion object {
        /** The tag of every cook reminder notification; the id is the reminder's. */
        const val TAG = "cook_reminder"
    }
}

/** "Rice", "Rice and Carrots", "Rice, Carrots and Peas". */
internal fun joinDishes(context: Context, dishes: List<String>): String = when (dishes.size) {
    0 -> context.getString(R.string.cook_reminder_dishes_none)
    1 -> dishes.single()
    else -> context.getString(R.string.cook_reminder_dishes_and, dishes.dropLast(1).joinToString(", "), dishes.last())
}

/**
 * What tapping [reminder] opens: [session]'s cook mode, as a timer's tap does, on the reminder's
 * dish ([EXTRA_OPEN_TAB]). Its own identifier keeps it apart from timers' taps with the same code.
 */
internal fun openReminderPendingIntent(context: Context, session: CookSessionRecord, reminder: CookReminder): PendingIntent =
    PendingIntent.getActivity(
        context,
        reminder.id,
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_COOK_MODE)
            .setIdentifier("cook_reminder:${reminder.id}")
            .putCookModeTarget(session.target)
            .apply { reminder.recipeId?.let { putExtra(EXTRA_OPEN_TAB, it) } }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

/** The dish (tab recipe id) a reminder's tap opens cook mode on. */
internal const val EXTRA_OPEN_TAB = "cook_open_recipe_id"

/** The dish a cook reminder's tap asks cook mode to show; null for any other intent. */
fun Intent?.cookModeOpenTab(): Long? =
    if (this?.action == ACTION_OPEN_COOK_MODE && hasExtra(EXTRA_OPEN_TAB)) getLongExtra(EXTRA_OPEN_TAB, 0) else null
