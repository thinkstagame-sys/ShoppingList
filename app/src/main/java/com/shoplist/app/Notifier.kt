package com.shoplist.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.firestore
import java.util.Date

/** True while the app is on screen (no notification is needed then). */
object AppState {
    @Volatile
    var visible = false
}

object Notifier {
    private const val CHANNEL = "new_items"
    private const val NOTIF_ID = 1001

    /**
     * Looks at list items and notifies about the ones added by the OTHER person since the
     * last time we looked. The first look at a list only records its current state.
     */
    fun process(context: Context, listId: String, docs: List<DocumentSnapshot>) {
        val prefs = context.getSharedPreferences("shoplist", Context.MODE_PRIVATE)
        val key = "seen_$listId"

        val times = docs.mapNotNull { d ->
            d.getTimestamp("createdAt")?.toDate()?.time?.let { d to it }
        }
        val newest = times.maxOfOrNull { it.second } ?: 0L

        if (!prefs.contains(key)) {
            prefs.edit().putLong(key, newest).apply()
            return
        }
        val seen = prefs.getLong(key, 0L)
        if (newest > seen) prefs.edit().putLong(key, newest).apply()
        if (AppState.visible) return

        val me = Firebase.auth.currentUser?.uid
        val names = times
            .filter { it.second > seen && it.first.getString("by") != me }
            .sortedBy { it.second }
            .map { it.first.getString("name") ?: "" }
            .filter { it.isNotBlank() }
        if (names.isNotEmpty()) show(context, names)
    }

    private fun show(context: Context, names: List<String>) {
        val ctx = Lang.wrap(context)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) return

        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    ctx.getString(R.string.notif_channel),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }

        val text = if (names.size == 1) ctx.getString(R.string.notif_one, names[0])
        else ctx.getString(R.string.notif_many, names.size)
        val big = if (names.size == 1) text else text + "\n" + names.joinToString(", ")

        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(big))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(NOTIF_ID, notification)
    }
}

/** Runs about every 15 minutes (Android's minimum) so notifications also arrive when the app is closed. */
class CheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("shoplist", Context.MODE_PRIVATE)
        val listId = prefs.getString("listId", null) ?: return Result.success()
        if (AppState.visible) return Result.success()
        if (Firebase.auth.currentUser == null) return Result.success()

        return try {
            val seen = prefs.getLong("seen_$listId", 0L)
            val snap = Tasks.await(
                Firebase.firestore.collection("lists").document(listId).collection("items")
                    .whereGreaterThan("createdAt", Timestamp(Date(seen)))
                    .get()
            )
            Notifier.process(applicationContext, listId, snap.documents)
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
