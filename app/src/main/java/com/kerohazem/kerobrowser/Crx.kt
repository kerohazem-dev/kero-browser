package com.kerohazem.kerobrowser

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Converts Chrome .crx packages into a zip Gecko can load, and downloads CRX from the Chrome Web Store. */
object Crx {
    private val idRegex = Regex("[a-p]{32}")

    fun extractId(text: String): String? = idRegex.find(text)?.value

    fun download(id: String, out: File) {
        val u = "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=120.0.0.0" +
            "&acceptformat=crx2,crx3&x=id%3D$id%26uc"
        var conn = URL(u).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36")
        conn.connectTimeout = 20000; conn.readTimeout = 60000
        if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
        conn.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        if (out.length() < 100) throw Exception("empty")
    }

    private fun u32(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 255) or ((b[o + 1].toInt() and 255) shl 8) or
            ((b[o + 2].toInt() and 255) shl 16) or ((b[o + 3].toInt() and 255) shl 24)

    /** Strip the CRX header (v2/v3) and return the inner zip bytes. Plain zips pass through. */
    fun zipBytes(data: ByteArray): ByteArray {
        if (data.size > 12 && data[0] == 'C'.code.toByte() && data[1] == 'r'.code.toByte() &&
            data[2] == '2'.code.toByte() && data[3] == '4'.code.toByte()
        ) {
            val ver = u32(data, 4)
            val start = if (ver == 3) 12 + u32(data, 8) else 16 + u32(data, 8) + u32(data, 12)
            return data.copyOfRange(start, data.size)
        }
        return data
    }

    /** If manifest.json sits inside a folder (e.g. a GitHub zip), lift that folder to the root. */
    fun stripRoot(zip: ByteArray): ByteArray {
        var prefix: String? = null
        ZipInputStream(ByteArrayInputStream(zip)).use { zi ->
            var e: ZipEntry? = zi.nextEntry
            val names = ArrayList<String>()
            while (e != null) { names.add(e.name); e = zi.nextEntry }
            if (names.contains("manifest.json")) return zip
            prefix = names.filter { it.endsWith("/manifest.json") }.minByOrNull { it.length }?.removeSuffix("manifest.json")
        }
        val p = prefix ?: return zip
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zo ->
            ZipInputStream(ByteArrayInputStream(zip)).use { zi ->
                var e: ZipEntry? = zi.nextEntry
                while (e != null) {
                    if (!e.isDirectory && e.name.startsWith(p)) { zo.putNextEntry(ZipEntry(e.name.removePrefix(p))); zo.write(zi.readBytes()); zo.closeEntry() }
                    e = zi.nextEntry
                }
            }
        }
        return out.toByteArray()
    }

    /** True when the manifest lacks a gecko id or is an MV3 service-worker-only background. Signed xpis are left untouched. */
    fun needsFix(zip: ByteArray): Boolean {
        ZipInputStream(ByteArrayInputStream(zip)).use { zi ->
            var e: ZipEntry? = zi.nextEntry
            while (e != null) {
                if (e.name == "manifest.json") {
                    var t = String(zi.readBytes(), Charsets.UTF_8); if (t.startsWith("\uFEFF")) t = t.substring(1)
                    val m = JSONObject(t)
                    val hasId = m.optJSONObject("browser_specific_settings")?.optJSONObject("gecko")?.has("id") == true ||
                        m.optJSONObject("applications")?.optJSONObject("gecko")?.has("id") == true
                    val bg = m.optJSONObject("background")
                    val sw = bg != null && bg.has("service_worker") && !bg.has("scripts")
                    return !hasId || sw
                }
                e = zi.nextEntry
            }
        }
        return true
    }

    /** Rewrite manifest so Gecko accepts a Chrome extension (adds an id, MV3 background scripts). */
    fun convert(raw: ByteArray, idHint: String?): ByteArray {
        val zip = zipBytes(raw)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zo ->
            ZipInputStream(ByteArrayInputStream(zip)).use { zi ->
                var e: ZipEntry? = zi.nextEntry
                while (e != null) {
                    val name = e.name
                    if (!e.isDirectory && !name.startsWith("_metadata/")) {
                        val bytes = zi.readBytes()
                        val finalBytes = if (name == "manifest.json") fixManifest(bytes, idHint) else bytes
                        zo.putNextEntry(ZipEntry(name))
                        zo.write(finalBytes)
                        zo.closeEntry()
                    }
                    e = zi.nextEntry
                }
            }
        }
        return out.toByteArray()
    }

    private fun fixManifest(bytes: ByteArray, idHint: String?): ByteArray {
        var text = String(bytes, Charsets.UTF_8)
        if (text.startsWith("\uFEFF")) text = text.substring(1)
        val m = JSONObject(text)
        val bss = m.optJSONObject("browser_specific_settings") ?: JSONObject()
        val gecko = bss.optJSONObject("gecko") ?: JSONObject()
        if (!gecko.has("id")) {
            val id = (idHint ?: ("ext" + Integer.toHexString(text.hashCode()))) + "@kero-browser"
            gecko.put("id", id)
        }
        bss.put("gecko", gecko)
        m.put("browser_specific_settings", bss)
        val bg = m.optJSONObject("background")
        if (bg != null && bg.has("service_worker") && !bg.has("scripts")) {
            bg.put("scripts", JSONArray().put(bg.getString("service_worker")))
        }
        m.remove("update_url")
        return m.toString().toByteArray(Charsets.UTF_8)
    }
}
