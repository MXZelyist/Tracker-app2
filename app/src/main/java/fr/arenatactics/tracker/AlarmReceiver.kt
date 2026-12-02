package fr.arenatactics.tracker

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Sched.channels(c)
        val key = i.getStringExtra("key") ?: return
        val kind = i.getStringExtra("kind") ?: ""
        val cfg = Store.config(c)
        try {
            when (kind) {
                "alarm" -> {
                    val a = Sched.findAlarm(c, key.removePrefix("al:"))
                    if (a != null && a.optBoolean("on")) {
                        if (Sched.isOneShot(a)) Store.markDone(c, key, a.optLong("onAt"))
                        val p = JSONObject(a.toString())
                        p.put("kind", "alarm")
                        p.put("count", 0)
                        ring(c, p)
                    }
                }
                "timer" -> {
                    val list = cfg.optJSONArray("timers")
                    if (list != null) for (j in 0 until list.length()) {
                        val t = list.optJSONObject(j) ?: continue
                        if ("tm:" + t.optString("id") != key) continue
                        Store.markDone(c, key, t.optLong("end"))
                        val p = JSONObject()
                        p.put("kind", "timer")
                        p.put("name", t.optString("name"))
                        p.put("total", t.optLong("total"))
                        p.put("end", t.optLong("end"))
                        p.put("sound", cfg.optString("timerSound", "b:radar"))
                        ring(c, p)
                    }
                }
                "snooze" -> {
                    val sn = Store.snoozes(c)
                    for (j in 0 until sn.length()) {
                        val s = sn.optJSONObject(j) ?: continue
                        if (s.optString("key") != key) continue
                        val p = s.optJSONObject("payload") ?: continue
                        Store.removeSnooze(c, key)
                        ring(c, p)
                        break
                    }
                }
                "rem" -> {
                    val list = cfg.optJSONArray("reminders")
                    if (list != null) for (j in 0 until list.length()) {
                        val r = list.optJSONObject(j) ?: continue
                        if ("rm:" + r.optString("k") != key) continue
                        notifyReminder(c, key, r.optString("title", "Rappel"), r.optString("body", ""))
                    }
                }
            }
        } finally {
            Sched.scheduleAll(c)
        }
    }

    private fun ring(c: Context, p: JSONObject) {
        val s = Intent(c, AlarmService::class.java)
        s.action = AlarmService.RING
        s.putExtra("payload", p.toString())
        c.startForegroundService(s)
    }

    private fun notifyReminder(c: Context, key: String, title: String, body: String) {
        val open = Intent(c, MainActivity::class.java)
        open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        val pi = PendingIntent.getActivity(c, 8, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, Sched.CH_REM)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(Notification.CATEGORY_REMINDER)
            .build()
        try {
            c.getSystemService(NotificationManager::class.java).notify(key.hashCode(), n)
        } catch (e: SecurityException) { }
    }
}
