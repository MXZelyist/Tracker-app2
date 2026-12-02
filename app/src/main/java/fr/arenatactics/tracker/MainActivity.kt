package fr.arenatactics.tracker

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

class MainActivity : Activity() {
    companion object {
        const val HOST = "tracker.arenatactics.fr"
        const val URL = "https://$HOST/"
        const val FILE_REQ = 42
    }

    private lateinit var web: WebView
    private var fileCb: ValueCallback<Array<Uri>>? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Sched.channels(this)
        window.statusBarColor = Color.parseColor("#0B3D2C")
        web = WebView(this)
        setContentView(web)
        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.userAgentString = s.userAgentString + " MonTrackerApp/1"
        CookieManager.getInstance().setAcceptCookie(true)
        web.addJavascriptInterface(Bridge(), "TrackerNative")
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url
                if (u.host == HOST) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: Exception) { }
                return true
            }
            override fun onPageFinished(v: WebView, url: String) { CookieManager.getInstance().flush() }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(w: WebView, cb: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(p.createIntent(), FILE_REQ)
                    true
                } catch (e: Exception) { fileCb = null; false }
            }
        }
        if (b != null) web.restoreState(b) else web.loadUrl(URL)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Sched.scheduleAll(this)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        web.saveState(out)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == FILE_REQ) {
            fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data))
            fileCb = null
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(req, res, data)
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        web.evaluateJavascript("window.dispatchEvent(new Event('nativeresume'))", null)
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        web.onPause()
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    /** Fonctions appelées par la page web (window.TrackerNative). */
    inner class Bridge {
        @JavascriptInterface fun version(): String = "1"

        @JavascriptInterface fun sync(json: String) {
            try {
                Store.saveConfig(this@MainActivity, json)
                Sched.scheduleAll(this@MainActivity)
            } catch (e: Exception) { }
        }

        @JavascriptInterface fun hasSound(id: String): Boolean = Store.soundFile(this@MainActivity, id).exists()

        @JavascriptInterface fun putSound(id: String, dataUrl: String) {
            try { Store.writeDataUrl(Store.soundFile(this@MainActivity, id), dataUrl) } catch (e: Exception) { }
        }

        @JavascriptInterface fun delSound(id: String) { Store.soundFile(this@MainActivity, id).delete() }

        @JavascriptInterface fun hasBg(): Boolean = Store.bgFile(this@MainActivity).exists()

        @JavascriptInterface fun setBg(dataUrl: String) {
            val f = Store.bgFile(this@MainActivity)
            if (dataUrl.isEmpty()) f.delete() else try { Store.writeDataUrl(f, dataUrl) } catch (e: Exception) { }
        }

        @JavascriptInterface fun preview(json: String) {
            try {
                val p = JSONObject(json)
                p.put("kind", "alarm"); p.put("count", 0); p.put("preview", true)
                val i = Intent(this@MainActivity, AlarmService::class.java)
                i.action = AlarmService.RING
                i.putExtra("payload", p.toString())
                startForegroundService(i)
            } catch (e: Exception) { }
        }

        @JavascriptInterface fun perms(): String {
            val c = this@MainActivity
            val o = JSONObject()
            o.put("notif", c.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
            o.put("exact", Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
            o.put("full", Build.VERSION.SDK_INT < 34 || c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent())
            o.put("battery", c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName))
            return o.toString()
        }

        @SuppressLint("BatteryLife")
        @JavascriptInterface fun openPerm(k: String) {
            val pkg = Uri.parse("package:$packageName")
            val i = when (k) {
                "notif" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                "exact" -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg) else null
                "full" -> if (Build.VERSION.SDK_INT >= 34) Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg) else null
                "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg)
                else -> null
            } ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            runOnUiThread {
                try { startActivity(i) } catch (e: Exception) {
                    try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) } catch (e2: Exception) { }
                }
            }
        }
    }
}
