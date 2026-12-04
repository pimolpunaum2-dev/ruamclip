package com.ruamclip.app

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** โพสต์ Reels ขึ้นเพจ Facebook ผ่าน Graph API (ฟรี ใช้แอปนักพัฒนาของผู้ใช้เอง) */
object Facebook {
    const val VER = "v25.0"
    private const val GRAPH = "https://graph.facebook.com/$VER"

    data class Page(val id: String, val name: String, val token: String)

    fun pages(ctx: Context): List<Page> = try {
        val arr = JSONArray(Prefs.fbPages(ctx))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Page(o.getString("id"), o.getString("name"), o.getString("token"))
        }
    } catch (_: Exception) {
        emptyList()
    }

    /** แปลง token ผู้ใช้เป็นแบบอายุยาว แล้วดึงรายชื่อเพจ + token ของแต่ละเพจ */
    suspend fun loadPages(ctx: Context, userToken: String): List<Page> = withContext(Dispatchers.IO) {
        var token = userToken.trim()
        if (token.isEmpty()) throw Exception("ยังไม่ได้วาง User Access Token")
        val appId = Prefs.fbAppId(ctx).trim()
        val secret = Prefs.fbAppSecret(ctx).trim()
        if (appId.isNotEmpty() && secret.isNotEmpty()) {
            val r = get(
                "$GRAPH/oauth/access_token?grant_type=fb_exchange_token" +
                    "&client_id=${enc(appId)}&client_secret=${enc(secret)}&fb_exchange_token=${enc(token)}"
            )
            token = JSONObject(r).getString("access_token")
        }
        val list = ArrayList<Page>()
        var url: String? = "$GRAPH/me/accounts?fields=id,name,access_token&limit=100&access_token=${enc(token)}"
        while (url != null) {
            val o = JSONObject(get(url))
            val data = o.optJSONArray("data") ?: JSONArray()
            for (i in 0 until data.length()) {
                val p = data.getJSONObject(i)
                list += Page(p.getString("id"), p.optString("name"), p.getString("access_token"))
            }
            url = o.optJSONObject("paging")?.optString("next")?.takeIf { it.isNotBlank() }
        }
        if (list.isEmpty()) throw Exception("ไม่พบเพจ เช็กว่าตอนสร้าง token ได้ติ๊กสิทธิ์ pages_show_list และเลือกเพจครบ")
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("token", it.token)) }
        Prefs.set(ctx, "fbPages", arr.toString())
        list
    }

    /** อัปคลิปเป็น Reels 3 ขั้น: start → upload → finish */
    suspend fun postReel(page: Page, file: File, description: String): String = withContext(Dispatchers.IO) {
        val start = JSONObject(
            postForm("$GRAPH/${page.id}/video_reels", mapOf("upload_phase" to "start", "access_token" to page.token))
        )
        val videoId = start.getString("video_id")
        val uploadUrl = start.optString("upload_url")
            .ifBlank { "https://rupload.facebook.com/video-upload/$VER/$videoId" }

        val conn = URL(uploadUrl).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization", "OAuth ${page.token}")
        conn.setRequestProperty("offset", "0")
        conn.setRequestProperty("file_size", file.length().toString())
        conn.setFixedLengthStreamingMode(file.length())
        conn.connectTimeout = 30_000
        conn.readTimeout = 300_000
        conn.doOutput = true
        conn.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw Exception("อัปไฟล์ไม่สำเร็จ: ${fbError(text)}")

        val fin = JSONObject(
            postForm(
                "$GRAPH/${page.id}/video_reels",
                mapOf(
                    "access_token" to page.token,
                    "video_id" to videoId,
                    "upload_phase" to "finish",
                    "video_state" to "PUBLISHED",
                    "description" to description,
                )
            )
        )
        if (!fin.optBoolean("success", false)) throw Exception("Facebook ไม่ยืนยันการโพสต์")
        videoId
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 60_000
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw Exception(fbError(text))
        return text
    }

    private fun postForm(url: String, params: Map<String, String>): String {
        val body = params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }.toByteArray()
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        conn.connectTimeout = 30_000
        conn.readTimeout = 120_000
        conn.doOutput = true
        conn.outputStream.use { it.write(body) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) throw Exception(fbError(text))
        return text
    }

    private fun fbError(text: String): String = try {
        val e = JSONObject(text).getJSONObject("error")
        val msg = e.optString("message")
        when (e.optInt("code")) {
            190 -> "token หมดอายุหรือใช้ไม่ได้ ไปหน้าตั้งค่าแล้วโหลดเพจใหม่"
            200, 10 -> "ไม่มีสิทธิ์โพสต์ (เช็กสิทธิ์ pages_manage_posts): $msg"
            else -> msg
        }
    } catch (_: Exception) {
        text.take(200).ifBlank { "เชื่อมต่อ Facebook ไม่ได้" }
    }
}

/** งานเบื้องหลัง: โพสต์คลิปเดียวไปหลายเพจ ทีละเพจ */
class FbWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Repo.init(ctx)
        Notif.ensureChannels(ctx)
        val jobId = inputData.getString("job") ?: return Result.success()
        val pageIds = inputData.getStringArray("pages")?.toList() ?: return Result.success()
        val pages = Facebook.pages(ctx).filter { it.id in pageIds }
        var ok = 0
        var fail = 0
        for (p in pages) {
            val job = Repo.get(jobId) ?: break
            val file = File(job.output ?: break)
            try {
                setForeground(info("กำลังโพสต์ Reels ไป ${p.name}"))
            } catch (_: Exception) {
            }
            Repo.update(jobId) { it.copy(fbPosts = it.fbPosts + (p.id to "กำลังอัป…")) }
            try {
                Facebook.postReel(p, file, Share.fbText(job))
                Repo.update(jobId) { it.copy(fbPosts = it.fbPosts + (p.id to "✓ โพสต์แล้ว")) }
                ok++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Repo.update(jobId) { it.copy(fbPosts = it.fbPosts + (p.id to "✗ ${e.message}")) }
                fail++
            }
        }
        Notif.message(
            ctx, "โพสต์ Facebook Reels เสร็จ",
            if (fail == 0) "โพสต์แล้ว $ok เพจ" else "สำเร็จ $ok เพจ · ไม่สำเร็จ $fail เพจ"
        )
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info("กำลังโพสต์ Facebook Reels")

    private fun info(text: String) = ForegroundInfo(
        Notif.FB_ID, Notif.progress(applicationContext, text), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
    )

    companion object {
        fun enqueue(ctx: Context, jobId: String, pageIds: List<String>) {
            val req = OneTimeWorkRequestBuilder<FbWorker>()
                .setInputData(Data.Builder().putString("job", jobId).putStringArray("pages", pageIds.toTypedArray()).build())
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("fb", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}
