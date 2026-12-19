package com.seedzero.ai.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

 data class ModelInfo(
    val name: String = "",
    val bytes: Long = 0,
    val imported: Boolean = false,
    val loaded: Boolean = false,
    val engineAvailable: Boolean = LlamaEngine.available,
    val metadataName: String = ""
) {
    val sizeLabel: String get() = ModelManager.formatBytes(bytes)
}

data class ModelImportProgress(val copied: Long, val total: Long)

/** SAF import and rollback-safe storage for one private GGUF model. */
class ModelManager(context: Context, private val engine: LlamaEngine) {
    private val appContext = context.applicationContext
    private val directory = File(appContext.noBackupFilesDir, "llama").apply { mkdirs() }
    private val modelFile = File(directory, "nova-model.gguf")
    private val stagingFile = File(directory, "nova-model.importing")
    private val previousFile = File(directory, "nova-model.previous")
    private val prefs = appContext.getSharedPreferences("nova_model", Context.MODE_PRIVATE)
    private val operationMutex = Mutex()

    init {
        // Recover the original model if the process died between its rename and the staged-file rename.
        if (!modelFile.exists() && previousFile.exists() && previousFile.renameTo(modelFile)) {
            prefs.edit()
                .putString("name", prefs.getString("previous_name", "Previously installed model"))
                .putString("metadata_name", prefs.getString("previous_metadata", ""))
                .remove("previous_name").remove("previous_metadata")
                .putBoolean("pending_validation", false).apply()
        }
        // A partial staging copy is never considered a model after process restart.
        if (stagingFile.exists()) stagingFile.delete()
    }

    fun info(): ModelInfo = ModelInfo(
        name = if (modelFile.isFile) prefs.getString("name", modelFile.name).orEmpty() else "",
        bytes = if (modelFile.isFile) modelFile.length() else 0L,
        imported = modelFile.isFile && modelFile.length() >= 8,
        loaded = engine.isLoaded,
        engineAvailable = LlamaEngine.available,
        metadataName = prefs.getString("metadata_name", "").orEmpty()
    )

    fun modelPath(): String = modelFile.absolutePath

    fun hasModel(): Boolean = modelFile.isFile && modelFile.length() >= 8

    suspend fun import(uri: Uri, onProgress: (ModelImportProgress) -> Unit): ModelInfo {
        val currentJob = coroutineContext[Job]
        operationMutex.lock()
        try {
            require(LlamaEngine.available) { "This APK does not contain the native inference engine." }
            if (previousFile.exists()) {
                throw IllegalStateException("Load or restore the last imported model before replacing it again.")
            }
            engine.unload()
            val displayName = displayName(uri)
            val expectedSize = contentSize(uri)
            require(expectedSize <= MAX_MODEL_BYTES) { "Models larger than 4 GB are not supported." }
            if (expectedSize > 0 && directory.usableSpace < expectedSize + MIN_FREE_BYTES) {
                throw IllegalStateException("There is not enough free storage to copy this model safely.")
            }
            if (stagingFile.exists()) stagingFile.delete()

            var copied = 0L
            var lastReport = 0L
            var previousMoved = false
            var newModelInstalled = false
            var committed = false
            val previousName = if (modelFile.isFile) prefs.getString("name", modelFile.name) else null
            try {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Android could not open the selected model file.")
                input.use { source ->
                    FileOutputStream(stagingFile, false).use { output ->
                        val header = ByteArray(8)
                        var headerRead = 0
                        while (headerRead < header.size) {
                            currentJob?.ensureActive()
                            val count = source.read(header, headerRead, header.size - headerRead)
                            if (count < 0) break
                            if (count == 0) continue
                            headerRead += count
                        }
                        validateHeader(header, headerRead)
                        output.write(header)
                        copied = header.size.toLong()
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE * 16)
                        while (true) {
                            currentJob?.ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            copied += count
                            require(copied <= MAX_MODEL_BYTES) { "Models larger than 4 GB are not supported." }
                            if (directory.usableSpace < count + MIN_FREE_BYTES) {
                                throw IllegalStateException("Storage is nearly full. The previous model was kept unchanged.")
                            }
                            output.write(buffer, 0, count)
                            if (copied - lastReport >= 16L * 1024L * 1024L) {
                                lastReport = copied
                                onProgress(ModelImportProgress(copied, expectedSize))
                            }
                        }
                        output.fd.sync()
                    }
                }
                currentJob?.ensureActive()
                require(copied > headerSize) { "The selected file is not a complete GGUF model." }
                validateFile(stagingFile)
                currentJob?.ensureActive()

                if (modelFile.exists()) {
                    prefs.edit()
                        .putString("previous_name", previousName)
                        .putString("previous_metadata", prefs.getString("metadata_name", ""))
                        .apply()
                    if (!modelFile.renameTo(previousFile)) {
                        throw IllegalStateException("Could not safely preserve the previous model. Nothing was replaced.")
                    }
                    previousMoved = true
                }
                currentJob?.ensureActive()
                if (!stagingFile.renameTo(modelFile)) {
                    throw IllegalStateException("Could not finish installing the copied model.")
                }
                newModelInstalled = true
                prefs.edit().putString("name", displayName).remove("metadata_name").putBoolean("pending_validation", true).apply()
                committed = true
                return info()
            } catch (error: Exception) {
                stagingFile.delete()
                if (!committed) {
                    if (newModelInstalled) modelFile.delete()
                    if (previousMoved && previousFile.exists() && !modelFile.exists() && previousFile.renameTo(modelFile)) {
                        prefs.edit()
                            .putString("name", previousName ?: modelFile.name)
                            .putString("metadata_name", prefs.getString("previous_metadata", ""))
                            .remove("previous_name").remove("previous_metadata")
                            .putBoolean("pending_validation", false).apply()
                    } else if (!previousMoved && newModelInstalled) {
                        prefs.edit().remove("name").remove("previous_name").putBoolean("pending_validation", false).apply()
                    }
                }
                throw error
            }
        } finally {
            operationMutex.unlock()
        }
    }

    suspend fun load(): ModelLoadResult {
        operationMutex.lock()
        try {
            if (!hasModel()) return ModelLoadResult(false, 0, "Import a GGUF model first.")
            if (engine.isLoaded) return ModelLoadResult(true, 0, null)

            val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val memory = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memory)
            val estimatedBytes = modelFile.length() * 5L / 4L + MIN_RUNTIME_RAM_BYTES
            if (memory.lowMemory || memory.availMem < estimatedBytes) {
                val detail = "Android reports ${formatBytes(memory.availMem)} available RAM; a conservative estimate for this model and runtime is ${formatBytes(estimatedBytes)}. Close other apps, use a smaller model, or choose Battery saver and retry."
                return restorePreviousOrReturn(ModelLoadResult(false, 0, detail))
            }

            val result = engine.load(modelFile.absolutePath)
            if (result.loaded) {
                if (previousFile.exists()) previousFile.delete()
                val metadata = engine.modelMetadataName.take(160)
                prefs.edit()
                    .putString("metadata_name", metadata)
                    .remove("previous_name").remove("previous_metadata")
                    .putBoolean("pending_validation", false).apply()
                return result
            }
            return restorePreviousOrReturn(result)
        } finally {
            operationMutex.unlock()
        }
    }

    private suspend fun restorePreviousOrReturn(original: ModelLoadResult): ModelLoadResult {
        if (!previousFile.exists()) return original
        modelFile.delete()
        if (!previousFile.renameTo(modelFile)) {
            return original.copy(error = (original.error ?: "Model validation failed.") + " The previous model could not be restored automatically.")
        }
        val previousName = prefs.getString("previous_name", "Previously installed model")
        val previousMetadata = prefs.getString("previous_metadata", "").orEmpty()
        prefs.edit()
            .putString("name", previousName)
            .putString("metadata_name", previousMetadata)
            .remove("previous_name").remove("previous_metadata")
            .putBoolean("pending_validation", false).apply()
        val restored = engine.load(modelFile.absolutePath)
        if (restored.loaded && engine.modelMetadataName.isNotBlank()) {
            prefs.edit().putString("metadata_name", engine.modelMetadataName.take(160)).apply()
        }
        val detail = if (restored.loaded) " The previous working model was restored." else " The previous model file was restored; free memory and tap Load again."
        return ModelLoadResult(restored.loaded, original.durationMs + restored.durationMs, (original.error ?: "Model validation failed.") + detail)
    }

    suspend fun unload(): String {
        operationMutex.lock()
        try {
            engine.unload()
            return if (hasModel()) "Model unloaded from RAM. The private model file is still stored." else "No model is loaded."
        } finally {
            operationMutex.unlock()
        }
    }

    suspend fun delete(): String {
        operationMutex.lock()
        try {
            engine.unload()
            val deleted = (!modelFile.exists() || modelFile.delete()) && (!previousFile.exists() || previousFile.delete())
            if (!deleted) throw IllegalStateException("Android could not remove the model file.")
            stagingFile.delete()
            prefs.edit().clear().apply()
            return "Stored model removed. Conversations and memories were kept."
        } finally {
            operationMutex.unlock()
        }
    }

    fun formatProgress(progress: ModelImportProgress): String {
        val total = if (progress.total > 0) " of ${formatBytes(progress.total)}" else ""
        return "Importing ${formatBytes(progress.copied)}$total…"
    }

    private fun validateFile(file: File) {
        require(file.isFile && file.length() >= headerSize) { "The selected file is empty or incomplete." }
        file.inputStream().use { stream ->
            val header = ByteArray(headerSize)
            val count = stream.read(header)
            validateHeader(header, count)
        }
    }

    private fun validateHeader(header: ByteArray, count: Int) {
        require(count == headerSize && header[0] == 'G'.code.toByte() && header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() && header[3] == 'F'.code.toByte()) {
            "That file is not a GGUF model. Choose a .gguf file."
        }
        val version = (header[4].toInt() and 0xff) or
            ((header[5].toInt() and 0xff) shl 8) or
            ((header[6].toInt() and 0xff) shl 16) or
            ((header[7].toInt() and 0xff) shl 24)
        require(version in 1..3) { "This GGUF version is not supported by the bundled llama.cpp engine." }
    }

    private fun displayName(uri: Uri): String {
        val name = appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
        return name.orEmpty().replace(Regex("[\\u0000-\\u001f\\u007f]"), "").take(120).ifBlank { "Imported GGUF model" }
    }

    private fun contentSize(uri: Uri): Long = try {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else -1L
        } ?: -1L
    } catch (_: Exception) { -1L }

    companion object {
        private const val MAX_MODEL_BYTES = 4L * 1024L * 1024L * 1024L
        private const val MIN_FREE_BYTES = 64L * 1024L * 1024L
        private const val MIN_RUNTIME_RAM_BYTES = 384L * 1024L * 1024L
        private const val headerSize = 8

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB")
            var value = bytes.toDouble()
            var unit = 0
            while (value >= 1024 && unit < units.lastIndex) { value /= 1024.0; unit++ }
            return "%.1f %s".format(java.util.Locale.ROOT, value, units[unit])
        }
    }
}
