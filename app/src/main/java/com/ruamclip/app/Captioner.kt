package com.ruamclip.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** ให้ Gemini (คีย์ฟรี) ดู 3 เฟรมจากคลิป แล้วเขียนแคปชั่น + แฮชแทก */
object Captioner {
    data class Result(val caption: String, val hashtags: List<String>)

    suspend fun generate(ctx: Context, video: File, hint: String): Result = withContext(Dispatchers.IO) {
        val key = Prefs.apiKey(ctx).trim()
        if (key.isEmpty()) throw Exception("ยังไม่ได้ใส่ Gemini API key ในหน้าตั้งค่า")
        val model = Prefs.model(ctx).trim()

        val parts = JSONArray().put(JSONObject().put("text", prompt(ctx, hint)))
        extractFrames(video).forEach { b64 ->
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject().put("mime_type", "image/jpeg").put("data", b64)
                )
            )
        }
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json"))

        // ลองใหม่อัตโนมัติเมื่อเซิร์ฟเวอร์ Google ไม่ว่าง (503/500/429) แล้วสลับไปรุ่นเบาถ้ายังไม่ได้
        val models = listOf(model, FALLBACK_MODEL).distinct()
        var text = ""
        var lastCode = 0
        var lastBody = ""
        var lastModel = model
        outer@ for (m in models) {
            for (attempt in 0 until 3) {
                val (code, resp) = call(m, key, body)
                lastCode = code; lastBody = resp; lastModel = m
                if (code in 200..299) { text = resp; break@outer }
                if (code !in RETRY_CODES) break@outer
                kotlinx.coroutines.delay(listOf(2_000L, 5_000L, 10_000L)[attempt])
            }
        }
        if (text.isEmpty()) throw Exception(friendlyError(lastCode, lastBody, lastModel))

        val outParts = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until outParts.length()) {
            val p = outParts.getJSONObject(i)
            if (!p.optBoolean("thought")) sb.append(p.optString("text"))
        }
        parse(ctx, sb.toString())
    }

    private const val FALLBACK_MODEL = "gemini-flash-lite-latest"
    private val RETRY_CODES = setOf(429, 500, 502, 503, 504)

    private fun call(model: String, key: String, body: JSONObject): Pair<Int, String> {
        return try {
            val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("x-goog-api-key", key)
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()
            code to text
        } catch (e: java.io.IOException) {
            503 to "network: ${e.message}" // เน็ตหลุด ให้ลองใหม่เหมือนเซิร์ฟเวอร์ไม่ว่าง
        }
    }

    private fun prompt(ctx: Context, hint: String): String {
        val priceRule = if (Prefs.noPrice(ctx))
            "ห้ามพูดถึงราคา ตัวเลขราคา หรือส่วนลดเป็นตัวเงิน"
        else "พูดถึงโปรหรือราคาได้ถ้าผู้ใช้ให้ข้อมูลมา"
        val n = Prefs.tagCount(ctx)
        return """
            คุณคือนักเขียนแคปชั่นขายของสายนายหน้า (affiliate) บน TikTok และ Shopee Video ภาษาไทย
            ดูภาพ 3 เฟรมจากคลิปสั้นแนวตั้งนี้ แล้วเขียน:
            - caption: แคปชั่นภาษาไทยเป็นกันเอง 1-3 ประโยค ยาวไม่เกิน 150 ตัวอักษร เปิดด้วยประโยคดึงความสนใจ และปิดด้วยการชวนกดตะกร้า
            - hashtags: แฮชแทก $n อัน เกี่ยวกับสินค้าในคลิป ไทยปนอังกฤษได้
            สไตล์คลิป: ${Prefs.tone(ctx)}
            ข้อมูลสินค้าจากผู้ใช้: ${hint.ifBlank { "(ไม่มี ให้ดูจากภาพ)" }}
            กฎ: $priceRule ห้ามอ้างสรรพคุณเกินจริง ห้ามอ้างว่ารักษาโรค ห้ามสัญญาผลลัพธ์ ใช้อีโมจิได้ไม่เกิน 2 ตัว
            ตอบเป็น JSON อย่างเดียว: {"caption": "...", "hashtags": ["#...", "#..."]}
        """.trimIndent()
    }

    private fun parse(ctx: Context, raw: String): Result {
        val s = raw.trim()
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        if (start < 0 || end <= start) throw Exception("AI ตอบกลับมาไม่ถูกรูปแบบ ลองกดเขียนใหม่")
        val o = JSONObject(s.substring(start, end + 1))
        val caption = o.optString("caption").trim()
        val tags = mutableListOf<String>()
        o.optJSONArray("hashtags")?.let { arr ->
            for (i in 0 until arr.length()) tags += normalizeTag(arr.optString(i))
        }
        Prefs.fixedTags(ctx).split(" ", ",", "\n").forEach { tags += normalizeTag(it) }
        return Result(caption, tags.filter { it.length > 1 }.distinct())
    }

    fun normalizeTag(t: String): String {
        val clean = t.trim().replace(" ", "").trimStart('#')
        return if (clean.isEmpty()) "" else "#$clean"
    }

    private fun friendlyError(code: Int, body: String, model: String): String = when {
        code == 429 -> "โควตา Gemini ฟรีเต็มชั่วคราว รอสักพักแล้วกดเขียนใหม่"
        code in 500..504 && body.startsWith("network") -> "เน็ตหลุด ลองกดเขียนใหม่"
        code in 500..504 -> "เซิร์ฟเวอร์ Gemini ไม่ว่าง (ลองแล้วหลายรอบ) รอสักครู่แล้วกดเขียนใหม่"
        code == 404 -> "ไม่พบโมเดล \"$model\" ลองเปลี่ยนชื่อโมเดลในหน้าตั้งค่า"
        code == 400 && body.contains("API key", ignoreCase = true) -> "API key ไม่ถูกต้อง เช็กในหน้าตั้งค่า"
        code == 403 -> "API key ใช้ไม่ได้ (403) เช็กในหน้าตั้งค่า"
        else -> "Gemini ตอบกลับ error $code"
    }

    private fun extractFrames(video: File): List<String> {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(video.absolutePath)
            val durMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            return listOf(0.15, 0.5, 0.85).mapNotNull { f ->
                r.getFrameAtTime((durMs * f * 1000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?.let { toJpegB64(scaleDown(it, 640)) }
            }
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    fun scaleDown(b: Bitmap, max: Int): Bitmap {
        val big = maxOf(b.width, b.height)
        if (big <= max) return b
        val k = max.toFloat() / big
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true)
    }

    private fun toJpegB64(b: Bitmap): String {
        val bos = ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 80, bos)
        return Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
    }
}
