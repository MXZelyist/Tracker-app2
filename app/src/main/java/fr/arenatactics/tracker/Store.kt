package fr.arenatactics.tracker

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Petit stockage local : config envoyée par la page web, rappels (snooze), alarmes déjà sonnées. */
object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("tracker", Context.MODE_PRIVATE)

    fun config(c: Context): JSONObject = try {
        JSONObject(prefs(c).getString("config", "{}") ?: "{}")
    } catch (e: Exception) { JSONObject() }

    fun saveConfig(c: Context, json: String) {
        JSONObject(json) // vérifie que c'est du JSON valide
        prefs(c).edit().putString("config", json).apply()
    }

    /** Rappels (snooze) et « +1 min » : [{key, at, payload}] */
    fun snoozes(c: Context): JSONArray = try {
        JSONArray(prefs(c).getString("snoozes", "[]") ?: "[]")
    } catch (e: Exception) { JSONArray() }

    fun saveSnoozes(c: Context, a: JSONArray) { prefs(c).edit().putString("snoozes", a.toString()).apply() }

    fun addSnooze(c: Context, at: Long, payload: JSONObject) {
        val a = snoozes(c)
        val o = JSONObject()
        o.put("key", "snz-" + System.nanoTime())
        o.put("at", at)
        o.put("payload", payload)
        a.put(o)
        saveSnoozes(c, a)
    }

    fun removeSnooze(c: Context, key: String) {
        val a = snoozes(c)
        val out = JSONArray()
        val now = System.currentTimeMillis()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            if (o.optString("key") != key && o.optLong("at") > now - 60_000) out.put(o)
        }
        saveSnoozes(c, out)
    }

    /** Alarmes uniques déjà sonnées (id -> onAt) et minuteurs terminés. */
    fun markDone(c: Context, key: String, v: Long) {
        val o = try { JSONObject(prefs(c).getString("done", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        o.put(key, v)
        prefs(c).edit().putString("done", o.toString()).apply()
    }

    fun isDone(c: Context, key: String, v: Long): Boolean {
        val o = try { JSONObject(prefs(c).getString("done", "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
        return o.has(key) && o.optLong(key) == v
    }

    fun codes(c: Context): Set<String> = prefs(c).getStringSet("codes", emptySet()) ?: emptySet()
    fun saveCodes(c: Context, s: Set<String>) { prefs(c).edit().putStringSet("codes", HashSet(s)).apply() }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9]"), "").take(40)

    fun soundFile(c: Context, id: String): File {
        val d = File(c.filesDir, "snd")
        d.mkdirs()
        return File(d, safe(id))
    }

    fun bgFile(c: Context) = File(c.filesDir, "alarm-bg")

    /** Écrit un fichier à partir d'une adresse data:...;base64,.... */
    fun writeDataUrl(f: File, dataUrl: String) {
        val i = dataUrl.indexOf(",")
        if (i < 0) return
        val bytes = Base64.decode(dataUrl.substring(i + 1), Base64.DEFAULT)
        f.writeBytes(bytes)
    }
}
