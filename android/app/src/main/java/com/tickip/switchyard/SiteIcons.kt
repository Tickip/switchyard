package com.tickip.switchyard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.roundToInt

/** Local decorative images only. No URL fetching, URI persistence, WebView bridge or export. */
internal object SiteIcons {
    private val filePattern = Regex("""[0-9a-f]{64}-[0-9a-f]{64}\.png""")
    private fun folder(context: Context) = File(context.noBackupFilesDir, "site-icons")
    private fun file(context: Context, id: String, ref: String?) =
        SiteIconChoice.fileName(id, ref)?.let { File(folder(context), it) }

    // One worker and no queue. If an uncooperative provider blocks forever,
    // never accumulate threads or retain another inaccessible image request.
    private fun singleWorker(name: String) = ThreadPoolExecutor(
        0, 1, 15L, TimeUnit.SECONDS, SynchronousQueue<Runnable>(),
        { task -> Thread(task, name).apply { isDaemon = true } }
    )
    private val reader = singleWorker("site-icon")
    private val descriptorCloser = singleWorker("site-icon-close")
    private val signalCanceller = singleWorker("site-icon-cancel")
    private val main = Handler(Looper.getMainLooper())

    private fun readBounded(input: InputStream, limit: Int, allowed: () -> Boolean = { true }): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (allowed()) {
            val n = input.read(buffer)
            if (!allowed()) return null
            if (n < 0) return out.toByteArray()
            if (n == 0 || out.size() + n > limit || Thread.currentThread().isInterrupted) return null
            out.write(buffer, 0, n)
        }
        return null
    }

    class PickJob internal constructor() {
        private val started = SystemClock.elapsedRealtime()
        private val cancelled = AtomicBoolean(false)
        private val signal = CancellationSignal()
        private val descriptor = AtomicReference<ParcelFileDescriptor?>()

        internal fun active(): Boolean = SiteIconChoice.readAllowed(started, SystemClock.elapsedRealtime(), cancelled.get())

        /** Setting cancelled never blocks the UI. Close and provider cancellation are best effort,
         * independent, bounded tasks because a remote provider can block those calls too. */
        fun cancel() {
            if (!cancelled.compareAndSet(false, true)) return
            try {
                SiteIcons.descriptorCloser.execute { runCatching { descriptor.getAndSet(null)?.close() } }
            } catch (_: RejectedExecutionException) { }
            try {
                SiteIcons.signalCanceller.execute { runCatching { signal.cancel() } }
            } catch (_: RejectedExecutionException) { }
        }

        internal fun read(context: Context, uri: Uri): ByteArray? {
            if (!active()) return null
            return try {
                val file = context.contentResolver.openFileDescriptor(uri, "r", signal) ?: return null
                descriptor.set(file)
                try {
                    if (!active()) return null
                    val bytes = ParcelFileDescriptor.AutoCloseInputStream(file).use {
                        SiteIcons.readBounded(it, SiteIconChoice.MAX_INPUT, ::active)
                    } ?: return null
                    if (!active()) return null
                    SiteIcons.sanitize(bytes)?.takeIf { active() }
                } finally {
                    // Also closes if no stream was constructed, e.g. a late provider reply after cancellation.
                    if (descriptor.compareAndSet(file, null)) runCatching { file.close() }
                }
            } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        }
    }

    /** Only one explicitly selected content URI; return null if the provider or slot cannot be used. */
    fun startPick(context: Context, uri: Uri, completed: (PickJob, ByteArray?) -> Unit): PickJob? {
        val authority = uri.authority
        if (uri.scheme != "content" || authority.isNullOrBlank() || authority.startsWith(context.packageName)) return null
        val job = PickJob()
        return try {
            reader.execute {
                val bytes = job.read(context.applicationContext, uri)
                main.post { completed(job, bytes?.takeIf { job.active() }) }
            }
            job
        } catch (_: RejectedExecutionException) { null }
    }

    private fun sanitize(bytes: ByteArray): ByteArray? {
        val mime = SiteIconChoice.mime(bytes) ?: return null
        val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(info.mimeType == mime && !info.isAnimated && SiteIconChoice.dimensionsOkay(w, h))
            val scale = minOf(1f, SiteIconChoice.OUTPUT_EDGE.toFloat() / max(w, h))
            decoder.setTargetSize(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setOnPartialImageListener { false }
        }
        val edge = SiteIconChoice.OUTPUT_EDGE
        val square = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        try {
            val scale = edge.toFloat() / minOf(decoded.width, decoded.height)
            val w = decoded.width * scale
            val h = decoded.height * scale
            Canvas(square).drawBitmap(decoded, null, RectF((edge-w)/2, (edge-h)/2, (edge+w)/2, (edge+h)/2),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            val out = ByteArrayOutputStream()
            if (!square.compress(Bitmap.CompressFormat.PNG, 100, out)) return null
            return out.toByteArray().takeIf { it.size <= SiteIconChoice.MAX_OUTPUT }
        } finally {
            decoded.recycle()
            square.recycle()
        }
    }

    /** Only a bounded, already flattened PNG with the exact output dimensions may enter the private store. */
    fun bitmap(bytes: ByteArray?): Bitmap? = try {
        if (bytes == null || bytes.size > SiteIconChoice.MAX_OUTPUT || SiteIconChoice.mime(bytes) != "image/png") null
        else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth != SiteIconChoice.OUTPUT_EDGE || bounds.outHeight != SiteIconChoice.OUTPUT_EDGE) null
            else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** Save before committing the site list. The content hash is bound to this entry's ID, never a path from an import. */
    fun store(context: Context, id: String, bytes: ByteArray): String? {
        val checked = bitmap(bytes) ?: return null
        checked.recycle()
        val ref = SiteIconChoice.sha256(bytes)
        val path = file(context, id, ref) ?: return null
        return try {
            if (!path.parentFile!!.isDirectory && !path.parentFile!!.mkdirs()) return null
            val atomic = AtomicFile(path)
            val out = atomic.startWrite()
            try {
                out.write(bytes)
                atomic.finishWrite(out)
            } catch (e: Exception) {
                atomic.failWrite(out)
                return null
            }
            ref.takeIf { load(context, id, it)?.let { saved -> saved.recycle(); true } == true }
        } catch (_: Exception) { null }
    }

    private fun load(context: Context, id: String, ref: String?): Bitmap? {
        return try {
            val path = file(context, id, ref) ?: return null
            val bytes = AtomicFile(path).openRead().use { readBounded(it, SiteIconChoice.MAX_OUTPUT) } ?: return null
            if (SiteIconChoice.sha256(bytes) != ref) null else bitmap(bytes)
        } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
    }

    /** Remove only known decorative files no longer referenced by a saved entry. */
    fun keepOnly(context: Context, keep: Set<String>) {
        try {
            folder(context).listFiles()?.forEach {
                val base = it.name.removeSuffix(".new").removeSuffix(".bak")
                if (filePattern.matches(base) && base !in keep && it.isFile) it.delete()
            }
        } catch (_: Exception) { /* Best effort; retry on next startup. */ }
    }

    /** Shared list/launcher/preview renderer. The picture is decorative; lettering always works without it. */
    fun picture(context: Context, site: Site, requestedSize: Int, adaptive: Boolean = false,
                picked: ByteArray? = null, keepImage: Boolean = true): Bitmap {
        val size = requestedSize.coerceIn(24, 512)
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(site.argb)
        val photo = if (picked != null) bitmap(picked) else if (keepImage) load(context, site.id, site.iconImage) else null
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (photo != null) {
            val margin = if (adaptive) size / 6f else 0f
            canvas.drawBitmap(photo, null, RectF(margin, margin, size-margin, size-margin), paint)
            photo.recycle()
        } else {
            paint.color = Color.WHITE
            paint.textSize = size * 0.4f
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(site.letter, size / 2f, size / 2f - (paint.ascent() + paint.descent()) / 2, paint)
        }
        return result
    }
}
