package fr.arenatactics.tracker

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object Sched {
    const val CH_ALARM = "alarmes"
    const val CH_REM = "rappels"

    fun channels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        val a = NotificationChannel(CH_ALARM, "Alarmes et minuteurs", NotificationManager.IMPORTANCE_HIGH)
        a.setSound(null, null)
        a.enableVibration(false)
        a.setBypassDnd(true)
        a.lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        nm.createNotificationChannel(a)
        val r = NotificationChannel(CH_REM, "Rappels de l’agenda", NotificationManager.IMPORTANCE_HIGH)
        r.enableVibration(true)
        nm.createNotificationChannel(r)
    }

    private fun isNull(o: JSONObject, k: String) = !o.has(k) || o.isNull(k) || o.optString(k).isEmpty()

    fun isOneShot(a: JSONObject): Boolean {
        val days = a.optJSONArray("days")
        return !isNull(a, "date") || days == null || days.length() == 0
    }

    /** Prochaine sonnerie d'une alarme, strictement après [from]. */
    fun nextAt(a: JSONObject, from: Long): Long? {
        if (!a.optBoolean("on")) return null
        val parts = a.optString("time", "07:00").split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
        val zone = ZoneId.systemDefault()
        val start: LocalDate = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        val date = if (isNull(a, "date")) null else a.optString("date")
        val dl = a.optJSONArray("days")
        val days = HashSet<Int>()
        if (dl != null) for (i in 0 until dl.length()) days.add(dl.optInt(i))
        for (i in 0..8) {
            val d = start.plusDays(i.toLong())
            if (date != null && d.toString() != date) continue
            if (date == null && days.isNotEmpty() && (d.dayOfWeek.value - 1) !in days) continue
            val t = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
            if (t > from) return t
        }
        return null
    }

    private fun pi(c: Context, key: String, kind: String): PendingIntent {
        val i = Intent(c, AlarmReceiver::class.java)
        i.action = "fr.arenatactics.tracker.FIRE." + key
        i.putExtra("key", key)
        i.putExtra("kind", kind)
        return PendingIntent.getBroadcast(c, key.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openApp(c: Context): PendingIntent {
        val i = Intent(c, MainActivity::class.java)
        i.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        return PendingIntent.getActivity(c, 7, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun setClock(c: Context, am: AlarmManager, at: Long, p: PendingIntent) {
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp(c)), p)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    private fun setExact(am: AlarmManager, at: Long, p: PendingIntent) {
        val can = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        try {
            if (can) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p)
        }
    }

    /** Programme toutes les alarmes, minuteurs, rappels (snooze) et rappels d'agenda. */
    @Synchronized
    fun scheduleAll(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val cfg = Store.config(c)
        val now = System.currentTimeMillis()
        val keep = HashMap<String, String>() // key -> kind

        val alarms = cfg.optJSONArray("alarms")
        if (alarms != null) for (i in 0 until alarms.length()) {
            val a = alarms.optJSONObject(i) ?: continue
            val id = a.optString("id")
            if (id.isEmpty()) continue
            if (isOneShot(a) && Store.isDone(c, "al:$id", a.optLong("onAt"))) continue
            val t = nextAt(a, now) ?: continue
            val key = "al:$id"
            keep[key] = "alarm"
            setClock(c, am, t, pi(c, key, "alarm"))
        }
        val timers = cfg.optJSONArray("timers")
        if (timers != null) for (i in 0 until timers.length()) {
            val t = timers.optJSONObject(i) ?: continue
            val end = t.optLong("end")
            val key = "tm:" + t.optString("id")
            if (end <= now || Store.isDone(c, key, end)) continue
            keep[key] = "timer"
            setClock(c, am, end, pi(c, key, "timer"))
        }
        val sn = Store.snoozes(c)
        for (i in 0 until sn.length()) {
            val s = sn.optJSONObject(i) ?: continue
            val at = s.optLong("at")
            if (at <= now - 60_000) continue
            val key = s.optString("key")
            keep[key] = "snooze"
            setClock(c, am, maxOf(at, now + 1000), pi(c, key, "snooze"))
        }
        val rems = cfg.optJSONArray("reminders")
        if (rems != null) for (i in 0 until rems.length()) {
            val r = rems.optJSONObject(i) ?: continue
            val at = r.optLong("at")
            if (at <= now) continue
            val key = "rm:" + r.optString("k")
            keep[key] = "rem"
            setExact(am, at, pi(c, key, "rem"))
        }
        // annule ce qui n'existe plus
        for (old in Store.codes(c)) {
            val k = old.substringBefore("|")
            if (!keep.containsKey(k)) am.cancel(pi(c, k, old.substringAfter("|")))
        }
        Store.saveCodes(c, keep.map { it.key + "|" + it.value }.toSet())
    }

    fun findAlarm(c: Context, id: String): JSONObject? {
        val a = Store.config(c).optJSONArray("alarms") ?: return null
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optString("id") == id) return o
        }
        return null
    }

    val alarmAttrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
}
