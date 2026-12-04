package com.ruamclip.app

import android.app.Application
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Notif.ensureChannels(this)
    }
}

object Status {
    const val QUEUED = "QUEUED"
    const val MERGING = "MERGING"
    const val CAPTIONING = "CAPTIONING"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    val ACTIVE = setOf(QUEUED, MERGING, CAPTIONING)
}

data class Job(
    val id: String,
    val title: String,
    val scenes: List<String>,
    val hint: String,
    val status: String = Status.QUEUED,
    val progress: Float = 0f,
    val output: String? = null,
    val caption: String = "",
    val hashtags: List<String> = emptyList(),
    val posted: Boolean = false,
    val error: String? = null,
    val galleryUri: String? = null,
    val shopeeLink: String = "",
    val fbPosts: Map<String, String> = emptyMap(), // pageId -> สถานะ // ไฟล์ที่บันทึกลงแกลเลอรีแล้ว (กันบันทึกซ้ำ)
    val createdAt: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title)
        .put("scenes", JSONArray(scenes)).put("hint", hint)
        .put("status", status).put("progress", progress.toDouble())
        .put("output", output ?: JSONObject.NULL)
        .put("caption", caption).put("hashtags", JSONArray(hashtags))
        .put("posted", posted).put("error", error ?: JSONObject.NULL)
        .put("galleryUri", galleryUri ?: JSONObject.NULL)
        .put("shopeeLink", shopeeLink)
        .put("fbPosts", JSONObject(fbPosts as Map<*, *>))
        .put("createdAt", createdAt)

    companion object {
        private fun JSONArray.strings() = (0 until length()).map { getString(it) }
        fun fromJson(o: JSONObject) = Job(
            id = o.getString("id"),
            title = o.optString("title"),
            scenes = o.optJSONArray("scenes")?.strings() ?: emptyList(),
            hint = o.optString("hint"),
            status = o.optString("status", Status.QUEUED),
            progress = o.optDouble("progress", 0.0).toFloat(),
            output = if (o.isNull("output")) null else o.optString("output"),
            caption = o.optString("caption"),
            hashtags = o.optJSONArray("hashtags")?.strings() ?: emptyList(),
            posted = o.optBoolean("posted"),
            error = if (o.isNull("error")) null else o.optString("error"),
            galleryUri = if (o.isNull("galleryUri")) null else o.optString("galleryUri"),
            shopeeLink = o.optString("shopeeLink"),
            fbPosts = o.optJSONObject("fbPosts")?.let { m -> m.keys().asSequence().associateWith { m.optString(it) } }
                ?: emptyMap(),
            createdAt = o.optLong("createdAt"),
        )
    }
}

/** เก็บรายการคลิปทั้งหมดเป็นไฟล์ jobs.json ในเครื่อง ใช้ร่วมกันระหว่างหน้าจอกับงานเบื้องหลัง */
object Repo {
    private lateinit var file: File
    lateinit var root: File
        private set
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs
    private var ready = false

    @Synchronized
    fun init(ctx: Context) {
        if (ready) return
        root = ctx.applicationContext.filesDir
        file = File(root, "jobs.json")
        if (file.exists()) {
            try {
                val arr = JSONArray(file.readText())
                _jobs.value = (0 until arr.length()).map { Job.fromJson(arr.getJSONObject(it)) }
            } catch (_: Exception) {
            }
        }
        ready = true
    }

    fun inDir() = File(root, "in").apply { mkdirs() }
    fun outDir() = File(root, "out").apply { mkdirs() }

    private fun save() {
        val arr = JSONArray()
        _jobs.value.forEach { arr.put(it.toJson()) }
        val tmp = File(root, "jobs.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(file)
    }

    fun get(id: String) = _jobs.value.firstOrNull { it.id == id }

    @Synchronized
    fun add(list: List<Job>) {
        _jobs.value = _jobs.value + list
        save()
    }

    @Synchronized
    fun update(id: String, f: (Job) -> Job) {
        _jobs.value = _jobs.value.map { if (it.id == id) f(it) else it }
        save()
    }

    @Synchronized
    fun nextQueued(): Job? = _jobs.value.firstOrNull { it.status == Status.QUEUED }

    /** ถ้าแอปถูกปิดกลางคัน คืนงานที่ค้างกลับเข้าคิว */
    @Synchronized
    fun resetInterrupted() {
        _jobs.value = _jobs.value.map {
            when {
                it.status == Status.MERGING -> it.copy(status = Status.QUEUED, progress = 0f)
                it.status == Status.CAPTIONING && it.output != null && File(it.output).exists() ->
                    it.copy(status = Status.DONE, error = "แคปชั่นค้าง กด \"ให้ AI เขียนใหม่\"")
                it.status == Status.CAPTIONING -> it.copy(status = Status.QUEUED, progress = 0f)
                else -> it
            }
        }
        save()
    }

    @Synchronized
    fun delete(id: String) {
        get(id)?.let { j ->
            j.scenes.forEach { File(it).delete() }
            j.output?.let { File(it).delete() }
        }
        _jobs.value = _jobs.value.filterNot { it.id == id }
        save()
    }

    fun nextNumber() = _jobs.value.size + 1
}

/** ค่าตั้งค่า เก็บใน SharedPreferences */
object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun apiKey(ctx: Context) = sp(ctx).getString("apiKey", "") ?: ""
    fun model(ctx: Context) = (sp(ctx).getString("model", "") ?: "").ifBlank { DEFAULT_MODEL }
    fun tone(ctx: Context) = sp(ctx).getString("tone", TONES[0]) ?: TONES[0]
    fun noPrice(ctx: Context) = sp(ctx).getBoolean("noPrice", true)
    fun fixedTags(ctx: Context) = sp(ctx).getString("fixedTags", "") ?: ""
    fun tagCount(ctx: Context) = sp(ctx).getInt("tagCount", 5)
    fun scenesPerClip(ctx: Context) = sp(ctx).getInt("scenes", 2)
    fun trimSilence(ctx: Context) = sp(ctx).getBoolean("trimSilence", true)
    fun silenceMs(ctx: Context) = sp(ctx).getInt("silenceMs", 500)
    fun fbAppId(ctx: Context) = sp(ctx).getString("fbAppId", "") ?: ""
    fun fbAppSecret(ctx: Context) = sp(ctx).getString("fbAppSecret", "") ?: ""
    fun fbPages(ctx: Context) = sp(ctx).getString("fbPages", "[]") ?: "[]"
    fun fbSelected(ctx: Context) = (sp(ctx).getString("fbSelected", "") ?: "").split(",").filter { it.isNotBlank() }.toSet()

    fun set(ctx: Context, key: String, value: String) = sp(ctx).edit().putString(key, value).apply()
    fun set(ctx: Context, key: String, value: Boolean) = sp(ctx).edit().putBoolean(key, value).apply()
    fun set(ctx: Context, key: String, value: Int) = sp(ctx).edit().putInt(key, value).apply()

    const val DEFAULT_MODEL = "gemini-flash-latest"
    val TONES = listOf("รีวิวใช้เอง", "บอกปัญหา-แก้ปัญหา", "บอกโปร")
}
