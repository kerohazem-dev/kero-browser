package com.kerohazem.kerobrowser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.*
import org.mozilla.geckoview.*
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {

    companion object {
        var runtime: GeckoRuntime? = null
        const val HOME = "resource://android/assets/home.html"
        const val GOOGLE = "https://www.google.com/"
        const val UBLOCK_ID = "uBlock0@raymondhill.net"
        const val PICK_FILE = 77
    }

    class Tab(val session: GeckoSession) {
        var title = ""
        var url = ""
        var canBack = false
        var desktop = false
    }

    private lateinit var bubble: ImageView
    private val extNames = HashMap<String, String>()
    private val tabs = mutableListOf<Tab>()
    private var cur = 0
    private lateinit var geckoView: GeckoView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var tabBtn: TextView
    private lateinit var backBtn: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private val actions = HashMap<String, WebExtension.Action>()
    private var extDialog: AlertDialog? = null

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun toast(s: String) = ui.post { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    // ---------------------------------------------------------------- UI
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_LTR
        buildUi()
        initRuntime()
        intent?.getStringExtra("dltest")?.let { Downloads.add(this, it, "dltest.zip", null) }
        val first = intent?.data?.toString()
        intent?.getStringExtra("exttest")?.let { p -> bg.execute { ui.postDelayed({ bg.execute { handleExtBytes(File(p).readBytes()) } }, 15000) } }
        val saved = sp().getString("session", "")!!.split('\n').filter { it.startsWith("http") }
        if (first != null) newTab(first, true)
        else if (saved.isNotEmpty()) {
            saved.take(8).forEach { newTab(it, false) }
            selectTab(sp().getInt("session_cur", 0).coerceIn(0, tabs.size - 1))
        } else newTab(homeUrl(), true)
    }

    private fun saveSession() {
        val urls = tabs.map { it.url }.filter { it.startsWith("http") }
        sp().edit().putString("session", urls.joinToString("\n")).putInt("session_cur", cur.coerceAtMost(maxOf(0, urls.size - 1))).apply()
    }

    override fun onPause() { saveSession(); super.onPause() }
    override fun onStop() { saveSession(); super.onStop() }

    private fun btn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        minWidth = dp(44)
        setPadding(dp(4), dp(8), dp(4), dp(8))
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1230"))
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        backBtn = btn("‹") { goBack() }
        urlBar = EditText(this).apply {
            setSingleLine()
            hint = "ابحث أو اكتب عنوان"
            setHintTextColor(Color.parseColor("#8a85b0"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(dp(16), 0, dp(16), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.parseColor("#232a5c"))
            }
            setOnEditorActionListener { _, _, _ -> go(text.toString()); true }
            setOnFocusChangeListener { _, f -> if (f) post { selectAll() } }
        }
        tabBtn = btn("1") { showTabs() }.apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setStroke(dp(2), Color.WHITE)
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            minWidth = dp(30); minimumHeight = dp(30)
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(dp(40), dp(44)))
        bar.addView(urlBar, LinearLayout.LayoutParams(0, dp(44), 1f))
        bar.addView(btn("↻") { currentSession()?.reload() }, LinearLayout.LayoutParams(dp(40), dp(44)))
        bar.addView(tabBtn, LinearLayout.LayoutParams(dp(34), dp(34)).apply { setMargins(dp(4), 0, dp(4), 0) })
        bar.addView(btn("⋮") { showMenu() }, LinearLayout.LayoutParams(dp(36), dp(44)))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            progressDrawable.setColorFilter(Color.parseColor("#ff9a3c"), android.graphics.PorterDuff.Mode.SRC_IN)
        }
        geckoView = GeckoView(this)
        root.addView(bar)
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        root.addView(geckoView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        bubble = ImageView(this).apply {
            setImageResource(R.drawable.ic_puzzle); setColorFilter(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#ff9a3c"), Color.parseColor("#ff5a1f"))).apply { shape = GradientDrawable.OVAL }
            setPadding(dp(11), dp(11), dp(11), dp(11)); elevation = dp(8).toFloat(); visibility = View.GONE; alpha = 0.92f
            var dx = 0f; var dy = 0f; var sx = 0f; var sy = 0f; var moved = false
            setOnTouchListener { v, e ->
                when (e.action) {
                    android.view.MotionEvent.ACTION_DOWN -> { dx = v.x - e.rawX; dy = v.y - e.rawY; sx = e.rawX; sy = e.rawY; moved = false }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (Math.abs(e.rawX - sx) > dp(6) || Math.abs(e.rawY - sy) > dp(6)) moved = true
                        if (moved) {
                            val pw = (v.parent as View).width; val ph = (v.parent as View).height
                            v.x = (e.rawX + dx).coerceIn(0f, (pw - v.width).toFloat()); v.y = (e.rawY + dy).coerceIn(0f, (ph - v.height).toFloat())
                        }
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        if (!moved) openUserExt() else sp().edit().putFloat("bx", v.x).putFloat("by", v.y).apply()
                    }
                }
                true
            }
        }
        addContentView(bubble, FrameLayout.LayoutParams(dp(50), dp(50)))
        bubble.post {
            val pw = (bubble.parent as View).width; val ph = (bubble.parent as View).height
            bubble.x = sp().getFloat("bx", (pw - dp(66)).toFloat()).coerceIn(0f, (pw - dp(50)).toFloat())
            bubble.y = sp().getFloat("by", (ph * 0.62f)).coerceIn(0f, (ph - dp(50)).toFloat())
        }
    }

    private fun sp() = getSharedPreferences("kb", Context.MODE_PRIVATE)
    private fun homeUrl() = if (sp().getString("home", "google") == "custom") HOME else GOOGLE

    private fun applyView(t: Tab) {
        t.session.settings.userAgentMode = if (t.desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        t.session.settings.viewportMode = if (t.desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
    }

    private fun toggleDesktop() {
        val t = tabs.getOrNull(cur) ?: return
        t.desktop = !t.desktop
        applyView(t)
        t.session.reload()
        toast(if (t.desktop) "وضع الكمبيوتر: شغال" else "وضع الموبايل: شغال")
    }

    private fun translateUrl(url: String, lang: String): String? {
        val u = try { Uri.parse(url) } catch (e: Exception) { return null }
        val host = u.host ?: return null
        if (!url.startsWith("http")) return null
        val h = host.replace("-", "--").replace(".", "-") + ".translate.goog"
        val q = StringBuilder(u.encodedPath ?: "/")
        val parts = ArrayList<String>()
        u.encodedQuery?.let { parts.add(it) }
        parts.add("_x_tr_sl=auto"); parts.add("_x_tr_tl=$lang"); parts.add("_x_tr_hl=$lang"); parts.add("_x_tr_pto=wapp")
        return "https://$h$q?" + parts.joinToString("&")
    }

    private fun untranslateUrl(url: String): String? {
        val u = Uri.parse(url); val h = u.host ?: return null
        if (!h.endsWith(".translate.goog")) return null
        val orig = h.removeSuffix(".translate.goog").replace("--", "\u0000").replace("-", ".").replace("\u0000", "-")
        val q = (u.encodedQuery ?: "").split("&").filter { it.isNotEmpty() && !it.startsWith("_x_tr_") }.joinToString("&")
        return "https://$orig" + (u.encodedPath ?: "/") + (if (q.isNotEmpty()) "?$q" else "")
    }

    private fun showTranslate() {
        val t = tabs.getOrNull(cur) ?: return
        val back = untranslateUrl(t.url)
        if (back != null) { t.session.loadUri(back); return }
        if (!t.url.startsWith("http")) { toast("افتح صفحة موقع الأول"); return }
        val langs = arrayOf("العربية" to "ar", "English" to "en", "Français" to "fr", "Español" to "es", "Deutsch" to "de", "Türkçe" to "tr")
        AlertDialog.Builder(this).setTitle("ترجمة الصفحة إلى")
            .setItems(langs.map { it.first }.toTypedArray()) { _, i -> translateUrl(t.url, langs[i].second)?.let { t.session.loadUri(it) } }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun showMenu() {
        val t = tabs.getOrNull(cur)
        val d = t?.desktop == true
        val translated = t != null && untranslateUrl(t.url) != null
        val INK = Color.parseColor("#1b1f3b"); val SUBC = Color.parseColor("#6b7194"); val CHIP = Color.parseColor("#e8ecfb"); val ACC = Color.parseColor("#ff7a18")
        fun rr(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
        val dlg = android.app.Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rr(Color.parseColor("#fbfbff"), 24); setPadding(dp(8), dp(10), dp(8), dp(10)); layoutDirection = View.LAYOUT_DIRECTION_RTL }
        fun act(icon: Int, enabled: Boolean, f: () -> Unit) = ImageView(this).apply {
            setImageResource(icon); setColorFilter(if (enabled) INK else Color.parseColor("#b5b9d1")); background = rr(CHIP, 24)
            setPadding(dp(9), dp(9), dp(9), dp(9)); setOnClickListener { dlg.dismiss(); f() }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; layoutDirection = View.LAYOUT_DIRECTION_LTR; setPadding(dp(4), dp(4), dp(4), dp(8)) }
        val quick = listOf(
            act(R.drawable.ic_back, t?.canBack == true) { goBack() },
            act(R.drawable.ic_forward, true) { currentSession()?.goForward() },
            act(R.drawable.ic_share, true) { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, t?.url ?: "") }, "مشاركة")) },
            act(R.drawable.ic_download, true) { showDownloads() },
            act(R.drawable.ic_refresh, true) { currentSession()?.reload() }
        )
        quick.forEach { row.addView(it, LinearLayout.LayoutParams(0, dp(42), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }) }
        card.addView(row)
        fun divider(label: String) {
            card.addView(View(this).apply { setBackgroundColor(Color.parseColor("#e3e6f3")) }, LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(10), dp(4), dp(10), dp(2)) })
            card.addView(TextView(this).apply { text = label; setTextColor(SUBC); textSize = 12f; setPadding(dp(14), dp(6), dp(14), dp(2)) })
        }
        fun item(icon: Int, label: String, check: Boolean? = null, f: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { dlg.dismiss(); f() }
                val o = TypedValue(); if (theme.resolveAttribute(android.R.attr.selectableItemBackground, o, true)) foreground = resources.getDrawable(o.resourceId, theme)
            }
            r.addView(ImageView(this).apply { setImageResource(icon); setColorFilter(INK) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            r.addView(TextView(this).apply { text = label; setTextColor(INK); textSize = 15f; setPadding(dp(14), 0, dp(6), 0) }, LinearLayout.LayoutParams(0, -2, 1f))
            if (check != null) r.addView(TextView(this).apply {
                text = if (check) "✓" else ""; gravity = Gravity.CENTER; setTextColor(Color.WHITE); textSize = 14f
                background = if (check) rr(ACC, 6) else GradientDrawable().apply { setStroke(dp(2), Color.parseColor("#9aa0c4")); cornerRadius = dp(6).toFloat() }
            }, LinearLayout.LayoutParams(dp(22), dp(22)))
            card.addView(r, LinearLayout.LayoutParams(-1, dp(46)))
        }
        divider("تصفح")
        item(R.drawable.ic_add, "تبويب جديد") { newTab(homeUrl(), true) }
        item(R.drawable.ic_home, "الصفحة الرئيسية") { currentSession()?.loadUri(homeUrl()) }
        item(R.drawable.ic_desktop, "وضع الكمبيوتر", d) { toggleDesktop() }
        divider("مكتبتي")
        item(R.drawable.ic_history, "السجل") { showHistory() }
        item(R.drawable.ic_download, "التنزيلات") { showDownloads() }
        item(R.drawable.ic_puzzle, "الإضافات") { showExtensions() }
        divider("أدوات")
        item(R.drawable.ic_translate, if (translated) "عرض الصفحة الأصلية" else "ترجمة الصفحة", translated) { showTranslate() }
        item(R.drawable.ic_link, "فك الروابط المختصرة") { showUnshorten(null) }
        item(R.drawable.ic_shield, "مانع الإعلانات (uBlock Origin)") { openUblockSettings() }
        divider("النظام")
        item(R.drawable.ic_tune, "الإعدادات") { showSettings() }
        item(R.drawable.ic_person, "المطور") { showAbout() }
        dlg.setContentView(ScrollView(this).apply { addView(card); isVerticalScrollBarEnabled = false })
        dlg.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.TOP or Gravity.END)
            val lp = attributes; lp.y = dp(56); lp.x = dp(8); lp.width = minOf(dp(280), (resources.displayMetrics.widthPixels * 0.72).toInt())
            lp.height = (resources.displayMetrics.heightPixels * 0.85).toInt(); attributes = lp
        }
        dlg.show()
    }

    private fun showAbout() {
        val NAVY = Color.parseColor("#0b1030"); val CARD = Color.parseColor("#161d4a"); val ACC = Color.parseColor("#ff9a3c")
        fun rr(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(16), dp(20), dp(16), dp(24)); setBackgroundColor(NAVY) }
        col.addView(TextView(this).apply { text = "معلومات المطور"; setTextColor(Color.WHITE); textSize = 22f; setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER })
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = rr(CARD, 20); setPadding(dp(18), dp(18), dp(18), dp(18)) }
        card.addView(ImageView(this).apply { try { setImageBitmap(android.graphics.BitmapFactory.decodeStream(assets.open("logo_globe.png"))) } catch (_: Exception) {} }, LinearLayout.LayoutParams(dp(80), dp(80)))
        card.addView(TextView(this).apply { text = "Kero Browser"; setTextColor(ACC); textSize = 20f; setTypeface(null, Typeface.BOLD); setPadding(0, dp(8), 0, 0) })
        card.addView(TextView(this).apply { text = "creat by KeRo Hazem"; setTextColor(Color.WHITE); textSize = 16f; setPadding(0, dp(4), 0, dp(2)); letterSpacing = 0.05f })
        card.addView(TextView(this).apply { text = "النسخة 1.5 · محرك Gecko"; setTextColor(Color.parseColor("#9aa4d6")); textSize = 12f })
        col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        val sup = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; background = rr(CARD, 20); setPadding(dp(18), dp(18), dp(18), dp(18)) }
        sup.addView(TextView(this).apply { text = "ادعم المطور"; setTextColor(Color.WHITE); textSize = 18f; setTypeface(null, Typeface.BOLD) })
        sup.addView(TextView(this).apply { text = "لو التطبيق عجبك تقدر تدعمه عن طريق InstaPay"; setTextColor(Color.parseColor("#9aa4d6")); textSize = 13f; gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(12)) })
        val qrBox = FrameLayout(this).apply { background = rr(Color.WHITE, 16); setPadding(dp(8), dp(8), dp(8), dp(8)) }
        qrBox.addView(ImageView(this).apply { adjustViewBounds = true; try { setImageBitmap(android.graphics.BitmapFactory.decodeStream(assets.open("instapay_qr.jpg"))) } catch (_: Exception) {} }, FrameLayout.LayoutParams(-1, -2))
        sup.addView(qrBox, LinearLayout.LayoutParams(dp(250), -2))
        val handle = "kerohaz@instapay"
        sup.addView(TextView(this).apply { text = handle; setTextColor(ACC); textSize = 17f; setTypeface(null, Typeface.BOLD); setPadding(0, dp(14), 0, dp(6)); setTextIsSelectable(true) })
        sup.addView(TextView(this).apply {
            text = "نسخ العنوان"; setTextColor(Color.parseColor("#2A1A00")); textSize = 15f; gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor("#FFB020"), Color.parseColor("#FF7A18"))).apply { cornerRadius = dp(22).toFloat() }
            setOnClickListener {
                (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("instapay", handle))
                Toast.makeText(this@MainActivity, "اتنسخ: $handle", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(dp(180), dp(44)))
        col.addView(sup, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        col.addView(TextView(this).apply { text = "شكرا لاستخدامك التطبيق ❤"; setTextColor(Color.parseColor("#9aa4d6")); textSize = 12f; gravity = Gravity.CENTER; setPadding(0, dp(16), 0, 0) })
        AlertDialog.Builder(this).setView(ScrollView(this).apply { setBackgroundColor(NAVY); addView(col) }).setPositiveButton("إغلاق", null).show()
    }

    private val shorteners = setOf(
        "bit.ly", "t.co", "tinyurl.com", "goo.gl", "ow.ly", "is.gd", "cutt.ly", "rebrand.ly", "shorturl.at",
        "buff.ly", "t.ly", "rb.gy", "lnkd.in", "fb.me", "amzn.to", "youtu.be", "wa.me", "bitly.com", "tiny.cc", "s.id", "v.gd", "x.co"
    )

    // history: lines "ts<TAB>title<TAB>url"
    private val histFile by lazy { File(filesDir, "history.tsv") }
    private fun addHistory(url: String, title: String) {
        if (!url.startsWith("http")) return
        bg.execute {
            try {
                val lines = if (histFile.exists()) histFile.readLines().toMutableList() else mutableListOf()
                if (lines.lastOrNull()?.substringAfterLast('\t') == url) lines.removeAt(lines.size - 1)
                lines.add("${System.currentTimeMillis()}\t${title.replace('\t', ' ').replace('\n', ' ')}\t$url")
                histFile.writeText(lines.takeLast(500).joinToString("\n") + "\n")
            } catch (e: Exception) { }
        }
    }
    private fun updateHistoryTitle(url: String, title: String) {
        if (!url.startsWith("http") || title.isEmpty()) return
        bg.execute {
            try {
                if (!histFile.exists()) return@execute
                val lines = histFile.readLines().toMutableList()
                val i = lines.indexOfLast { it.substringAfterLast('\t') == url }
                if (i >= 0) { val ts = lines[i].substringBefore('\t'); lines[i] = "$ts\t${title.replace('\t', ' ')}\t$url"; histFile.writeText(lines.joinToString("\n") + "\n") }
            } catch (e: Exception) { }
        }
    }

    private fun showHistory() {
        val rows = try { if (histFile.exists()) histFile.readLines().filter { it.isNotBlank() }.reversed() else emptyList() } catch (e: Exception) { emptyList() }
        val fmt = java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.ENGLISH)
        val entries = rows.map { it.split('\t') }.filter { it.size >= 3 }
        val b = AlertDialog.Builder(this).setTitle("🕘 السجل")
        if (entries.isEmpty()) b.setMessage("السجل فاضي") else
            b.setItems(entries.map { (it[1].ifEmpty { it[2] }.take(60)) + "\n" + fmt.format(java.util.Date(it[0].toLongOrNull() ?: 0)) + "  ·  " + it[2].removePrefix("https://").removePrefix("http://").take(50) }.toTypedArray()) { _, i ->
                currentSession()?.loadUri(entries[i][2])
            }
        b.setNegativeButton("مسح السجل") { _, _ -> histFile.delete(); toast("تم مسح السجل") }
        b.setNeutralButton("إغلاق", null).show()
    }

    private fun showSettings() {
        val p = sp()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        fun head(t: String) = box.addView(TextView(this).apply { text = t; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#ff9a3c")); setPadding(0, dp(14), 0, dp(4)) })
        fun sw(t: String, on: Boolean, f: (Boolean) -> Unit) = box.addView(Switch(this).apply { text = t; isChecked = on; setPadding(0, dp(6), 0, dp(6)); setOnCheckedChangeListener { _, c -> f(c) } })
        fun bt(t: String, f: () -> Unit) = box.addView(Button(this).apply { text = t; setOnClickListener { f() } })
        head("العرض")
        sw("وضع الكمبيوتر في كل التبويبات الجديدة", p.getBoolean("desktop_default", false)) { p.edit().putBoolean("desktop_default", it).apply() }
        head("الصفحة الرئيسية")
        sw("الصفحة الرئيسية المخصصة بدل جوجل", p.getString("home", "google") == "custom") { p.edit().putString("home", if (it) "custom" else "google").apply() }
        bt("فتح الصفحة المخصصة الآن") { currentSession()?.loadUri(HOME) }
        head("مانع الإعلانات")
        bt("إعدادات uBlock Origin") { openUblockSettings() }
        bt("الإضافات") { showExtensions() }
        head("الخصوصية")
        bt("مسح السجل") { histFile.delete(); toast("تم مسح السجل") }
        bt("مسح الكوكيز والكاش") { runtime?.storageController?.clearData(org.mozilla.geckoview.StorageController.ClearFlags.ALL); toast("تم المسح") }
        head("التحميلات")
        bt("فتح التنزيلات") { showDownloads() }
        head("عن المتصفح")
        bt("المطور ودعم التطبيق") { showAbout() }
        AlertDialog.Builder(this).setTitle("⚙ الإعدادات").setView(ScrollView(this).apply { addView(box) }).setPositiveButton("تمام", null).show()
    }

    private fun isShortLink(u: String): Boolean {
        val host = try { Uri.parse(u).host?.lowercase()?.removePrefix("www.") } catch (e: Exception) { null } ?: return false
        return host in shorteners && host != "youtu.be" && host != "wa.me"
    }

    /** Follow redirects by hand and return the whole chain (last item = final page). */
    private fun resolveChain(start: String): List<String> {
        val chain = ArrayList<String>()
        var cur = start
        chain.add(cur)
        for (i in 0 until 15) {
            val c = java.net.URL(cur).openConnection() as java.net.HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 12000; c.readTimeout = 12000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android 13; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0")
            c.setRequestProperty("Accept", "text/html,*/*")
            val code = c.responseCode
            val loc = c.getHeaderField("Location")
            c.disconnect()
            if (code in 300..399 && loc != null) {
                cur = java.net.URL(java.net.URL(cur), loc).toString()
                if (chain.contains(cur)) break
                chain.add(cur)
            } else break
        }
        return chain
    }

    private fun showUnshorten(prefill: String?) {
        val clip = try {
            (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()
        } catch (e: Exception) { null }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(4)) }
        val et = EditText(this).apply {
            hint = "الصق الرابط المختصر هنا"; setSingleLine(); setText(prefill ?: if (clip != null && clip.startsWith("http")) clip else "")
        }
        val result = TextView(this).apply { setPadding(0, dp(12), 0, dp(4)); setTextIsSelectable(true) }
        box.addView(et); box.addView(result)
        var finalUrl: String? = null
        val dlg = AlertDialog.Builder(this).setTitle("🔗 فك الروابط المختصرة").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("فك الرابط", null)
            .setNeutralButton("افتح النهائي", null)
            .setNegativeButton("إغلاق", null).create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            var u = et.text.toString().trim()
            if (u.isEmpty()) return@setOnClickListener
            if (!u.startsWith("http")) u = "https://$u"
            result.text = "بنتتبع الرابط…"
            dlg.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = false
            bg.execute {
                try {
                    val ch = resolveChain(u)
                    ui.post {
                        finalUrl = ch.last()
                        val sb = StringBuilder()
                        sb.append(if (ch.size == 1) "الرابط ده مش بيحوّل لحتة تانية:\n" else "الموقع الأصلي:\n")
                        sb.append(ch.last()).append("\n\nعدد التحويلات: ").append(ch.size - 1)
                        if (ch.size > 2) { sb.append("\n\nالمسار:"); ch.forEachIndexed { i, x -> sb.append("\n${i + 1}) ").append(x) } }
                        result.text = sb.toString()
                        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = true
                    }
                } catch (e: Exception) { ui.post { result.text = "تعذر تتبع الرابط: " + e.message } }
            }
        }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            finalUrl?.let { u -> dlg.dismiss(); currentSession()?.loadUri(u) }
        }
        if (!prefill.isNullOrEmpty()) dlg.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    }

    // ---------------------------------------------------------------- runtime + extensions
    private fun initRuntime() {
        if (runtime == null) {
            val cfg = File(filesDir, "geckoview-config.yaml")
            val sb = StringBuilder("prefs:\n  xpinstall.signatures.required: false\n  extensions.langpacks.signatures.required: false\n")
            if (!intent.getBooleanExtra("baseline", false)) {
                // low-memory + privacy profile
                val p = linkedMapOf<String, Any>(
                    "dom.ipc.processPrelaunch.enabled" to false,
                    "browser.sessionhistory.max_entries" to 20,
                    "browser.cache.memory.capacity" to 16384,
                    "browser.cache.memory.max_entry_size" to 2048,
                    "browser.cache.disk.capacity" to 102400,
                    "media.memory_cache_max_size" to 16384,
                    "media.memory_caches_combined_limit_kb" to 131072,
                    "network.dns.disablePrefetch" to true,
                    "network.prefetch-next" to false,
                    "network.http.speculative-parallel-limit" to 0,
                    "toolkit.telemetry.enabled" to false,
                    "toolkit.telemetry.unified" to false,
                    "toolkit.telemetry.archive.enabled" to false,
                    "datareporting.healthreport.uploadEnabled" to false,
                    "datareporting.policy.dataSubmissionEnabled" to false,
                    "app.shield.optoutstudies.enabled" to false,
                    "app.normandy.enabled" to false,
                    "browser.crashReports.unsubmittedCheck.enabled" to false,
                    "extensions.getAddons.cache.enabled" to false,
                    "network.captive-portal-service.enabled" to false
                )
                p.forEach { (k, v) -> sb.append("  ").append(k).append(": ").append(v).append("\n") }
            }
            cfg.writeText(sb.toString())
            val settings = GeckoRuntimeSettings.Builder()
                .extensionsWebAPIEnabled(true)
                .configFilePath(cfg.absolutePath)
                .build()
            runtime = GeckoRuntime.create(applicationContext, settings)
        }
        val ctl = runtime!!.webExtensionController
        ctl.setPromptDelegate(object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension, permissions: Array<String>, origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<WebExtension.PermissionPromptResponse>? {
                val r = GeckoResult<WebExtension.PermissionPromptResponse>()
                ui.post {
                    val all = (permissions.toList() + origins.toList()).take(25).joinToString("\n• ", prefix = "• ")
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("إضافة \"" + (extension.metaData.name ?: "إضافة") + "\"؟")
                        .setMessage("هتاخد الصلاحيات دي:\n" + (if (permissions.isEmpty() && origins.isEmpty()) "• بدون صلاحيات خاصة" else all))
                        .setPositiveButton("إضافة") { _, _ -> r.complete(WebExtension.PermissionPromptResponse(true, false, false)) }
                        .setNegativeButton("إلغاء") { _, _ -> r.complete(WebExtension.PermissionPromptResponse(false, false, false)) }
                        .setOnCancelListener { r.complete(WebExtension.PermissionPromptResponse(false, false, false)) }
                        .show()
                }
                return r
            }

            override fun onUpdatePrompt(
                extension: WebExtension, newPermissions: Array<String>, newOrigins: Array<String>,
                newDataCollectionPermissions: Array<String>
            ): GeckoResult<AllowOrDeny>? = GeckoResult.fromValue(AllowOrDeny.ALLOW)

            override fun onOptionalPrompt(
                extension: WebExtension, permissions: Array<String>, origins: Array<String>,
                dataCollectionPermissions: Array<String>
            ): GeckoResult<AllowOrDeny>? = GeckoResult.fromValue(AllowOrDeny.ALLOW)
        })
        ctl.setAddonManagerDelegate(object : WebExtensionController.AddonManagerDelegate {
            override fun onInstalled(extension: WebExtension) {
                setupExt(extension); toast("اتثبتت الإضافة: " + (extension.metaData.name ?: ""))
            }
            override fun onEnabled(extension: WebExtension) { setupExt(extension) }
        })
        ctl.ensureBuiltIn("resource://android/assets/extensions/ublock/", UBLOCK_ID).accept(
            { ext -> android.util.Log.i("KeroBrowser", "UBO_OK " + ext?.metaData?.name + " v" + ext?.metaData?.version + " enabled=" + ext?.metaData?.enabled); if (ext != null) setupExt(ext) },
            { e -> android.util.Log.e("KeroBrowser", "UBO_FAIL " + e?.message); toast("تعذر تشغيل مانع الإعلانات: " + e?.message) })
        ctl.list().accept({ list -> list?.forEach { setupExt(it) } }, { })
    }

    private fun setupExt(ext: WebExtension) {
        ext.setActionDelegate(object : WebExtension.ActionDelegate {
            override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
                if (session == null) { actions[extension.id] = action; extNames[extension.id] = extension.metaData.name ?: extension.id; ui.post { updateBubble() } }
            }
            override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? = popup()
            override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? = popup()
        })
        ext.setTabDelegate(object : WebExtension.TabDelegate {
            override fun onNewTab(source: WebExtension, createDetails: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
                val r = GeckoResult<GeckoSession>()
                ui.post { r.complete(newTab(null, createDetails.active ?: true).session) }
                return r
            }
            override fun onOpenOptionsPage(source: WebExtension) {
                ui.post { source.metaData.optionsPageUrl?.let { newTab(it, true) } }
            }
        })
    }

    private fun userExtIds() = actions.keys.filter { it != UBLOCK_ID }

    private fun updateBubble() {
        if (!::bubble.isInitialized) return
        bubble.visibility = if (userExtIds().isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun openUserExt() {
        val ids = userExtIds()
        when {
            ids.isEmpty() -> toast("مفيش إضافات")
            ids.size == 1 -> actions[ids[0]]?.click()
            else -> AlertDialog.Builder(this).setTitle("اختار إضافة")
                .setItems(ids.map { extNames[it] ?: it }.toTypedArray()) { _, i -> actions[ids[i]]?.click() }.show()
        }
    }

    private fun popup(): GeckoResult<GeckoSession> {
        val r = GeckoResult<GeckoSession>()
        ui.post {
            extDialog?.dismiss()
            val s = GeckoSession()
            s.open(runtime!!)
            val gv = GeckoView(this)
            gv.setSession(s)
            // render at a larger virtual size and scale down so wide popups fit a phone screen
            val vw = dp(440); val vh = dp(680)
            val sc = minOf(0.72f, resources.displayMetrics.widthPixels * 0.92f / vw, resources.displayMetrics.heightPixels * 0.78f / vh)
            val holder = FrameLayout(this)
            gv.pivotX = 0f; gv.pivotY = 0f; gv.scaleX = sc; gv.scaleY = sc
            holder.addView(gv, FrameLayout.LayoutParams(vw, vh))
            val d = AlertDialog.Builder(this).setView(holder).create()
            d.setOnDismissListener { s.close() }
            d.show()
            d.window?.setLayout((vw * sc).toInt() + dp(24), (vh * sc).toInt() + dp(24))
            extDialog = d
            r.complete(s)
        }
        return r
    }

    private fun openUblockSettings() {
        runtime!!.webExtensionController.list().accept({ list ->
            val u = list?.firstOrNull { it.id == UBLOCK_ID }
            val url = u?.metaData?.optionsPageUrl
            if (url != null) newTab(url, true) else toast("إعدادات مانع الإعلانات مش جاهزة لسه")
        }, { toast("تعذر فتح الإعدادات") })
    }

    private fun showExtensions() {
        runtime!!.webExtensionController.list().accept({ list ->
            val exts = list ?: emptyList()
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
            val dlg = AlertDialog.Builder(this).setTitle("الإضافات (${exts.size})").setView(ScrollView(this).apply { addView(box) })
                .setPositiveButton("إغلاق", null).create()
            for (e in exts) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
                val en = e.metaData.enabled
                row.addView(TextView(this).apply {
                    text = (e.metaData.name ?: e.id) + (if (e.isBuiltIn) "  (مدمجة)" else "") + (if (en) "" else "  [متوقفة]")
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); setTypeface(null, Typeface.BOLD)
                })
                val br = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions[e.id]?.let { a ->
                    br.addView(Button(this).apply { text = "فتح"; setOnClickListener { dlg.dismiss(); a.click() } })
                }
                e.metaData.optionsPageUrl?.let { u ->
                    br.addView(Button(this).apply { text = "إعدادات"; setOnClickListener { dlg.dismiss(); newTab(u, true) } })
                }
                if (!e.isBuiltIn) {
                    br.addView(Button(this).apply {
                        text = if (en) "إيقاف" else "تشغيل"
                        setOnClickListener {
                            dlg.dismiss()
                            val c = runtime!!.webExtensionController
                            (if (en) c.disable(e, WebExtensionController.EnableSource.USER) else c.enable(e, WebExtensionController.EnableSource.USER))
                                .accept({ }, { x -> toast("فشل: " + x?.message) })
                        }
                    })
                    br.addView(Button(this).apply {
                        text = "حذف"
                        setOnClickListener {
                            dlg.dismiss()
                            runtime!!.webExtensionController.uninstall(e).accept({ toast("اتحذفت") }, { x -> toast("فشل: " + x?.message) })
                        }
                    })
                }
                row.addView(br)
                box.addView(row)
            }
            box.addView(TextView(this).apply { text = "—— تثبيت إضافة جديدة ——"; gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(6)) })
            fun add(label: String, f: () -> Unit) = box.addView(Button(this).apply { text = label; setOnClickListener { dlg.dismiss(); f() } })
            add("🦊 تصفح متجر إضافات Firefox") { newTab("https://addons.mozilla.org/ar/android/", true) }
            add("🌐 متجر Chrome (من رابط أو معرّف)") { askInstallUrl() }
            add("📁 تثبيت من ملف (.xpi / .crx / .zip)") {
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }, PICK_FILE)
            }
            add("⭐ إضافات مقترحة") { showRecommended() }
            dlg.show()
        }, { toast("تعذر قراءة الإضافات") })
    }

    private fun showRecommended() {
        val names = arrayOf("Dark Reader (وضع ليلي)", "SponsorBlock (تخطي إعلانات يوتيوب)", "Privacy Badger", "Bitwarden", "I still don't care about cookies", "Violentmonkey (سكربتات)")
        val slugs = arrayOf("darkreader", "sponsorblock", "privacy-badger17", "bitwarden-password-manager", "istilldontcareaboutcookies", "violentmonkey")
        AlertDialog.Builder(this).setTitle("إضافات مقترحة").setItems(names) { _, i ->
            installFromUrl("https://addons.mozilla.org/firefox/downloads/latest/${slugs[i]}/latest.xpi")
        }.show()
    }

    private fun askInstallUrl() {
        val et = EditText(this).apply { hint = "رابط من Chrome Web Store أو AMO أو ملف xpi/crx"; setSingleLine() }
        AlertDialog.Builder(this).setTitle("تثبيت من رابط").setView(et)
            .setPositiveButton("تثبيت") { _, _ -> installAny(et.text.toString().trim()) }
            .setNegativeButton("إلغاء", null).show()
    }

    /** Decide how to install a link: Chrome Web Store id, .crx, or Firefox .xpi. */
    private fun installAny(link: String) {
        if (link.isEmpty()) return
        val isChromeStore = link.contains("chromewebstore.google.com") || link.contains("chrome.google.com/webstore") ||
            (Regex("^[a-p]{32}$").matches(link))
        if (isChromeStore) {
            val id = Crx.extractId(link)
            if (id == null) { toast("مش لاقي معرّف الإضافة في الرابط"); return }
            toast("بنحمّل الإضافة من متجر Chrome…")
            bg.execute {
                try {
                    val f = File(cacheDir, "dl_$id.crx"); Crx.download(id, f)
                    installCrxFile(f, id)
                } catch (e: Exception) { toast("فشل التحميل: " + e.message) }
            }
        } else if (link.endsWith(".crx") || link.contains(".crx?")) {
            bg.execute {
                try {
                    val f = File(cacheDir, "dl_${System.currentTimeMillis()}.crx")
                    java.net.URL(link).openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
                    installCrxFile(f, null)
                } catch (e: Exception) { toast("فشل التحميل: " + e.message) }
            }
        } else installFromUrl(link)
    }

    private fun installCrxFile(f: File, id: String?) {
        try {
            val xpi = File(cacheDir, "conv_${System.currentTimeMillis()}.xpi")
            xpi.writeBytes(Crx.convert(f.readBytes(), id))
            installFromUrl(Uri.fromFile(xpi).toString(), true)
        } catch (e: Exception) { toast("ملف الإضافة مش صالح: " + e.message) }
    }

    private fun installFromUrl(uri: String, fromFile: Boolean = false) {
        ui.post {
            toast("بنثبّت الإضافة…")
            runtime!!.webExtensionController.install(
                uri,
                if (fromFile) WebExtensionController.INSTALLATION_METHOD_FROM_FILE else WebExtensionController.INSTALLATION_METHOD_MANAGER
            ).accept(
                { ext -> if (ext != null) { android.util.Log.i("KeroBrowser", "EXT_OK " + ext.id); setupExt(ext); toast("تم تثبيت: " + (ext.metaData.name ?: "")) } },
                { e ->
                    val code = (e as? WebExtension.InstallException)?.code
                    val m = (e?.message ?: "").ifEmpty { "" } + (if (code != null) " code=$code" else "") + " " + (e?.javaClass?.simpleName ?: "")
                    android.util.Log.i("KeroBrowser", "EXT_FAIL " + e)
                    toast(
                        if (m.contains("sign", true) || m.contains("-3")) "الإضافة دي غير موقّعة من Mozilla، فايرفوكس رفض تثبيتها. ($m)"
                        else "فشل التثبيت: $m"
                    )
                })
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILE && resultCode == RESULT_OK && data?.data != null) {
            val u = data.data!!
            bg.execute {
                try { handleExtBytes(contentResolver.openInputStream(u)!!.use { it.readBytes() }) }
                catch (e: Exception) { toast("تعذر قراءة الملف: " + e.message) }
            }
        }
    }

    /** Any picked extension file: crx, zip or xpi, signed or not. Rewrites the manifest only when needed. */
    private fun handleExtBytes(bytes: ByteArray) {
        try {
            val raw = Crx.stripRoot(Crx.zipBytes(bytes))
            val out = if (Crx.needsFix(raw)) Crx.convert(raw, null) else raw
            val x = File(cacheDir, "ext_${System.currentTimeMillis()}.xpi"); x.writeBytes(out)
            android.util.Log.i("KeroBrowser", "EXT_FILE fix=${out !== raw} size=${out.size}")
            installFromUrl(Uri.fromFile(x).toString(), true)
        } catch (e: Exception) {
            android.util.Log.i("KeroBrowser", "EXT_BAD " + e)
            toast("ملف الإضافة مش صالح: " + e.message)
        }
    }

    // ---------------------------------------------------------------- tabs & navigation
    private fun currentSession(): GeckoSession? = tabs.getOrNull(cur)?.session

    private fun newTab(uri: String?, select: Boolean): Tab {
        val s = GeckoSession(GeckoSessionSettings.Builder().usePrivateMode(false).build())
        val tab = Tab(s)
        if (sp().getBoolean("desktop_default", false)) { tab.desktop = true; applyView(tab) }
        wire(tab)
        s.open(runtime!!)
        tabs.add(tab)
        if (select) selectTab(tabs.size - 1)
        if (uri != null) s.loadUri(uri)
        updateCount()
        return tab
    }

    private fun selectTab(i: Int) {
        if (i !in tabs.indices) return
        tabs.getOrNull(cur)?.let { if (it !== tabs[i]) it.session.setActive(false) }
        cur = i
        val t = tabs[i]
        t.session.setActive(true)
        geckoView.setSession(t.session)
        runtime?.webExtensionController?.setTabActive(t.session, true)
        urlBar.setText(shownUrl(t.url))
        backBtn.alpha = if (t.canBack) 1f else 0.4f
        updateCount()
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs.removeAt(i)
        t.session.close()
        if (tabs.isEmpty()) { newTab(homeUrl(), true); return }
        if (cur >= tabs.size) cur = tabs.size - 1
        selectTab(cur)
    }

    private fun updateCount() { tabBtn.text = tabs.size.toString() }

    private fun showTabs() {
        val names = tabs.mapIndexed { i, t -> (if (i == cur) "● " else "○ ") + (t.title.ifEmpty { shownUrl(t.url).ifEmpty { "تبويب جديد" } }) }.toTypedArray()
        AlertDialog.Builder(this).setTitle("التبويبات")
            .setItems(names) { _, i -> selectTab(i) }
            .setPositiveButton("➕ جديد") { _, _ -> newTab(homeUrl(), true) }
            .setNegativeButton("إغلاق الحالي") { _, _ -> closeTab(cur) }
            .setNeutralButton("إلغاء", null).show()
    }

    private fun shownUrl(u: String) = if (u.startsWith("resource://android/assets/home.html")) "" else u

    private fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") || t.startsWith("resource:") || t.startsWith("about:") || t.startsWith("moz-extension:") -> t
            !t.contains(" ") && t.contains(".") -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t)
        }
        if (isShortLink(url)) showUnshorten(url) else currentSession()?.loadUri(url)
        urlBar.clearFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBar.windowToken, 0)
    }

    private fun goBack() { val t = tabs.getOrNull(cur) ?: return; if (t.canBack) t.session.goBack() }

    override fun onBackPressed() {
        val t = tabs.getOrNull(cur)
        if (t != null && t.canBack) t.session.goBack()
        else if (tabs.size > 1) closeTab(cur)
        else super.onBackPressed()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.data?.toString()?.let { newTab(it, true) }
    }

    private fun wire(tab: Tab) {
        val s = tab.session
        s.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession, url: String?, perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                tab.url = url ?: ""
                addHistory(tab.url, tab.title)
                if (tabs.getOrNull(cur) === tab) urlBar.setText(shownUrl(tab.url))
            }
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canBack = canGoBack
                if (tabs.getOrNull(cur) === tab) backBtn.alpha = if (canGoBack) 1f else 0.4f
            }
            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val u = request.uri
                if (u.startsWith("https://kero.local/unshorten")) { ui.post { showUnshorten(null) }; return GeckoResult.fromValue(AllowOrDeny.DENY) }
                if (u.startsWith("https://kero.local/downloads")) { ui.post { showDownloads() }; return GeckoResult.fromValue(AllowOrDeny.DENY) }
                if (u.startsWith("https://kero.local/extensions")) { ui.post { showExtensions() }; return GeckoResult.fromValue(AllowOrDeny.DENY) }
                val path = u.substringBefore('?')
                if (path.endsWith(".xpi") || path.endsWith(".crx") || u.contains("addons.mozilla.org/firefox/downloads/")) {
                    ui.post { installAny(u) }
                    return GeckoResult.fromValue(AllowOrDeny.DENY)
                }
                return null
            }
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                val r = GeckoResult<GeckoSession>()
                ui.post { r.complete(newTab(null, true).session) }
                return r
            }
        }
        s.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgressChange(session: GeckoSession, p: Int) {
                if (tabs.getOrNull(cur) === tab) { progress.progress = p; progress.visibility = if (p in 1..99) View.VISIBLE else View.INVISIBLE }
            }
        }
        s.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title ?: ""; updateHistoryTitle(tab.url, tab.title) }
            override fun onCrash(session: GeckoSession) { ui.post { toast("الصفحة وقفت، بنعيد التحميل"); session.close(); session.open(runtime!!); if (tabs.getOrNull(cur) === tab) geckoView.setSession(session); session.loadUri(if (tab.url.startsWith("http")) tab.url else homeUrl()) } }
            override fun onKill(session: GeckoSession) { ui.post { toast("الصفحة اتقفلت لتوفير الذاكرة، بنعيد التحميل"); session.open(runtime!!); if (tabs.getOrNull(cur) === tab) geckoView.setSession(session); session.loadUri(if (tab.url.startsWith("http")) tab.url else homeUrl()) } }
            override fun onCloseRequest(session: GeckoSession) { val i = tabs.indexOfFirst { it === tab }; ui.post { closeTab(i) } }
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                download(response)
            }
        }
    }

    private fun download(r: WebResponse) {
        try {
            val name = URLUtil.guessFileName(r.uri, r.headers["content-disposition"], r.headers["content-type"])
            Downloads.add(this, r.uri, name, r.headers["content-type"])
            toast("بدأ التحميل السريع: $name")
        } catch (e: Exception) { toast("تعذر التحميل: " + e.message) }
    }

    private fun showDownloads() {
        Downloads.init(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val dlg = AlertDialog.Builder(this).setTitle("⬇ التحميلات").setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("إغلاق", null).create()
        fun render() {
            box.removeAllViews()
            val list = Downloads.items.toList()
            if (list.isEmpty()) box.addView(TextView(this).apply { text = "مفيش تحميلات لسه" })
            for (it in list) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
                val pct = if (it.total > 0) (it.downloaded() * 100 / it.total).toInt() else 0
                row.addView(TextView(this).apply { text = it.name; setTypeface(null, Typeface.BOLD) })
                val st = when (it.state) {
                    "running" -> "${Downloads.fmt(it.downloaded())} / ${if (it.total > 0) Downloads.fmt(it.total) else "؟"}  ·  ${Downloads.fmt(it.speed)}/s  ·  ${it.segStart.size} اتصالات"
                    "paused" -> "متوقف ${pct}%"
                    "done" -> "اكتمل · ${Downloads.fmt(it.total)}"
                    "error" -> "فشل: ${it.error}"
                    else -> "في الانتظار"
                }
                row.addView(TextView(this).apply { text = st; setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) })
                if (it.state == "running" || it.state == "paused") row.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progress = pct })
                val br = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                if (it.state == "running") br.addView(Button(this).apply { text = "إيقاف مؤقت"; setOnClickListener { _ -> Downloads.pause(it) } })
                if (it.state == "paused" || it.state == "error") br.addView(Button(this).apply { text = "استكمال"; setOnClickListener { _ -> Downloads.start(it) } })
                if (it.state == "done") br.addView(Button(this).apply {
                    text = "فتح"
                    setOnClickListener { _ ->
                        try {
                            val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.name.substringAfterLast('.', "").lowercase()) ?: "*/*"
                            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(it.finalUri), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        } catch (e: Exception) { toast("مفيش تطبيق يفتح الملف ده") }
                    }
                })
                br.addView(Button(this).apply { text = "حذف"; setOnClickListener { _ -> Downloads.remove(it, it.state != "done"); render() } })
                row.addView(br)
                box.addView(row)
            }
        }
        render()
        val tick = object : Runnable { override fun run() { if (dlg.isShowing) { render(); ui.postDelayed(this, 1000) } } }
        dlg.show(); ui.postDelayed(tick, 1000)
    }
}
