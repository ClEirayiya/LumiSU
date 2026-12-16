package me.weishu.claudsu.ui.consent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.weishu.claudsu.R
import me.weishu.claudsu.data.consent.ConsentRepository
import me.weishu.claudsu.data.consent.ConsentRequest

/**
 * Watches for commands that are waiting on a yes.
 *
 * The daemon writes a request file and blocks; this loop notices it, posts a
 * notification, and lets the user answer from there. It polls instead of listening on a
 * socket because the daemon's socket already carries the zygisk config protocol and
 * because a missed push would leave a shell hanging with no way to answer.
 *
 * When this process is dead there is no watcher — which is the safe direction: the
 * command times out and reports that nothing was written.
 */
object ConsentWatcher {

    private const val CHANNEL_ID = "block_guard"
    private const val NOTIFICATION_ID = 0x0C5D
    private const val POLL_MS = 1200L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private val handled = mutableSetOf<String>()

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            while (isActive) {
                val pending = ConsentRepository.pending()
                // A request id is a pid. Forget the ones that are gone so a later write
                // from a recycled pid still gets a card.
                handled.retainAll(pending.map { it.id }.toSet())
                val next = pending.firstOrNull { it.id !in handled }
                if (next != null) {
                    handled += next.id
                    withContext(Dispatchers.Main) {
                        // In front of the user the card can come straight up; in the
                        // background Android may refuse the start, and the notification
                        // below is the way back in.
                        runCatching { app.startActivity(ConsentActivity.intent(app, next.id)) }
                        post(app, next)
                    }
                }
                delay(POLL_MS)
            }
        }
    }

    private fun post(context: Context, request: ConsentRequest) {
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            request.id.hashCode(),
            ConsentActivity.intent(context, request.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = context.getString(
            if (request.readOnly) R.string.consent_notification_title_read else R.string.consent_notification_title,
        )
        val text = context.getString(
            R.string.consent_notification_text,
            request.tier,
            request.target,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text\n${request.command}"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.consent_deny), action(context, request.id, "deny"))

        // A fatal partition needs its name typed, so the notification can only offer the
        // way in, not a one-tap yes.
        if (!request.fatal) {
            builder.addAction(
                0,
                context.getString(R.string.consent_allow_once),
                action(context, request.id, "allow"),
            )
        }
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
        }
    }

    private fun action(context: Context, id: String, word: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            "$id-$word".hashCode(),
            Intent(context, ConsentActionReceiver::class.java)
                .setAction(ConsentActionReceiver.ACTION)
                .putExtra(ConsentActionReceiver.EXTRA_ID, id)
                .putExtra(ConsentActionReceiver.EXTRA_WORD, word),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.consent_notification_channel),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.consent_notification_title) },
        )
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
    }
}

/** Answers a request straight from the notification. */
class ConsentActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION = "me.weishu.claudsu.CONSENT_ACTION"
        const val EXTRA_ID = "id"
        const val EXTRA_WORD = "word"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val word = intent.getStringExtra(EXTRA_WORD) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ConsentRepository.answer(id, word)
            } finally {
                ConsentWatcher.cancel(context)
                pending.finish()
            }
        }
    }
}
