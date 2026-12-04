package com.ruamclip.app

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * ต่อหลายซีนเป็นคลิปเดียวด้วย Media3 Transformer (ตัวตัดต่อของ Google ในเครื่อง ไม่ใช้เน็ต)
 * ทุกซีนถูกปรับเป็น 1080x1920 (9:16) ให้ต่อกันได้ แม้มาจากคนละแอป
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
object Merger {
    suspend fun merge(ctx: Context, scenes: List<String>, out: File, onProgress: (Float) -> Unit) {
        out.delete()
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val videoEffects: List<Effect> = listOf(
                    Presentation.createForWidthAndHeight(1080, 1920, Presentation.LAYOUT_SCALE_TO_FIT)
                )
                val items = scenes.map { path ->
                    EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(File(path))))
                        .setEffects(Effects(listOf(), videoEffects))
                        .build()
                }
                val composition = Composition.Builder(listOf(EditedMediaItemSequence(items)))
                    .experimentalSetForceAudioTrack(true) // กันพังกรณีบางซีนไม่มีเสียง
                    .build()

                val handler = Handler(Looper.getMainLooper())
                var transformer: Transformer? = null
                val poll = object : Runnable {
                    override fun run() {
                        val t = transformer ?: return
                        val holder = ProgressHolder()
                        if (t.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress / 100f)
                        }
                        handler.postDelayed(this, 700)
                    }
                }

                val t = Transformer.Builder(ctx)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            handler.removeCallbacks(poll)
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException,
                        ) {
                            handler.removeCallbacks(poll)
                            if (cont.isActive) cont.resumeWithException(
                                Exception("รวมคลิปไม่สำเร็จ: ${exportException.errorCodeName}", exportException)
                            )
                        }
                    })
                    .build()
                transformer = t
                t.start(composition, out.absolutePath)
                handler.post(poll)

                cont.invokeOnCancellation {
                    handler.post {
                        handler.removeCallbacks(poll)
                        t.cancel()
                    }
                }
            }
        }
    }
}
