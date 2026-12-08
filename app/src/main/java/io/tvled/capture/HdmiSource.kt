package io.tvled.capture

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri

/**
 * The active input on a Yandex TV, read in-process from the firmware's own source-info provider
 * (`content://com.yandex.tv.source_info`, the "Эфир" app). The provider is guarded by
 * `yandex.tv.permission.ACCESS_TV_SOURCE`, which our app holds (a `normal` permission, granted at
 * install). Faster and steadier than parsing `dumpsys tv_input`, and it needs no ADB shell.
 *
 * `getActiveSessionSourceInput` returns the current source's `source_input_id` and
 * `source_input_type` (1007 = HDMI); `input/hdmi` lists the ports, to turn the id into a name.
 *
 * On a TV without this provider (not a Yandex TV, or a build without "Эфир") the call returns null
 * and the caller falls back to [HdmiDetector].
 */
object HdmiSource {
    private val authority = "content://com.yandex.tv.source_info".toUri()
    private val hdmiList = Uri.withAppendedPath(authority, "input/hdmi")
    private const val TYPE_HDMI = 1007

    /** "HDMI 2" on an HDMI input, "" on any other source, or null when the provider isn't there. */
    fun activeHdmi(context: Context): String? {
        val bundle = runCatching {
            context.contentResolver.call(authority, "getActiveSessionSourceInput", null, null)
        }.getOrNull() ?: return null
        val type = bundle.getInt("source_input_type", -1)
        val id = bundle.getString("source_input_id")
        if (type != TYPE_HDMI || id.isNullOrEmpty()) return ""
        return portName(context, id) ?: "HDMI"
    }

    /** The port's name ("HDMI 2") for an input id, from the `input/hdmi` list; null if not found. */
    private fun portName(context: Context, inputId: String): String? = runCatching {
        context.contentResolver.query(hdmiList, null, null, null, null)?.use { c ->
            val idCol = c.getColumnIndex("hdmi_input_id")
            val nameCol = c.getColumnIndex("hdmi_port_name")
            if (idCol < 0 || nameCol < 0) return@use null
            while (c.moveToNext()) {
                if (c.getString(idCol) == inputId) return@use c.getString(nameCol)
            }
            null
        }
    }.getOrNull()
}
