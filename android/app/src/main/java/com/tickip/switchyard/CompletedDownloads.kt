package com.tickip.switchyard

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.text.format.Formatter
import android.widget.Toast

/** An exact, published MediaStore row; never constructed from a page/incoming intent. */
data class CompletedFile internal constructor(
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val modified: Long,
)

/** Session-only history. The actual files remain in Android Downloads. Main thread except read(). */
internal object CompletedDownloads {
    private const val MAX_RECENT = 20
    private val recent = ArrayDeque<CompletedFile>()

    fun remember(file: CompletedFile) {
        recent.removeAll { it.uri == file.uri }
        recent.addFirst(file)
        while (recent.size > MAX_RECENT) recent.removeLast()
    }

    fun read(resolver: ContentResolver, uri: Uri, expectedBytes: Long): CompletedFile? = try {
        // Only the exact row returned from our own insert is ever passed here.
        val parts = uri.pathSegments
        if (uri.scheme != "content" || uri.authority != MediaStore.AUTHORITY || parts.size != 3 ||
            parts[1] != "downloads" || ContentUris.parseId(uri) < 0) null
        else resolver.query(uri, arrayOf(
            MediaStore.Downloads.DISPLAY_NAME, MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.SIZE, MediaStore.Downloads.DATE_MODIFIED, MediaStore.Downloads.IS_PENDING,
        ), null, null, null)?.use { row ->
            if (!row.moveToFirst() || row.isNull(0) || row.isNull(1) || row.isNull(2) ||
                row.isNull(3) || row.isNull(4) || row.getInt(4) != 0) null
            else {
                val name = row.getString(0)
                val mime = row.getString(1)
                val size = row.getLong(2)
                val modified = row.getLong(3)
                if (name.isBlank() || name.length > 512 || !DownloadRules.safeCompletedMime(mime) ||
                    size != expectedBytes || size < 0 || modified < 0 || row.moveToNext()) null
                else CompletedFile(uri, name, mime, size, modified)
            }
        }
    } catch (_: Exception) { null }

    fun snapshot(): List<CompletedFile> = recent.toList()

    fun available(activity: Activity, file: CompletedFile): Boolean =
        file in recent && read(activity.contentResolver, file.uri, file.size) == file

    fun unavailable(activity: Activity) {
        Toast.makeText(activity, R.string.download_file_unavailable, Toast.LENGTH_LONG).show()
    }

    /** Sole URI-grant path for file options and the already-confirmed context picture action. */
    fun launch(activity: Activity, file: CompletedFile, share: Boolean) {
        if (activity.isFinishing || activity.isDestroyed || !available(activity, file) ||
            (!share && !DownloadRules.mayOpenCompleted(file.name, file.mime))) {
            unavailable(activity)
            return
        }
        try {
            val intent = if (share) Intent(Intent.ACTION_SEND).setType(file.mime)
                .putExtra(Intent.EXTRA_STREAM, file.uri)
            else Intent(Intent.ACTION_VIEW).setDataAndType(file.uri, file.mime)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newUri(activity.contentResolver, activity.getString(R.string.download_file_options), file.uri)
            activity.startActivity(Intent.createChooser(intent, activity.getString(
                if (share) R.string.download_file_share else R.string.download_file_open)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, R.string.download_file_no_app, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            unavailable(activity)
        }
    }
}

/** Exact native dialog owner, dismissed by its Activity on pause, destruction or chrome rebuild. */
internal class CompletedDownloadDialogs(private val activity: Activity) {
    private var dialog: AlertDialog? = null
    val isShowing: Boolean get() = dialog?.isShowing == true

    fun dismiss() {
        val old = dialog
        dialog = null
        old?.dismiss()
    }

    private fun focused(candidate: android.content.DialogInterface): Boolean =
        dialog === candidate && dialog?.isShowing == true &&
            dialog?.window?.decorView?.hasWindowFocus() == true && !activity.isFinishing && !activity.isDestroyed

    private fun show(builder: AlertDialog.Builder, protectActions: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed) return
        dismiss()
        val box = builder.create()
        box.setOnDismissListener { if (dialog === box) dialog = null }
        dialog = box
        box.show()
        if (protectActions) {
            for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL)) {
                val button = box.getButton(which) ?: continue
                button.filterTouchesWhenObscured = true
                button.isEnabled = false
                button.postDelayed({ if (dialog === box && box.isShowing) button.isEnabled = true }, 700)
            }
        }
    }

    fun showRecent() {
        if (activity.isFinishing || activity.isDestroyed) return
        val files = CompletedDownloads.snapshot()
        if (files.isEmpty()) {
            Toast.makeText(activity, R.string.download_recent_empty, Toast.LENGTH_LONG).show()
            return
        }
        val labels = files.map { file ->
            activity.getString(R.string.download_recent_item, activity.displayLabel(file.name),
                Formatter.formatFileSize(activity, file.size))
        }.toTypedArray()
        show(AlertDialog.Builder(activity)
            .setTitle(R.string.download_recent)
            .setItems(labels) { owner, index -> if (focused(owner)) showFile(files[index]) }
            .setNegativeButton(R.string.close, null))
    }

    fun showFile(file: CompletedFile) {
        if (activity.isFinishing || activity.isDestroyed || !CompletedDownloads.available(activity, file)) {
            CompletedDownloads.unavailable(activity)
            return
        }
        val canOpen = DownloadRules.mayOpenCompleted(file.name, file.mime)
        val text = activity.getString(R.string.download_file_details, activity.displayLabel(file.name),
            Formatter.formatFileSize(activity, file.size), file.mime)
        val builder = AlertDialog.Builder(activity)
            .setTitle(R.string.download_file_options)
            .setMessage(if (canOpen) text else text + "\n\n" + activity.getString(R.string.download_file_open_disabled))
            .setNegativeButton(R.string.close, null)
        fun send(owner: android.content.DialogInterface, share: Boolean) {
            if (focused(owner)) CompletedDownloads.launch(activity, file, share)
        }
        if (canOpen) {
            builder.setPositiveButton(R.string.download_file_open) { owner, _ -> send(owner, false) }
            builder.setNeutralButton(R.string.download_file_share) { owner, _ -> send(owner, true) }
        } else builder.setPositiveButton(R.string.download_file_share) { owner, _ -> send(owner, true) }
        show(builder, protectActions = true)
    }
}
