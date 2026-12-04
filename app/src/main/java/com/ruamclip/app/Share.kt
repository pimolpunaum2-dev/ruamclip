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
    const val YOUTUBE = "com.google.android.youtube"

    fun fullText(j: Job) = (j.caption + "\n\n" + j.hashtags.joinToString(" ")).trim()

    /** แคปชั่นสำหรับ Facebook / YouTube: มีลิงก์ Shopee ด้วย */
    fun fbText(j: Job): String {
        val link = if (j.shopeeLink.isNotBlank()) "\n\n🛒 พิกัดสินค้า: ${j.shopeeLink.trim()}" else ""
        return (j.caption + link + "\n\n" + j.hashtags.joinToString(" ")).trim()
    }

    fun copy(ctx: Context, j: Job, toast: Boolean = true, withLink: Boolean = false) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("caption", if (withLink) fbText(j) else fullText(j)))
        if (toast) Toast.makeText(ctx, "คัดลอกแคปชั่นแล้ว", Toast.LENGTH_SHORT).show()
    }

    /** แชร์คลิปไปแอปที่ระบุ (คัดลอกแคปชั่นให้ด้วย จะได้วางในแอปปลายทางได้เลย) */
    fun share(ctx: Context, j: Job, packages: List<String> = emptyList(), withLink: Boolean = false) {
        val path = j.output ?: return
        copy(ctx, j, toast = false, withLink = withLink)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(path))
        val base = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, if (withLink) fbText(j) else fullText(j))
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

    /** บันทึกลงแกลเลอรี (โฟลเดอร์ Movies/RuamClip) ตั้งชื่อไฟล์ตามชื่อสินค้า */
    fun saveToGallery(ctx: Context, j: Job): Uri? {
        val src = File(j.output ?: return null)
        if (!src.exists()) return null
        val safe = j.title.replace(Regex("[\\\\/:*?\"<>|\\n]"), " ").trim().take(40).ifBlank { "clip" }
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${safe}_${j.id.take(4)}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/RuamClip")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            null
        }
    }

    fun deleteGallery(ctx: Context, uri: String) {
        try {
            ctx.contentResolver.delete(Uri.parse(uri), null, null)
        } catch (_: Exception) {
        }
    }

    private fun galleryExists(ctx: Context, uri: String): Boolean = try {
        ctx.contentResolver.query(Uri.parse(uri), arrayOf(MediaStore.Video.Media._ID), null, null, null)
            ?.use { it.count > 0 } ?: false
    } catch (_: Exception) {
        false
    }

    /**
     * Shopee ไม่รับคลิปที่แชร์มาจากแอปอื่น จึงทำแบบนี้แทน:
     * บันทึกลงแกลเลอรีชั่วคราว → คัดลอกแคปชั่น → เปิดแอป Shopee ให้เลือกคลิปล่าสุดเอง
     */
    /** บันทึกลงแกลเลอรีครั้งเดียว (ถ้าเคยบันทึกแล้วและยังอยู่ จะไม่บันทึกซ้ำ) */
    fun ensureInGallery(ctx: Context, j: Job): Boolean {
        val cur = Repo.get(j.id)?.galleryUri
        if (cur != null && galleryExists(ctx, cur)) return true
        val uri = saveToGallery(ctx, j)?.toString() ?: return false
        Repo.update(j.id) { it.copy(galleryUri = uri) }
        return true
    }

    /** แชร์ไป TikTok และบันทึกลงแกลเลอรีอัตโนมัติ (ไว้อัปขึ้น Shopee ต่อ) */
    fun toTikTok(ctx: Context, j: Job) {
        if (!ensureInGallery(ctx, j)) Toast.makeText(ctx, "บันทึกลงเครื่องไม่สำเร็จ", Toast.LENGTH_SHORT).show()
        share(ctx, j, listOf(TIKTOK_TH, TIKTOK))
    }

    fun toYouTube(ctx: Context, j: Job) = share(ctx, j, listOf(YOUTUBE), withLink = true)

    fun toShopee(ctx: Context, j: Job) {
        if (!ensureInGallery(ctx, j)) {
            Toast.makeText(ctx, "บันทึกคลิปไม่สำเร็จ", Toast.LENGTH_SHORT).show()
            return
        }
        copy(ctx, j, toast = false)
        val launch = ctx.packageManager.getLaunchIntentForPackage(SHOPEE_TH)
        if (launch == null) {
            Toast.makeText(ctx, "บันทึกคลิปแล้ว แต่ไม่พบแอป Shopee ในเครื่อง", Toast.LENGTH_LONG).show()
            return
        }
        Toast.makeText(
            ctx, "บันทึกคลิปลงแกลเลอรี + คัดลอกแคปชั่นแล้ว\nใน Shopee เลือกคลิปล่าสุดได้เลย", Toast.LENGTH_LONG
        ).show()
        ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** ทำเครื่องหมายโพสต์แล้ว (ไฟล์ในแกลเลอรีไม่ถูกลบ ผู้ใช้ลบเอง) */
    fun setPosted(ctx: Context, j: Job, posted: Boolean) {
        Repo.update(j.id) { it.copy(posted = posted) }
    }
}

/** ภาพตัวอย่างจากวิดีโอ (ไฟล์ในแอป หรือ content:// จากแกลเลอรี) */
object Thumbs {
    private val cache = LruCache<String, Bitmap>(80)

    fun load(ctx: Context, src: String): Bitmap? {
        cache.get(src)?.let { return it }
        val r = MediaMetadataRetriever()
        return try {
            setSource(ctx, r, src)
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

    private fun setSource(ctx: Context, r: MediaMetadataRetriever, src: String) {
        when {
            src.startsWith("content:") -> r.setDataSource(ctx, Uri.parse(src))
            src.startsWith("file:") -> r.setDataSource(Uri.parse(src).path)
            else -> r.setDataSource(src)
        }
    }

    fun durationSec(ctx: Context, src: String): Int {
        val r = MediaMetadataRetriever()
        return try {
            setSource(ctx, r, src)
            ((r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000).toInt()
        } catch (_: Exception) {
            0
        } finally {
            try { r.release() } catch (_: Exception) {}
        }
    }
}
