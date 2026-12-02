package fr.arenatactics.tracker

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/** Écran qui sonne, avec les mêmes styles que dans l'appli (Glisser, Boutons, Minimal, Photo). */
class AlarmActivity : Activity() {
    private val h = Handler(Looper.getMainLooper())
    private var p: JSONObject? = null
    private var mathLeft = 0
    private var ans = 0
    private lateinit var timeTv: TextView
    private lateinit var bottom: LinearLayout
    private lateinit var mathBox: LinearLayout
    private lateinit var mathQ: TextView
    private lateinit var mathIn: EditText
    private lateinit var mathMsg: TextView
    private val myListener: () -> Unit = {
        runOnUiThread {
            val cur = AlarmService.current
            if (cur == null) finish() else if (cur !== p) { p = cur; build() }
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )
        p = AlarmService.current
        if (p == null) { finish(); return }
        AlarmService.listener = myListener
        build()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val cur = AlarmService.current
        if (cur == null) finish() else if (cur !== p) { p = cur; build() }
    }

    private fun txt(s: String, sp: Float, bold: Boolean = false, thin: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = sp
        t.setTextColor(Color.WHITE)
        t.gravity = Gravity.CENTER
        t.typeface = when {
            thin -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
            bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        return t
    }

    private fun shape(fill: Int, stroke: Int, radius: Int, oval: Boolean = false): GradientDrawable {
        val g = GradientDrawable()
        if (oval) g.shape = GradientDrawable.OVAL else g.cornerRadius = radius.toFloat()
        g.setColor(fill)
        if (stroke != 0) g.setStroke(dp(2), stroke)
        return g
    }

    private fun pill(label: String, filled: Boolean, onClick: () -> Unit): TextView {
        val t = txt(label, 19f, bold = true)
        t.setTextColor(if (filled) Color.parseColor("#111111") else Color.WHITE)
        t.background = if (filled) shape(Color.WHITE, Color.WHITE, dp(32)) else shape(0x24FFFFFF, 0x99FFFFFF.toInt(), dp(32))
        t.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)).also { it.topMargin = dp(14) }
        t.setOnClickListener { onClick() }
        return t
    }

    private fun circle(big: String, small: String, filled: Boolean, onClick: () -> Unit): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        l.gravity = Gravity.CENTER
        l.background = if (filled) shape(Color.WHITE, 0, 0, true) else shape(0x24FFFFFF, 0xB3FFFFFF.toInt(), 0, true)
        val c = if (filled) Color.parseColor("#111111") else Color.WHITE
        val a = txt(big, 28f, bold = true); a.setTextColor(c)
        val s = txt(small, 15f, bold = true); s.setTextColor(c)
        l.addView(a); l.addView(s)
        l.layoutParams = LinearLayout.LayoutParams(dp(104), dp(104))
        l.setOnClickListener { onClick() }
        l.isClickable = true
        return l
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun slider(): FrameLayout {
        val tr = FrameLayout(this)
        tr.background = shape(0x29FFFFFF, 0x59FFFFFF, dp(36))
        tr.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(72)).also { it.topMargin = dp(14) }
        val lab = txt("Glisse pour arrêter", 16f, bold = true)
        lab.alpha = .85f
        tr.addView(lab, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val kn = txt("✕", 24f, bold = true)
        kn.setTextColor(Color.parseColor("#111111"))
        kn.background = shape(Color.WHITE, 0, 0, true)
        kn.contentDescription = "Arrêter l’alarme"
        val lp = FrameLayout.LayoutParams(dp(60), dp(60))
        lp.leftMargin = dp(6); lp.topMargin = dp(6)
        tr.addView(kn, lp)
        var x0 = 0f
        kn.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x0 = e.rawX; v.animate().cancel() }
                MotionEvent.ACTION_MOVE -> {
                    v.translationX = (e.rawX - x0).coerceIn(0f, (tr.width - dp(72)).toFloat())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (v.translationX > tr.width * 0.5f) stop() else v.animate().translationX(0f).setDuration(200).start()
                    if (e.actionMasked == MotionEvent.ACTION_UP && v.translationX < dp(4)) v.performClick()
                }
            }
            true
        }
        kn.setOnClickListener { }
        return tr
    }

    private fun build() {
        val p = this.p ?: return
        val timer = p.optString("kind") == "timer"
        val preview = p.optBoolean("preview")
        val style = if (timer) "buttons" else p.optString("style", "slide")
        val color = if (timer) Color.parseColor("#22264F") else try { Color.parseColor(p.optString("color", "#0B3D2C")) } catch (e: Exception) { Color.parseColor("#0B3D2C") }
        val math = p.optJSONObject("math")
        mathLeft = if (!timer && math?.optBoolean("on") == true) maxOf(1, math.optInt("n", 1)) else 0

        val root = FrameLayout(this)
        root.setBackgroundColor(color)
        window.statusBarColor = color
        window.navigationBarColor = color
        if (style == "photo") {
            val f = Store.bgFile(this)
            val bmp = if (f.exists()) try { BitmapFactory.decodeFile(f.path) } catch (e: Exception) { null } else null
            if (bmp != null) {
                val iv = ImageView(this)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.setImageBitmap(bmp)
                root.addView(iv, FrameLayout.LayoutParams(-1, -1))
            } else {
                root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#FF7AA8"), Color.parseColor("#5B8CFF")))
            }
            val ov = View(this)
            ov.setBackgroundColor(0x66000000)
            root.addView(ov, FrameLayout.LayoutParams(-1, -1))
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(22), dp(64), dp(22), dp(36))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        val label = when {
            timer -> "Minuteur terminé"
            preview -> "Aperçu de l’alarme"
            p.optInt("count") > 0 -> "Rappel"
            else -> "Alarme"
        }
        val lt = txt(label, 17f); lt.alpha = .85f
        col.addView(lt)
        timeTv = txt("", if (style == "minimal") 112f else 84f, thin = true)
        col.addView(timeTv)
        val name = if (timer) p.optString("name").ifEmpty { "Minuteur " + AlarmService.fmtDur(p.optLong("total")) }
        else p.optString("name").ifEmpty { SimpleDateFormat("EEEE d MMMM", Locale.FRENCH).format(Date()) }
        val nt = txt(name, 17f); nt.alpha = .9f
        col.addView(nt)

        val space = View(this)
        col.addView(space, LinearLayout.LayoutParams(1, 0, 1f))

        mathBox = LinearLayout(this)
        mathBox.orientation = LinearLayout.VERTICAL
        mathBox.gravity = Gravity.CENTER_HORIZONTAL
        mathBox.setPadding(dp(16), dp(16), dp(16), dp(16))
        mathBox.background = shape(0x24FFFFFF, 0, dp(20))
        mathBox.visibility = View.GONE
        mathQ = txt("", 34f, bold = true)
        mathBox.addView(mathQ)
        mathIn = EditText(this)
        mathIn.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
        mathIn.textSize = 28f
        mathIn.gravity = Gravity.CENTER
        mathIn.setTextColor(Color.parseColor("#111111"))
        mathIn.background = shape(Color.WHITE, 0, dp(12))
        mathIn.imeOptions = EditorInfo.IME_ACTION_DONE
        mathIn.setOnEditorActionListener { _, _, _ -> checkMath(); true }
        mathBox.addView(mathIn, LinearLayout.LayoutParams(-1, dp(60)).also { it.topMargin = dp(12) })
        mathBox.addView(pill("Valider", true) { checkMath() })
        mathMsg = txt("", 14f)
        mathBox.addView(mathMsg, LinearLayout.LayoutParams(-1, -2).also { it.topMargin = dp(8) })
        col.addView(mathBox, LinearLayout.LayoutParams(-1, -2))

        bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        col.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        val can = AlarmService.canSnooze(p) || (preview && p.optJSONObject("snz")?.optBoolean("on") == true)
        val min = p.optJSONObject("snz")?.optInt("min", 5) ?: 5
        when {
            timer -> bottom.addView(row(circle("+1", "min", false) { send(AlarmService.PLUS) }, circle("✕", "Arrêter", true) { stop() }))
            style == "buttons" -> bottom.addView(
                if (can) row(circle("Zz", "$min min", false) { snooze() }, circle("✕", "Arrêter", true) { stop() })
                else row(circle("✕", "Arrêter", true) { stop() })
            )
            style == "minimal" -> {
                bottom.addView(pill("Arrêter", true) { stop() })
                if (can) bottom.addView(pill("Répéter dans $min min", false) { snooze() })
            }
            else -> {
                if (can) bottom.addView(pill("Répéter dans $min min", false) { snooze() })
                bottom.addView(slider())
            }
        }
        setContentView(root)
        h.removeCallbacksAndMessages(null)
        tick()
    }

    private fun row(vararg v: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER
        for (x in v) {
            val cell = FrameLayout(this)
            cell.addView(x, FrameLayout.LayoutParams(dp(104), dp(104), Gravity.CENTER))
            r.addView(cell, LinearLayout.LayoutParams(0, dp(110), 1f))
        }
        return r
    }

    private fun tick() {
        val p = this.p ?: return
        timeTv.text = if (p.optString("kind") == "timer")
            "+" + AlarmService.fmtDur((System.currentTimeMillis() - p.optLong("end")) / 1000)
        else SimpleDateFormat("HH:mm", Locale.FRENCH).format(Date())
        h.postDelayed({ tick() }, 1000)
    }

    private fun send(action: String) {
        val i = Intent(this, AlarmService::class.java)
        i.action = action
        try { startService(i) } catch (e: Exception) { }
        finish()
    }

    private fun snooze() = send(AlarmService.SNOOZE)

    private fun stop() {
        if (mathLeft > 0) { showMath(); return }
        send(AlarmService.STOP)
    }

    private fun showMath() {
        val lvl = p?.optJSONObject("math")?.optInt("lvl", 1) ?: 1
        val q: String
        when (lvl) {
            1 -> { val a = Random.nextInt(2, 31); val b = Random.nextInt(2, 31); q = "$a + $b"; ans = a + b }
            2 -> {
                val a = Random.nextInt(6, 16); val b = Random.nextInt(3, 10)
                if (Random.nextBoolean()) { q = "$a × $b"; ans = a * b }
                else { val x = a * b + Random.nextInt(10, 41); q = "$x − ${a * b}"; ans = x - a * b }
            }
            else -> { val a = Random.nextInt(12, 30); val b = Random.nextInt(12, 30); val c = Random.nextInt(10, 100); q = "$a × $b + $c"; ans = a * b + c }
        }
        mathQ.text = "$q = ?"
        mathIn.setText("")
        mathMsg.text = if (mathLeft > 1) "Encore $mathLeft calculs" else "Dernier calcul"
        bottom.visibility = View.GONE
        mathBox.visibility = View.VISIBLE
        mathIn.requestFocus()
        h.postDelayed({
            getSystemService(InputMethodManager::class.java).showSoftInput(mathIn, InputMethodManager.SHOW_IMPLICIT)
        }, 150)
    }

    private fun checkMath() {
        val v = mathIn.text.toString().trim().toIntOrNull()
        if (v != null && v == ans) {
            mathLeft--
            if (mathLeft > 0) showMath() else send(AlarmService.STOP)
        } else {
            mathIn.setText("")
            mathMsg.text = "Faux, réessaie"
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { /* on ne ferme pas l'alarme avec Retour */ }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        if (AlarmService.listener === myListener) AlarmService.listener = null
        super.onDestroy()
    }
}
