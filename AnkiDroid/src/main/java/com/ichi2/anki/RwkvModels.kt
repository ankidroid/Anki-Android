// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import android.content.Context
import android.net.Uri
import anki.deck_config.DeckConfigsForUpdate
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Only the preset is synced. Model bytes stay outside the collection and device backups. */
internal object RwkvModels {
    enum class Model(
        val fileName: String,
        val sha256: String,
    ) {
        CURVE("sm195th.bin", "7e832af0b20c6bc18cccd99076f401af4d46c09b0300eb34fb2878a1d1fe56bf"),
        INSTANT("sm205sio.bin", "0980d80fc5df4b29c60fe03c15bca6b99f0f234b89b2c399cff679313e1dfd0a"),
    }

    private const val MODEL_BYTES = 1_354_625

    fun directory(context: Context): File = File(context.noBackupFilesDir, "rwkv")

    // Both upstream files have the same name and length. Never trust a provider's
    // file name, MIME type or declared size, or read an unbounded stream.
    internal fun identify(
        input: InputStream,
        copyTo: OutputStream? = null,
    ): Model? {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var remaining = MODEL_BYTES
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(remaining, buffer.size))
            if (count <= 0) return null
            hash.update(buffer, 0, count)
            copyTo?.write(buffer, 0, count)
            remaining -= count
        }
        if (input.read() != -1) return null
        val digest = hash.digest().joinToString("") { "%02x".format(it) }
        return Model.entries.find { it.sha256 == digest }
    }

    fun installed(context: Context): Set<Model> =
        Model.entries.filterTo(mutableSetOf()) { model ->
            val file = File(directory(context), model.fileName)
            try {
                file.isFile && file.inputStream().use { identify(it) } == model
            } catch (_: IOException) {
                false
            }
        }

    fun required(presets: DeckConfigsForUpdate): Set<Model> =
        buildSet {
            if (!presets.fsrs) return@buildSet
            for (preset in presets.allConfigList) {
                val data = preset.config.config.other
                if (preset.useCount == 0 || data.isEmpty) continue
                val options =
                    try {
                        JSONObject(data.toStringUtf8()).optJSONObject("jschoreels.rwkv")
                    } catch (_: JSONException) {
                        null
                    } ?: continue
                if (options.optBoolean("rwkv_review_enabled")) add(Model.CURVE)
                if (options.optBoolean("rwkv_review_instant_order_enabled")) add(Model.INSTANT)
            }
        }

    fun importModel(
        context: Context,
        uri: Uri,
    ): Model? {
        if (uri.scheme != "content") return null
        return try {
            context.contentResolver.openInputStream(uri)?.use { install(it, directory(context)) }
        } catch (_: SecurityException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    internal fun install(
        input: InputStream,
        directory: File,
    ): Model? {
        directory.mkdirs()
        val temp = File.createTempFile("import-", ".tmp", directory)
        try {
            val model = temp.outputStream().use { identify(input, it) } ?: return null
            return model.takeIf { temp.renameTo(File(directory, it.fileName)) }
        } finally {
            temp.delete()
        }
    }
}
