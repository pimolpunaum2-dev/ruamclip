package com.ruamclip.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

object Share {
    const val TIKTOK_TH = "com.ss.android.ugc.trill"
    const val TIKTOK = "com.zhiliaoapp.musically"
    const val SHOPEE_TH = "com.shopee.th"

    fun fullText(j: Job) = (j.caption + "\n\n" + j.hashtags.joinToString(" ")).trim()

    fun copy(ctx: Context, j: Job, toast: Boolean = true) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("caption", fullText(j)))
        if (toast) Toast.makeText(ctx, "คัดลอกแคปชั่นแล้ว", Toast.LENGTH_SHORT).show()
    }

    /** แชร์คลิปไปแอปที่ระบุ (คัดลอกแคปชั่นให้ด้วย จะได้วางในแอปปลายทางได้เลย) */
    fun share(ctx: Context, j: Job, packages: List<String> = emptyList()) {
        val path = j.output ?: return
        copy(ctx, j, toast = false)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(path))
        val base = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, fullText(j))
            clipData = ClipData.newRawUri("clip", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        for (p in packages) {
            try {
                ctx.startActivity(Intent(base).setPackage(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                Toast.makeText(ctx, "คัดลอกแคปชั่นแล้ว กดวางในแอปได้เลย", Toast.LENGTH_LONG).show()
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        if (packages.isNotEmpty()) Toast.makeText(ctx, "ไม่พบแอป เลือกแอปเองได้เลย", Toast.LENGTH_SHORT).show()
        ctx.startActivity(
            Intent.createChooser(base, "แชร์คลิป").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** บันทึกลงแกลเลอรี (โฟลเดอร์ Movies/RuamClip) เฉพาะตอนกดเอง ไม่ให้แกลเลอรีรก */
    fun saveToGallery(ctx: Context, j: Job): Boolean {
        val src = File(j.output ?: return false)
        if (!src.exists()) return false
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "ruamclip_${j.id.take(8)}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RuamClip")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
        values.clear()
        values.put(MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return true
    }
}

/** ภาพตัวอย่างจากวิดีโอ (ไฟล์ในแอป หรือ content:// จากแกลเลอรี) */
object Thumbs {
    private val cache = LruCache<String, Bitmap>(80)

    fun load(ctx: Context, src: String): Bitmap? {
        cache.get(src)?.let { return it }
        val r = MediaMetadataRetriever()
        return try {
            if (src.startsWith("content:")) r.setDataSource(ctx, Uri.parse(src)) else r.setDataSource(src)
            val b = r.getFrameAtTime(500_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?.let { Captioner.scaleDown(it, 360) }
            if (b != null) cache.put(src, b)
            b
        } catch (_: Exception) {
            null
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }

    fun durationSec(ctx: Context, src: String): Int {
        val r = MediaMetadataRetriever()
        return try {
            if (src.startsWith("content:")) r.setDataSource(ctx, Uri.parse(src)) else r.setDataSource(src)
            ((r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000).toInt()
        } catch (_: Exception) {
            0
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }
}
