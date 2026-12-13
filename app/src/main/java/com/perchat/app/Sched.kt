package com.perchat.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

class Task(val id: Long, var at: Long, val repeat: String, val kind: String, val text: String)

/** Reminders and AI check-ins scheduled with the system alarm manager. */
object Sched {
    private fun prefs(c: Context) = c.getSharedPreferences("perchat", Context.MODE_PRIVATE)

    fun load(c: Context): MutableList<Task> {
        val out = mutableListOf<Task>()
        try {
            val a = JSONArray(prefs(c).getString("sched", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                out.add(Task(o.getLong("id"), o.getLong("at"), o.optString("rep"), o.optString("kind", "remind"), o.optString("text")))
            }
        } catch (_: Exception) {}
        return out
    }

    fun save(c: Context, l: List<Task>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("at", it.at).put("rep", it.repeat).put("kind", it.kind).put("text", it.text)) }
        prefs(c).edit().putString("sched", a.toString()).apply()
    }

    fun add(c: Context, t: Task) { val l = load(c); l.add(t); save(c, l); arm(c, t) }
    fun update(c: Context, t: Task) { save(c, load(c).map { if (it.id == t.id) t else it }) }
    fun remove(c: Context, id: Long) { save(c, load(c).filter { it.id != id }); cancel(c, id) }

    private fun pi(c: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(
        c, (id and 0x7fffffff).toInt(), Intent(c, SchedReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun arm(c: Context, t: Task) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t.at, pi(c, t.id))
    }

    private fun cancel(c: Context, id: Long) {
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi(c, id))
    }

    fun armAll(c: Context) {
        val now = System.currentTimeMillis()
        for (t in load(c)) {
            if (t.at <= now && t.repeat.isEmpty()) { Notif.task(c, t); remove(c, t.id) }   // missed while the phone was off
            else {
                if (t.at <= now) { t.at = nextAfter(t); update(c, t) }
                arm(c, t)
            }
        }
    }

    fun nextAfter(t: Task): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = t.at }
        val now = System.currentTimeMillis()
        do {
            cal.add(Calendar.DAY_OF_YEAR, 1)
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val skip = t.repeat == "weekdays" && (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY)
        } while (skip || cal.timeInMillis <= now)
        return cal.timeInMillis
    }

    /** "1h 30m", "90 seconds", "5 min", "45" (seconds) -> seconds */
    fun parseDuration(s: String): Long? {
        var total = 0.0
        var found = false
        for (m in Regex("""(\d+(?:\.\d+)?)\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h|days?|d)?""").findAll(s.lowercase())) {
            val n = m.groupValues[1].toDouble()
            val mult = when (m.groupValues[2]) {
                "", "s", "sec", "secs", "second", "seconds" -> 1.0
                "m", "min", "mins", "minute", "minutes" -> 60.0
                "h", "hr", "hrs", "hour", "hours" -> 3600.0
                else -> 86400.0
            }
            total += n * mult; found = true
        }
        return if (found && total > 0) total.toLong() else null
    }

    private fun hour(h: Int, ampm: String): Int = when (ampm) { "pm" -> if (h < 12) h + 12 else h; "am" -> if (h == 12) 0 else h; else -> h }

    private fun next(h: Int, m: Int, dayOffset: Int, now: Long): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = now; add(Calendar.DAY_OF_YEAR, dayOffset)
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (dayOffset == 0 && c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /** Understands: in 30m | today 18:00 | tomorrow 9:00 | daily 08:00 | weekdays 09:00 | 2026-12-14 09:00 | 18:30 */
    fun parseWhen(raw: String, now: Long = System.currentTimeMillis()): Pair<Long, String>? {
        val s = raw.trim().lowercase()
        Regex("""^in\s+(.+)$""").find(s)?.let { m -> parseDuration(m.groupValues[1])?.let { return (now + it * 1000) to "" } }
        Regex("""^(daily|every day|weekdays)\s+(\d{1,2}):(\d{2})\s*(am|pm)?$""").find(s)?.let { m ->
            val rep = if (m.groupValues[1] == "weekdays") "weekdays" else "daily"
            var at = next(hour(m.groupValues[2].toInt(), m.groupValues[4]), m.groupValues[3].toInt(), 0, now)
            if (rep == "weekdays") {
                val c = Calendar.getInstance().apply { timeInMillis = at }
                while (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) c.add(Calendar.DAY_OF_YEAR, 1)
                at = c.timeInMillis
            }
            return at to rep
        }
        Regex("""^(today|tomorrow)\s+(\d{1,2}):(\d{2})\s*(am|pm)?$""").find(s)?.let { m ->
            val off = if (m.groupValues[1] == "tomorrow") 1 else 0
            val at = next(hour(m.groupValues[2].toInt(), m.groupValues[4]), m.groupValues[3].toInt(), off, now)
            return if (off == 0 && at - now > 86400000L) null else at to ""
        }
        Regex("""^(\d{4})-(\d{2})-(\d{2})[ t]+(\d{1,2}):(\d{2})$""").find(s)?.let { m ->
            val c = Calendar.getInstance().apply {
                set(m.groupValues[1].toInt(), m.groupValues[2].toInt() - 1, m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt(), 0)
                set(Calendar.MILLISECOND, 0)
            }
            return if (c.timeInMillis > now) c.timeInMillis to "" else null
        }
        Regex("""^(\d{1,2}):(\d{2})\s*(am|pm)?$""").find(s)?.let { m ->
            return next(hour(m.groupValues[1].toInt(), m.groupValues[3]), m.groupValues[2].toInt(), 0, now) to ""
        }
        return null
    }
}

object Notif {
    private const val CH = "perchat_tasks"

    private fun channel(c: Context) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CH) == null)
            nm.createNotificationChannel(NotificationChannel(CH, "Reminders and replies", NotificationManager.IMPORTANCE_HIGH))
    }

    fun post(c: Context, id: Int, title: String, text: String, kind: String, payload: String) {
        try {
            channel(c)
            val open = PendingIntent.getActivity(
                c, id, Intent(c, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("task_kind", kind).putExtra("task_text", payload),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_chat).setContentTitle(title).setContentText(text.take(120))
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1200)))
                .setAutoCancel(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_HIGH).build()
            (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(id, n)
        } catch (_: Exception) {}
    }

    fun task(c: Context, t: Task) {
        if (t.kind == "checkin") post(c, (t.id and 0x7fffffff).toInt(), "PerChat", "Tap to start: " + t.text, "checkin", t.text)
        else post(c, (t.id and 0x7fffffff).toInt(), "Reminder", t.text, "remind", t.text)
    }

    fun reply(c: Context, text: String) = post(c, 7001, "PerChat", text, "open", "")
}

class SchedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getLongExtra("id", -1L)
        val t = Sched.load(c).firstOrNull { it.id == id } ?: return
        if (t.repeat.isNotEmpty()) { t.at = Sched.nextAfter(t); Sched.update(c, t); Sched.arm(c, t) } else Sched.remove(c, id)
        try {
            (c.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "perchat:task").acquire(3 * 60 * 1000L)
        } catch (_: Exception) {}
        if (t.kind == "checkin") {
            val act = MainActivity.instance?.get()
            if (act != null && !act.isFinishing && !act.isDestroyed && act.runCheckin(t.text)) return
        }
        Notif.task(c, t)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Sched.armAll(c)
        if (c.getSharedPreferences("perchat", Context.MODE_PRIVATE).getBoolean("keep_on", false)) Keep.start(c)
    }
}
