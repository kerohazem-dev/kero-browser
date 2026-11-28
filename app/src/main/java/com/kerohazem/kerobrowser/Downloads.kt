package com.kerohazem.kerobrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.URLUtil
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Multi-connection download manager with pause/resume. State survives restarts. */
object Downloads {
    const val UA = "Mozilla/5.0 (Android 13; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0"
    const val MAX_SEGMENTS = 6

    class Item(val id: Long, val url: String, var name: String) {
        @Volatile var total = -1L
        @Volatile var state = "queued"      // queued, running, paused, done, error
        @Volatile var error = ""
        @Volatile var speed = 0L
        var segStart = LongArray(0)          // start offset of each segment
        var segEnd = LongArray(0)            // inclusive end
        var segDone = LongArray(0)           // bytes downloaded per segment
        @Volatile var cancel = false
        @Volatile var finalUri = ""
        fun downloaded(): Long = if (segDone.isEmpty()) 0 else segDone.sum()
    }

    private val pool = Executors.newCachedThreadPool()
    val items = ArrayList<Item>()
    private lateinit var app: Context
    private var inited = false

    @Synchronized fun init(c: Context) {
        if (inited) return
        app = c.applicationContext
        inited = true
        try {
            val arr = JSONArray(app.getSharedPreferences("dl", 0).getString("items", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val it = Item(o.getLong("id"), o.getString("url"), o.getString("name"))
                it.total = o.getLong("total"); it.state = o.getString("state"); it.finalUri = o.optString("uri")
                val s = o.getJSONArray("s"); val e = o.getJSONArray("e"); val d = o.getJSONArray("d")
                it.segStart = LongArray(s.length()) { j -> s.getLong(j) }
                it.segEnd = LongArray(e.length()) { j -> e.getLong(j) }
                it.segDone = LongArray(d.length()) { j -> d.getLong(j) }
                if (it.state == "running" || it.state == "queued") it.state = "paused"
                items.add(it)
            }
        } catch (e: Exception) { }
    }

    private fun file(it: Item) = File(app.getExternalFilesDir("downloads") ?: app.filesDir, "${it.id}.part")

    @Synchronized fun save() {
        val arr = JSONArray()
        for (it in items) arr.put(JSONObject().apply {
            put("id", it.id); put("url", it.url); put("name", it.name); put("total", it.total); put("state", it.state)
            put("uri", it.finalUri)
            put("s", JSONArray(it.segStart.toList())); put("e", JSONArray(it.segEnd.toList())); put("d", JSONArray(it.segDone.toList()))
        })
        app.getSharedPreferences("dl", 0).edit().putString("items", arr.toString()).apply()
    }

    fun add(c: Context, url: String, suggested: String?, contentType: String?): Item {
        init(c)
        val name = suggested ?: URLUtil.guessFileName(url, null, contentType)
        val it = Item(System.currentTimeMillis(), url, name)
        synchronized(this) { items.add(0, it) }
        start(it)
        return it
    }

    fun start(it: Item) {
        if (it.state == "running" || it.state == "done") return
        it.cancel = false; it.state = "running"; it.error = ""
        app.startService(Intent(app, DownloadService::class.java))
        pool.execute { run(it) }
    }

    fun pause(it: Item) { if (it.state == "running") { it.cancel = true; it.state = "paused" } }
    fun remove(it: Item, deleteFile: Boolean) {
        it.cancel = true
        synchronized(this) { items.remove(it) }
        if (deleteFile) file(it).delete()
        save()
    }

    private fun open(url: String, range: String?): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = true
        c.connectTimeout = 15000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Encoding", "identity")
        if (range != null) c.setRequestProperty("Range", range)
        return c
    }

    private fun run(it: Item) {
        try {
            val f = file(it)
            if (it.segStart.isEmpty()) {
                // probe size and range support
                val c = open(it.url, "bytes=0-0")
                val code = c.responseCode
                var total = -1L
                var ranges = false
                if (code == 206) {
                    val cr = c.getHeaderField("Content-Range") // bytes 0-0/12345
                    total = cr?.substringAfter('/')?.toLongOrNull() ?: -1L
                    ranges = total > 0
                } else if (code == 200) total = c.contentLengthLong
                c.disconnect()
                it.total = total
                val n = if (ranges && total > 1_000_000) MAX_SEGMENTS else 1
                if (n == 1) {
                    it.segStart = longArrayOf(0); it.segEnd = longArrayOf(if (total > 0) total - 1 else Long.MAX_VALUE); it.segDone = longArrayOf(0)
                } else {
                    val chunk = total / n
                    it.segStart = LongArray(n) { i -> i * chunk }
                    it.segEnd = LongArray(n) { i -> if (i == n - 1) total - 1 else (i + 1) * chunk - 1 }
                    it.segDone = LongArray(n)
                }
                RandomAccessFile(f, "rw").use { r -> if (total > 0) r.setLength(total) }
            }
            var lastBytes = it.downloaded(); var lastT = System.currentTimeMillis()
            val threads = ArrayList<Thread>()
            val failure = arrayOfNulls<String>(1)
            for (i in it.segStart.indices) {
                val t = Thread {
                    try { segment(it, i, f) } catch (e: Exception) { if (!it.cancel) failure[0] = e.message ?: "error" }
                }
                t.start(); threads.add(t)
            }
            while (threads.any { t -> t.isAlive }) {
                Thread.sleep(700)
                val now = System.currentTimeMillis(); val b = it.downloaded()
                it.speed = (b - lastBytes) * 1000 / maxOf(1, now - lastT); lastBytes = b; lastT = now
                save()
            }
            it.speed = 0
            if (it.cancel) { it.state = "paused"; save(); return }
            if (failure[0] != null) { it.state = "error"; it.error = failure[0]!!; save(); return }
            publish(it, f)
            it.state = "done"; save()
        } catch (e: Exception) {
            if (it.cancel) it.state = "paused" else { it.state = "error"; it.error = e.message ?: "error" }
            save()
        }
    }

    private fun segment(it: Item, i: Int, f: File) {
        var pos = it.segStart[i] + it.segDone[i]
        val end = it.segEnd[i]
        if (end != Long.MAX_VALUE && pos > end) return
        val range = if (it.total > 0 || it.segStart.size > 1) "bytes=$pos-" + (if (end == Long.MAX_VALUE) "" else end.toString()) else null
        val c = open(it.url, range)
        val code = c.responseCode
        if (code != 200 && code != 206) throw Exception("HTTP $code")
        if (code == 200 && it.segStart.size > 1) throw Exception("server ignored ranges")
        val buf = ByteArray(64 * 1024)
        RandomAccessFile(f, "rw").use { raf ->
            raf.seek(if (code == 200) 0 else pos)
            c.inputStream.use { ins ->
                while (!it.cancel) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    val take = if (end == Long.MAX_VALUE) n else minOf(n.toLong(), end - pos + 1).toInt()
                    if (take <= 0) break
                    raf.write(buf, 0, take)
                    pos += take; it.segDone[i] += take
                }
            }
        }
        c.disconnect()
    }

    private fun publish(it: Item, f: File) {
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(it.name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, it.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw Exception("MediaStore")
            app.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { i -> i.copyTo(o) } }
            it.finalUri = uri.toString()
            f.delete()
        } else {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            dir.mkdirs()
            val dst = File(dir, it.name)
            f.copyTo(dst, true); f.delete()
            it.finalUri = android.net.Uri.fromFile(dst).toString()
        }
    }

    fun active() = items.count { it.state == "running" }
    fun summary(): String {
        val r = items.filter { it.state == "running" }
        if (r.isEmpty()) return ""
        val tot = r.sumOf { maxOf(it.total, 0L) }; val d = r.sumOf { it.downloaded() }
        return "${r.size} تحميل · " + (if (tot > 0) "${d * 100 / tot}%" else fmt(d))
    }
    fun fmt(b: Long): String = when {
        b >= 1L shl 30 -> String.format("%.2f GB", b / 1073741824.0)
        b >= 1L shl 20 -> String.format("%.1f MB", b / 1048576.0)
        b >= 1024 -> "${b / 1024} KB"
        else -> "$b B"
    }
}

class DownloadService : Service() {
    private var running = false
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("dl", "التحميلات", NotificationManager.IMPORTANCE_LOW))
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "dl") else Notification.Builder(this)
        val n = b.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Kero Browser").setContentText("التحميل شغال").setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(7, n)
        if (!running) {
            running = true
            Thread {
                while (Downloads.active() > 0) {
                    try { Thread.sleep(1000) } catch (e: Exception) { }
                    val nn = b.setContentText(Downloads.summary()).build()
                    nm.notify(7, nn)
                }
                stopForeground(true); stopSelf(); running = false
            }.start()
        }
        return START_NOT_STICKY
    }
}
