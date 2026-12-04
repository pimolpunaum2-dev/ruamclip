package com.ruamclip.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.util.UnstableApi
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.io.File

/** งานเบื้องหลัง: รวมคลิปทีละคลิปตามคิว แล้วให้ AI เขียนแคปชั่น ทำต่อแม้ปิดแอป */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
class MergeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Repo.init(ctx)
        Notif.ensureChannels(ctx)
        Repo.resetInterrupted()

        var done = 0
        var failed = 0
        while (true) {
            val job = Repo.nextQueued() ?: break
            val left = Repo.jobs.value.count { it.status in Status.ACTIVE }
            try {
                setForeground(info("กำลังรวม ${job.title} · เหลือ $left คลิป"))
            } catch (_: Exception) {
                // บางเครื่องไม่ยอมให้เริ่ม foreground ตอนแอปอยู่เบื้องหลัง ก็ทำต่อแบบธรรมดา
            }
            try {
                Repo.update(job.id) { it.copy(status = Status.MERGING, progress = 0f, error = null) }
                val out = File(Repo.outDir(), "${job.id}.mp4")
                val trimMs = if (Prefs.trimSilence(ctx)) Prefs.silenceMs(ctx).toLong() else 0L
                Merger.merge(ctx, job.scenes, out, trimMs) { p -> Repo.update(job.id) { it.copy(progress = p) } }
                Repo.update(job.id) { it.copy(status = Status.CAPTIONING, output = out.absolutePath, progress = 1f) }
                job.scenes.forEach { File(it).delete() } // ลบไฟล์ซีนต้นฉบับที่ก๊อปมา ประหยัดพื้นที่

                val capError = try {
                    val r = Captioner.generate(ctx, out, job.hint)
                    Repo.update(job.id) { it.copy(caption = r.caption, hashtags = r.hashtags) }
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e.message ?: "เขียนแคปชั่นไม่สำเร็จ"
                }
                Repo.update(job.id) { it.copy(status = Status.DONE, error = capError) }
                done++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Repo.update(job.id) { it.copy(status = Status.FAILED, error = e.message ?: "รวมคลิปไม่สำเร็จ") }
                failed++
            }
        }
        if (done + failed > 0) Notif.finished(ctx, done, failed)
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info("กำลังรวมคลิป")

    private fun info(text: String) = ForegroundInfo(
        Notif.PROGRESS_ID,
        Notif.progress(applicationContext, text),
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )

    companion object {
        fun enqueue(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<MergeWorker>().build()
            WorkManager.getInstance(ctx)
                .enqueueUniqueWork("merge", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
    }
}

object Notif {
    private const val CH_PROGRESS = "progress"
    private const val CH_DONE = "done"
    const val PROGRESS_ID = 1
    const val FB_ID = 3
    private const val MSG_ID = 4
    private const val DONE_ID = 2

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_PROGRESS, "กำลังรวมคลิป", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_DONE, "รวมคลิปเสร็จ", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(ctx: Context, text: String): Notification =
        NotificationCompat.Builder(ctx, CH_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("รวมคลิป")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setContentIntent(openApp(ctx))
            .build()

    fun message(ctx: Context, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val n = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(MSG_ID, n)
        } catch (_: SecurityException) {
        }
    }

    fun finished(ctx: Context, done: Int, failed: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val text = if (failed == 0) "พร้อมโพสต์ $done คลิป มีแคปชั่นแล้ว"
        else "เสร็จ $done คลิป · ไม่สำเร็จ $failed คลิป"
        val n = NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("รวมคลิปเสร็จแล้ว")
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx))
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(DONE_ID, n)
        } catch (_: SecurityException) {
        }
    }
}
