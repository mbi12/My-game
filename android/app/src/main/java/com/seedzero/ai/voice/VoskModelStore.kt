package com.seedzero.ai.voice

import android.content.Context
import android.net.Uri
import android.os.StatFs
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.coroutines.cancellation.CancellationException

internal object VoskModelValidation {
    fun isValidModelRoot(directory: File): Boolean {
        if (!directory.isDirectory) return false
        val acoustic = File(directory, "am/final.mdl")
        val mfcc = File(directory, "conf/mfcc.conf")
        fun nonEmpty(path: String): Boolean = File(directory, path).let { it.isFile && it.length() > 0L }
        // Small lookahead models may embed symbols in Gr.fst and omit graph/words.txt.
        val lookaheadGraph = nonEmpty("graph/Gr.fst") && nonEmpty("graph/HCLr.fst")
        val staticGraph = nonEmpty("graph/HCLG.fst") && nonEmpty("graph/words.txt")
        return acoustic.isFile && acoustic.length() > 0L &&
            mfcc.isFile && mfcc.length() > 0L && (lookaheadGraph || staticGraph)
    }

    fun safeZipSegments(rawPath: String): List<String> {
        if (rawPath.isBlank() || rawPath.length > MAX_ZIP_PATH_LENGTH ||
            rawPath.startsWith('/') || rawPath.startsWith('\\') || rawPath.contains('\\') || rawPath.contains(':')) {
            throw IllegalArgumentException("The model archive contains an unsafe absolute or platform-specific path.")
        }
        val parts = rawPath.split('/').filter(String::isNotEmpty).toMutableList()
        while (parts.firstOrNull() == ".") parts.removeAt(0)
        if (parts.size > MAX_ZIP_PATH_SEGMENTS || parts.any { part ->
                part == ".." || part == "." || part.length > 255 || part.any(Char::isISOControl)
            }) {
            throw IllegalArgumentException("The model archive contains a path traversal entry.")
        }
        return parts
    }

    fun findModelRoot(staging: File): File? {
        val matches = ArrayList<File>()
        fun visit(directory: File, depth: Int) {
            if (matches.size > 1 || depth > MAX_MODEL_ROOT_DEPTH) return
            if (isValidModelRoot(directory)) {
                matches += directory
                return
            }
            directory.listFiles()?.asSequence()
                ?.filter { it.isDirectory && it.name != "__MACOSX" }
                ?.forEach { visit(it, depth + 1) }
        }
        visit(staging, 0)
        return matches.singleOrNull()
    }

    const val MAX_MODEL_ROOT_DEPTH = 5
    const val MAX_ZIP_PATH_LENGTH = 4_096
    const val MAX_ZIP_PATH_SEGMENTS = 32
}

data class OfflineSpeechModelInfo(val name: String, val sizeBytes: Long)

/** Imports a user-selected Vosk ZIP into private app storage; no model is downloaded or bundled. */
class VoskModelStore(context: Context) {
    private val appContext = context.applicationContext
    private val storageRoot = File(appContext.filesDir, "offline-speech")
    private val modelDirectory = File(storageRoot, "vosk-model")

    fun modelDirectory(): File? = modelDirectory.takeIf { VoskModelValidation.isValidModelRoot(it) }

    fun info(): OfflineSpeechModelInfo? {
        val directory = modelDirectory() ?: return null
        val size = directory.walkTopDown().filter { it.isFile }.fold(0L) { total, file ->
            (total + file.length().coerceAtLeast(0L)).coerceAtMost(Long.MAX_VALUE)
        }
        val displayName = File(directory, MODEL_NAME_MARKER).takeIf { it.isFile }
            ?.readText().orEmpty().trim().take(120).ifBlank { directory.name }
        return OfflineSpeechModelInfo(displayName, size)
    }

    @Synchronized
    fun importZip(uri: Uri, ensureActive: () -> Unit = {}, onProgress: (Long) -> Unit = {}): OfflineSpeechModelInfo {
        require(storageRoot.exists() || storageRoot.mkdirs()) { "NOVA could not create private offline speech storage." }
        val backup = File(storageRoot, "vosk-model-previous")
        if (!modelDirectory.exists() && VoskModelValidation.isValidModelRoot(backup)) {
            require(backup.renameTo(modelDirectory)) { "Could not restore the previously imported Vosk model after an interrupted replacement." }
        }
        storageRoot.listFiles()?.filter { it.name.startsWith("import-") }?.forEach { abandoned ->
            require(abandoned.deleteRecursively()) { "Could not clean up a previous incomplete Vosk model import." }
        }
        val staging = File(storageRoot, "import-${UUID.randomUUID()}")
        require(staging.mkdir()) { "NOVA could not create a temporary model-import folder." }
        var totalBytes = 0L
        var entries = 0
        var nextProgressBytes = PROGRESS_INTERVAL_BYTES
        var nextFreeSpaceCheckBytes = FREE_SPACE_CHECK_INTERVAL_BYTES
        try {
            require(StatFs(storageRoot.path).availableBytes >= MIN_FREE_BYTES) {
                "There is not enough free storage to safely import this speech model."
            }
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("Android could not open the selected model ZIP.")
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                val buffer = ByteArray(32 * 1_024)
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    entries++
                    require(entries <= MAX_ARCHIVE_ENTRIES) { "The model archive contains too many entries." }
                    val segments = VoskModelValidation.safeZipSegments(entry.name)
                    if (segments.isEmpty()) {
                        require(entry.isDirectory) { "The model archive contains an empty file path." }
                        ensureActive()
                        require(zip.read(buffer, 0, 1) < 0) { "The model archive contains data in a directory entry." }
                        zip.closeEntry()
                        continue
                    }
                    val target = File(staging, segments.joinToString(File.separator))
                    val stagingPath = staging.canonicalFile.path + File.separator
                    require(target.canonicalFile.path.startsWith(stagingPath)) { "The model archive contains a path outside its temporary folder." }
                    if (entry.isDirectory) {
                        require(!target.exists() || target.isDirectory) { "The model archive contains conflicting file and directory paths." }
                        require(target.isDirectory || target.mkdirs()) { "NOVA could not create a model folder." }
                        ensureActive()
                        require(zip.read(buffer, 0, 1) < 0) { "The model archive contains data in a directory entry." }
                    } else {
                        val parent = target.parentFile ?: throw IllegalArgumentException("The model archive contains an invalid file path.")
                        require(!target.isDirectory) { "The model archive contains conflicting file and directory paths." }
                        require(parent.isDirectory || parent.mkdirs()) { "NOVA could not create a model folder." }
                        require(!target.exists()) { "The model archive contains duplicate file paths." }
                        var fileBytes = 0L
                        BufferedOutputStream(FileOutputStream(target)).use { output ->
                            while (true) {
                                ensureActive()
                                val count = zip.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                fileBytes += count
                                totalBytes += count
                                require(fileBytes <= MAX_MODEL_FILE_BYTES && totalBytes <= MAX_MODEL_BYTES) {
                                    "The Vosk model exceeded NOVA's safe import size limit."
                                }
                                if (totalBytes >= nextFreeSpaceCheckBytes) {
                                    if (StatFs(storageRoot.path).availableBytes < MIN_FREE_BYTES) {
                                        throw IllegalStateException("There is not enough free storage to safely finish importing this speech model.")
                                    }
                                    nextFreeSpaceCheckBytes = totalBytes + FREE_SPACE_CHECK_INTERVAL_BYTES
                                }
                                output.write(buffer, 0, count)
                                if (totalBytes >= nextProgressBytes) {
                                    onProgress(totalBytes)
                                    nextProgressBytes = totalBytes + PROGRESS_INTERVAL_BYTES
                                }
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
            ensureActive()
            onProgress(totalBytes)
            val candidate = VoskModelValidation.findModelRoot(staging)
                ?: throw IllegalArgumentException("The ZIP was extracted, but it does not contain one supported Vosk model layout (am/final.mdl, conf/mfcc.conf, and a complete decoding graph).")
            val modelName = candidate.takeIf { it != staging }?.name.orEmpty().take(120).ifBlank { "Vosk model" }
            File(candidate, MODEL_NAME_MARKER).writeText(modelName)
            if (backup.exists() && !backup.deleteRecursively()) throw IllegalStateException("Could not clear NOVA's temporary previous-model backup.")
            val hadPrevious = modelDirectory.exists()
            if (hadPrevious && !modelDirectory.renameTo(backup)) throw IllegalStateException("Could not preserve the previously imported Vosk model.")
            try {
                ensureActive()
                if (!candidate.renameTo(modelDirectory)) throw IllegalStateException("Could not place the validated Vosk model in private storage.")
                ensureActive()
                val importedInfo = info() ?: throw IllegalStateException("The imported model did not pass the final structure check.")
                ensureActive()
                if (backup.exists()) backup.deleteRecursively()
                if (staging.exists()) staging.deleteRecursively()
                return importedInfo
            } catch (error: Exception) {
                if (modelDirectory.exists() && !modelDirectory.deleteRecursively()) {
                    throw IllegalStateException("The replacement model failed validation and could not be removed; the previous model remains in its private backup.", error)
                }
                if (hadPrevious && backup.exists() && !backup.renameTo(modelDirectory)) {
                    throw IllegalStateException("The replacement failed and NOVA could not restore the previous model. Its backup remains in private storage.", error)
                }
                throw error
            }
        } catch (cancelled: CancellationException) {
            staging.deleteRecursively()
            throw cancelled
        } catch (error: Exception) {
            staging.deleteRecursively()
            throw error
        }
    }

    @Synchronized
    fun removeModel(): Boolean {
        val targets = storageRoot.listFiles()?.filter { it == modelDirectory || it.name == "vosk-model-previous" || it.name.startsWith("import-") }.orEmpty()
        var removed = true
        targets.forEach { if (it.exists() && !it.deleteRecursively()) removed = false }
        return removed && !modelDirectory.exists() && !File(storageRoot, "vosk-model-previous").exists()
    }

    companion object {
        private const val MODEL_NAME_MARKER = ".nova-vosk-model-name"
        const val MAX_MODEL_BYTES = 1_500L * 1_024 * 1_024
        const val MAX_MODEL_FILE_BYTES = 768L * 1_024 * 1_024
        const val MAX_ARCHIVE_ENTRIES = 100_000
        const val MIN_FREE_BYTES = 64L * 1_024 * 1_024
        const val PROGRESS_INTERVAL_BYTES = 8L * 1_024 * 1_024
        const val FREE_SPACE_CHECK_INTERVAL_BYTES = 8L * 1_024 * 1_024
    }
}
