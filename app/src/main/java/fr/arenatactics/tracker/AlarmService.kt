package fr.arenatactics.tracker

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import org.json.JSONObject
import java.util.Calendar

/** Fait sonner l'alarme : son en boucle, vibration, notification plein écran. */
class AlarmService : Service() {
    companion object {
        const val RING = "fr.arenatactics.tracker.RING"
        const val STOP = "fr.arenatactics.tracker.STOP"
        const val SNOOZE = "fr.arenatactics.tracker.SNOOZE"
        const val PLUS = "fr.arenatactics.tracker.PLUS"
        @Volatile var current: JSONObject? = null
        @Volatile var listener: (() -> Unit)? = null

        fun canSnooze(p: JSONObject): Boolean {
            if (p.optString("kind") != "alarm" || p.optBoolean("preview")) return false
            val s = p.optJSONObject("snz") ?: return false
            if (!s.optBoolean("on")) return false
            val n = s.optInt("n", 3)
            return n == 0 || p.optInt("count") < n
        }

        fun fmtDur(sec: Long): String {
            val s = if (sec < 0) 0 else sec
            val h = s / 3600
            val m = (s % 3600) / 60
            val x = s % 60
            return if (h > 0) String.format("%d:%02d:%02d", h, m, x) else String.format("%02d:%02d", m, x)
        }
    }

    private var player: MediaPlayer? = null
    private var vib: Vibrator? = null
    private var wl: PowerManager.WakeLock? = null
    private val h = Handler(Looper.getMainLooper())
    private var startedAt = 0L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val now = System.currentTimeMillis()
        when (i?.action) {
            RING -> {
                val p = try { JSONObject(i.getStringExtra("payload") ?: "{}") } catch (e: Exception) { JSONObject() }
                start(p)
            }
            SNOOZE -> {
                val p = current
                if (p != null && canSnooze(p)) {
                    val min = p.optJSONObject("snz")?.optInt("min", 5) ?: 5
                    val np = JSONObject(p.toString())
                    np.put("count", p.optInt("count") + 1)
                    Store.addSnooze(this, now + min * 60_000L, np)
                    Sched.scheduleAll(this)
                }
                finishAll()
            }
            PLUS -> {
                val p = current
                if (p != null && p.optString("kind") == "timer") {
                    val np = JSONObject(p.toString())
                    np.put("end", now + 60_000L)
                    np.put("total", 60)
                    Store.addSnooze(this, now + 60_000L, np)
                    Sched.scheduleAll(this)
                }
                finishAll()
            }
            else -> finishAll()
        }
        return START_NOT_STICKY
    }

    private fun svc(action: String, code: Int): PendingIntent {
        val i = Intent(this, AlarmService::class.java)
        i.action = action
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun start(p: JSONObject) {
        stopOutputs()
        current = p
        startedAt = System.currentTimeMillis()
        Sched.channels(this)
        val timer = p.optString("kind") == "timer"
        val preview = p.optBoolean("preview")
        val cal = Calendar.getInstance()
        val hm = String.format("%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val title = if (timer) "Minuteur terminé" else p.optString("name").ifEmpty { "Alarme" }
        val text = if (timer) p.optString("name").ifEmpty { "Minuteur " + fmtDur(p.optLong("total")) } else "Il est $hm"

        val act = Intent(this, AlarmActivity::class.java)
        act.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION
        val full = PendingIntent.getActivity(this, 11, act, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, Sched.CH_ALARM)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(Notification.CATEGORY_ALARM)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
        val math = p.optJSONObject("math")?.optBoolean("on") == true
        if (timer) b.addAction(Notification.Action.Builder(null, "+1 min", svc(PLUS, 21)).build())
        if (canSnooze(p)) b.addAction(Notification.Action.Builder(null, "Répéter", svc(SNOOZE, 22)).build())
        if (!math || preview) b.addAction(Notification.Action.Builder(null, "Arrêter", svc(STOP, 23)).build())
        val n = b.build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(1, n)

        val pm = getSystemService(PowerManager::class.java)
        wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tracker:alarm").also { it.acquire(11 * 60_000L) }

        try { startActivity(act) } catch (e: Exception) { }

        val snd = p.optString("sound", if (timer) "b:radar" else "b:doux")
        val vol = if (timer) 0.9f else p.optInt("vol", 80) / 100f
        val cres = !timer && p.optBoolean("cres")
        playSound(snd, vol, cres)
        if (!preview) vibrate(if (timer) "basic" else p.optString("vib", "basic"))

        h.postDelayed({
            val cur = current
            if (cur === p) {
                if (canSnooze(p)) onStartCommand(Intent(SNOOZE), 0, 0) else finishAll()
            }
        }, if (preview) 15_000L else 10 * 60_000L)
        listener?.invoke()
    }

    private fun uriFor(snd: String): Uri? {
        if (snd.startsWith("u:")) {
            val f = Store.soundFile(this, snd.substring(2))
            if (f.exists()) return Uri.fromFile(f)
        }
        if (snd.startsWith("b:")) {
            val rid = resources.getIdentifier(snd.substring(2), "raw", packageName)
            if (rid != 0) return Uri.parse("android.resource://$packageName/$rid")
        }
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
    }

    private fun playSound(snd: String, vol: Float, cres: Boolean) {
        if (snd == "none") return
        val tryPlay: (Uri?) -> MediaPlayer? = { u ->
            if (u == null) null else try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(Sched.alarmAttrs)
                mp.setDataSource(this, u)
                mp.isLooping = true
                mp.prepare()
                mp
            } catch (e: Exception) { null }
        }
        val mp = tryPlay(uriFor(snd)) ?: tryPlay(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)) ?: return
        val level = { if (cres) minOf(1f, 0.1f + (System.currentTimeMillis() - startedAt) / 30_000f) * vol else vol }
        val l0 = level()
        mp.setVolume(l0, l0)
        mp.start()
        player = mp
        if (cres) {
            val r = object : Runnable {
                override fun run() {
                    val p = player ?: return
                    val l = level()
                    try { p.setVolume(l, l) } catch (e: Exception) { return }
                    if (l < vol) h.postDelayed(this, 500)
                }
            }
            h.postDelayed(r, 500)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate(kind: String) {
        val pat = when (kind) {
            "heart" -> longArrayOf(0, 120, 100, 120, 700)
            "fast" -> longArrayOf(0, 200, 150)
            "long" -> longArrayOf(0, 1500, 500)
            "none" -> null
            else -> longArrayOf(0, 800, 600)
        } ?: return
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else getSystemService(Vibrator::class.java)
        vib = v
        try { v.vibrate(VibrationEffect.createWaveform(pat, 1), Sched.alarmAttrs) } catch (e: Exception) { }
    }

    private fun stopOutputs() {
        h.removeCallbacksAndMessages(null)
        try { player?.stop() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
        player = null
        try { vib?.cancel() } catch (e: Exception) { }
        vib = null
        try { if (wl?.isHeld == true) wl?.release() } catch (e: Exception) { }
        wl = null
    }

    private fun finishAll() {
        stopOutputs()
        current = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
        stopSelf()
        listener?.invoke()
    }

    override fun onDestroy() {
        stopOutputs()
        current = null
        listener?.invoke()
        super.onDestroy()
    }
}
