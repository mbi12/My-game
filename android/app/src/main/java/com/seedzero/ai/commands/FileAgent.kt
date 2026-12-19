package com.seedzero.ai.commands

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException

/** SAF-authorized directory retained with a persistable tree permission. */
data class AuthorizedFolder(val uri: String, val label: String)

data class ManagedFile(
    val uri: String,
    val rootUri: String,
    val name: String,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val mimeType: String?
)

data class FileSearchResult(val files: List<ManagedFile>, val foldersScanned: Int, val filesScanned: Int)

data class DuplicateFileProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val currentFileName: String,
    val bytesHashed: Long,
    val expectedBytes: Long?
)

data class DuplicateFileGroup(val files: List<ManagedFile>, val sizeBytes: Long)

data class DuplicateFileSearchResult(
    val groups: List<DuplicateFileGroup>,
    val filesHashed: Int,
    val filesSkipped: Int,
    val bytesHashed: Long,
    val filesConsidered: Int,
    val entriesScanned: Int
)

data class FileContentSearchProgress(
    val completedFiles: Int,
    val totalFiles: Int,
    val currentFileName: String,
    val bytesRead: Long,
    val expectedBytes: Long?
)

data class FileContentSearchResult(
    val files: List<ManagedFile>,
    val filesSearched: Int,
    val filesSkipped: Int,
    val bytesRead: Long,
    val filesConsidered: Int,
    val entriesScanned: Int
)

data class FileCopyPreflightResult(
    val canProceed: Boolean,
    val fileCount: Int,
    val knownBytes: Long,
    val unknownSizeFiles: Int,
    val issues: List<String>
)

data class FileOperationRecord(
    val id: String,
    val operation: String,
    val fileName: String,
    val summary: String,
    val timestampMillis: Long,
    val targetUri: String? = null,
    val bytesTransferred: Long? = null,
    val contentSha256: String? = null,
    val canUndo: Boolean = false,
    val undone: Boolean = false
)

/** Pure checks shared with JVM tests; provider access remains in FileAgent. */
internal object FileSafety {
    fun isSafeName(name: String, maxLength: Int = FileAgent.MAX_NAME_LENGTH): Boolean =
        name.isNotBlank() && name.length <= maxLength && name !in setOf(".", "..") &&
            name.none { it == '/' || it == '\\' || it == '\u0000' || it.isISOControl() }

    fun isDocumentInTree(documentAuthority: String?, documentId: String, treeAuthority: String?, treeId: String): Boolean =
        !documentAuthority.isNullOrBlank() && documentAuthority == treeAuthority &&
            documentId.isNotBlank() && treeId.isNotBlank() &&
            (documentId == treeId || documentId.startsWith("$treeId/"))

    fun safeArchiveEntrySegments(raw: String, maxDepth: Int = FileAgent.MAX_DEPTH, maxNameLength: Int = FileAgent.MAX_NAME_LENGTH): List<String> {
        if (raw.isBlank() || raw.startsWith('/') || raw.startsWith('\\') || raw.contains('\\') || raw.contains(':')) {
            throw IllegalArgumentException("Unsafe archive path was rejected.")
        }
        val parts = raw.split('/').filter(String::isNotEmpty)
        if (parts.isEmpty() || parts.size > maxDepth + 1 || parts.any {
                it == "." || it == ".." || it.length > maxNameLength || it.any(Char::isISOControl)
            }) {
            throw IllegalArgumentException("Unsafe archive path was rejected.")
        }
        return parts
    }

    fun copyChunkFits(bytesCopied: Long, chunkBytes: Int, limitBytes: Long): Boolean =
        bytesCopied >= 0L && chunkBytes >= 0 && limitBytes >= 0L &&
            bytesCopied <= limitBytes && chunkBytes.toLong() <= limitBytes - bytesCopied

    fun sourceLengthMatches(expectedBytes: Long, actualBytes: Long): Boolean =
        actualBytes >= 0L && (expectedBytes <= 0L || expectedBytes == actualBytes)

    fun copyBatchTotalFits(currentBytes: Long, nextBytes: Long, limitBytes: Long): Boolean =
        currentBytes >= 0L && nextBytes >= 0L && limitBytes >= 0L &&
            currentBytes <= limitBytes && nextBytes <= limitBytes - currentBytes

    data class StreamHash(val sha256: String?, val bytesHashed: Long)

    /** Hashes a complete stream only; over-limit or metadata-mismatched files never get a usable digest. */
    fun hashStream(
        input: InputStream,
        maxBytes: Long,
        expectedBytes: Long? = null,
        ensureActive: () -> Unit = {},
        onBytesHashed: (Long) -> Unit = {},
        onProgress: (Long) -> Unit = {}
    ): StreamHash {
        require(maxBytes >= 0L) { "Hash size limit must not be negative." }
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1_024)
        var bytesHashed = 0L
        var lastProgress = 0L
        while (true) {
            ensureActive()
            val remaining = maxBytes - bytesHashed
            val readAllowance = if (remaining == Long.MAX_VALUE) Long.MAX_VALUE else remaining + 1L
            val requestSize = minOf(buffer.size.toLong(), readAllowance).coerceAtLeast(1L).toInt()
            val count = input.read(buffer, 0, requestSize)
            if (count < 0) break
            if (count == 0) continue
            val allowed = minOf(count.toLong(), remaining).toInt()
            if (allowed > 0) {
                digest.update(buffer, 0, allowed)
                bytesHashed += allowed.toLong()
                onBytesHashed(bytesHashed)
                if (bytesHashed - lastProgress >= 1L * 1_024 * 1_024) {
                    lastProgress = bytesHashed
                    onProgress(bytesHashed)
                }
            }
            if (allowed < count) {
                if (bytesHashed != lastProgress) onProgress(bytesHashed)
                return StreamHash(sha256 = null, bytesHashed = bytesHashed)
            }
        }
        if (bytesHashed != lastProgress) onProgress(bytesHashed)
        if (expectedBytes != null && !sourceLengthMatches(expectedBytes, bytesHashed)) {
            return StreamHash(sha256 = null, bytesHashed = bytesHashed)
        }
        val hash = digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        return StreamHash(sha256 = hash, bytesHashed = bytesHashed)
    }

    data class StreamTextMatch(val containsQuery: Boolean?, val bytesRead: Long)

    /** Reads bounded UTF-8 text transiently; null means incomplete or untrusted content, never a match. */
    fun searchTextStream(
        input: InputStream,
        query: String,
        maxBytes: Long,
        expectedBytes: Long? = null,
        ensureActive: () -> Unit = {},
        onBytesRead: (Long) -> Unit = {},
        onProgress: (Long) -> Unit = {}
    ): StreamTextMatch {
        require(query.isNotBlank()) { "Enter text to search for." }
        require(maxBytes in 0..FileAgent.MAX_CONTENT_SEARCH_FILE_BYTES) { "Text search size limit is outside NOVA's safe per-file bound." }
        val output = ByteArrayOutputStream(minOf(maxBytes, 16L * 1_024).toInt())
        val buffer = ByteArray(16 * 1_024)
        var bytesRead = 0L
        var lastProgress = 0L
        while (true) {
            ensureActive()
            val remaining = maxBytes - bytesRead
            val readAllowance = if (remaining == Long.MAX_VALUE) Long.MAX_VALUE else remaining + 1L
            val requestSize = minOf(buffer.size.toLong(), readAllowance).coerceAtLeast(1L).toInt()
            val count = input.read(buffer, 0, requestSize)
            if (count < 0) break
            if (count == 0) continue
            val allowed = minOf(count.toLong(), remaining).toInt()
            if (allowed > 0) {
                output.write(buffer, 0, allowed)
                bytesRead += allowed.toLong()
                onBytesRead(bytesRead)
                if (bytesRead - lastProgress >= 64L * 1_024) {
                    lastProgress = bytesRead
                    onProgress(bytesRead)
                }
            }
            if (allowed < count) {
                if (bytesRead != lastProgress) onProgress(bytesRead)
                return StreamTextMatch(containsQuery = null, bytesRead = bytesRead)
            }
        }
        if (bytesRead != lastProgress) onProgress(bytesRead)
        if (expectedBytes != null && !sourceLengthMatches(expectedBytes, bytesRead)) {
            return StreamTextMatch(containsQuery = null, bytesRead = bytesRead)
        }
        val text = output.toString(Charsets.UTF_8.name())
        return StreamTextMatch(text.contains(query, ignoreCase = true), bytesRead)
    }

    fun removePartialOutput(deleteOutput: () -> Boolean): Boolean =
        try { deleteOutput() } catch (_: Exception) { false }

    /** Streams at most limitBytes to output, probing by at most one byte to detect overflow. */
    fun copyStreamBounded(
        input: InputStream,
        output: OutputStream,
        limitBytes: Long,
        expectedBytes: Long? = null,
        ensureActive: () -> Unit = {},
        onBytesRead: (Long) -> Unit = {},
        onBytesWritten: (Long) -> Unit = {}
    ): Long {
        require(limitBytes >= 0L) { "Copy size limit must not be negative." }
        val buffer = ByteArray(32 * 1_024)
        var bytesRead = 0L
        var bytesWritten = 0L
        while (true) {
            ensureActive()
            val remaining = limitBytes - bytesWritten
            val readAllowance = if (remaining == Long.MAX_VALUE) Long.MAX_VALUE else remaining + 1L
            val requestSize = minOf(buffer.size.toLong(), readAllowance).coerceAtLeast(1L).toInt()
            val count = input.read(buffer, 0, requestSize)
            if (count < 0) break
            if (count == 0) continue

            bytesRead += count.toLong()
            onBytesRead(bytesRead)
            val allowedBytes = minOf(count.toLong(), remaining).toInt()
            if (allowedBytes > 0) {
                check(copyChunkFits(bytesWritten, allowedBytes, limitBytes)) { "Copy size limit arithmetic failed safely." }
                output.write(buffer, 0, allowedBytes)
                bytesWritten += allowedBytes.toLong()
                onBytesWritten(bytesWritten)
            }
            if (allowedBytes < count) throw IllegalArgumentException("Stream exceeded NOVA's configured copy size limit.")
        }
        if (expectedBytes != null && !sourceLengthMatches(expectedBytes, bytesWritten)) {
            throw IllegalStateException("The copied byte count did not match the source metadata.")
        }
        return bytesWritten
    }

    fun uniqueArchiveEntry(rawName: String, index: Int, usedNames: MutableSet<String>): String {
        val sanitized = rawName
            .replace('/', '_')
            .replace('\\', '_')
            .replace(':', '_')
            .filterNot(Char::isISOControl)
            .trim()
            .take(FileAgent.MAX_NAME_LENGTH)
            .takeIf { isSafeName(it) } ?: "file-$index"
        if (usedNames.add(sanitized)) return sanitized
        val dot = sanitized.lastIndexOf('.')
        val base = if (dot > 0) sanitized.substring(0, dot) else sanitized
        val extension = if (dot > 0) sanitized.substring(dot) else ""
        for (suffix in 2..(FileAgent.MAX_ZIP_ENTRIES + 1)) {
            val marker = " ($suffix)"
            val baseLimit = (FileAgent.MAX_NAME_LENGTH - marker.length - extension.length).coerceAtLeast(0)
            val candidate = base.take(baseLimit) + marker + extension
            if (usedNames.add(candidate)) return candidate
        }
        throw IllegalStateException("Could not generate a unique safe ZIP entry name.")
    }
}

/** Local file operations are restricted to user-authorized Storage Access Framework trees. */
class FileAgent(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("nova_authorized_folders", Context.MODE_PRIVATE)

    fun authorizedFolders(): List<AuthorizedFolder> = try {
        val array = JSONArray(prefs.getString(KEY_FOLDERS, "[]") ?: "[]")
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val uri = item.optString("uri").takeIf(String::isNotBlank) ?: continue
                val label = item.optString("label").takeIf(String::isNotBlank) ?: "Authorized folder"
                add(AuthorizedFolder(uri, label))
            }
        }
    } catch (_: Exception) { emptyList() }

    fun authorizeTree(uri: Uri): AuthorizedFolder {
        val current = authorizedFolders()
        val alreadyAuthorized = current.any { it.uri == uri.toString() }
        if (!alreadyAuthorized && current.size >= MAX_AUTHORIZED_FOLDERS) {
            throw IllegalStateException("NOVA supports up to $MAX_AUTHORIZED_FOLDERS authorized folders.")
        }
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(uri, flags)
        try {
            val root = DocumentFile.fromTreeUri(context, uri)
                ?: throw IllegalArgumentException("Android did not provide a readable folder tree.")
            if (!root.isDirectory || !root.canRead()) throw SecurityException("The selected location is not a readable folder.")
            val folder = AuthorizedFolder(uri.toString(), root.name?.take(100)?.ifBlank { "Authorized folder" } ?: "Authorized folder")
            saveFolders(current.filterNot { it.uri == folder.uri } + folder)
            return folder
        } catch (error: Exception) {
            if (!alreadyAuthorized) try { context.contentResolver.releasePersistableUriPermission(uri, flags) } catch (_: Exception) { }
            throw error
        }
    }

    fun revoke(uri: String) {
        val parsed = Uri.parse(uri)
        try {
            context.contentResolver.releasePersistableUriPermission(
                parsed,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) { }
        saveFolders(authorizedFolders().filterNot { it.uri == uri })
    }

    fun search(query: String, ensureActive: () -> Unit = {}): FileSearchResult =
        searchInternal(query, textOnly = false, ensureActive = ensureActive)

    private fun searchInternal(query: String, textOnly: Boolean, ensureActive: () -> Unit): FileSearchResult {
        val roots = authorizedFolders()
        if (roots.isEmpty()) throw IllegalStateException("No folders are authorized. Add a folder in Device → Files; NOVA did not scan storage.")
        val matcher = QueryMatcher(query, textOnly)
        val found = ArrayList<ManagedFile>()
        var scannedFolders = 0
        var scannedFiles = 0
        roots.forEach { folder ->
            val root = DocumentFile.fromTreeUri(context, Uri.parse(folder.uri))
                ?: return@forEach
            scan(root, folder.uri, 0, matcher, found, { scannedFolders++ ; scannedFolders }, { scannedFiles++ ; scannedFiles }, ensureActive)
        }
        return FileSearchResult(found.distinctBy { it.uri }.sortedByDescending { it.modifiedAt }.take(MAX_RESULTS), scannedFolders, scannedFiles)
    }

    fun searchAsDeviceResult(query: String): DeviceResult = try {
        val result = search(query) { if (Thread.currentThread().isInterrupted) throw CancellationException("File search cancelled.") }
        if (result.files.isEmpty()) {
            DeviceResult.Success("No matching files were found in the ${result.foldersScanned} authorized folder(s). Scanned ${result.filesScanned} entries; no other locations were accessed.")
        } else {
            DeviceResult.Files(result)
        }
    } catch (error: Exception) {
        DeviceResult.Failure(error.message ?: "File search failed.")
    }

    fun createFolder(name: String, targetRootUri: String? = null): DeviceResult {
        val clean = name.trim().take(MAX_NAME_LENGTH)
        if (!FileSafety.isSafeName(clean)) {
            return DeviceResult.Failure("Choose a simple folder name without path separators or control characters.")
        }
        val roots = authorizedFolders()
        if (roots.isEmpty()) return DeviceResult.Failure("No folders are authorized. Add a destination in Device → Files first.")
        val destination = when {
            targetRootUri != null -> roots.firstOrNull { it.uri == targetRootUri }
                ?: return DeviceResult.Failure("That destination is not currently authorized.")
            roots.size == 1 -> roots.single()
            else -> return DeviceResult.Failure("More than one destination is authorized. Choose the destination in Device → Files.")
        }
        val root = DocumentFile.fromTreeUri(context, Uri.parse(destination.uri))
            ?: return DeviceResult.Failure("Android could not reopen the authorized destination. Reauthorize it in Device → Files.")
        if (!root.canWrite()) return DeviceResult.Failure("Android reports that the selected folder is read-only.")
        if (root.findFile(clean) != null) return DeviceResult.Failure("An item named “$clean” already exists. Nothing was overwritten.")
        val created = try { root.createDirectory(clean) } catch (error: Exception) { null }
        return if (created?.isDirectory == true) DeviceResult.Success("Created “$clean” in ${destination.label}.")
        else DeviceResult.Failure("Android could not create that folder. Check the SAF authorization and available storage.")
    }

    fun readText(uri: String, maxBytes: Int = MAX_TEXT_BYTES): String {
        val target = Uri.parse(uri)
        if (!isAuthorizedUri(target)) throw SecurityException("The selected file is outside NOVA's authorized folders.")
        val name = DocumentFile.fromSingleUri(context, target)?.name.orEmpty()
        if (name.substringAfterLast('.', "").lowercase(Locale.ROOT) !in TEXT_EXTENSIONS) {
            throw IllegalArgumentException("Only plain text, Markdown, CSV, JSON and log files are supported for local reading.")
        }
        val output = ByteArrayOutputStream()
        context.contentResolver.openInputStream(target)?.use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IllegalArgumentException("The text file exceeds NOVA's ${maxBytes / 1024} KB reading limit.")
                output.write(buffer, 0, read)
            }
        } ?: throw IllegalStateException("Android could not open this file. Its permission may have been revoked.")
        return output.toString(Charsets.UTF_8.name())
    }

    fun searchContents(
        query: String,
        ensureActive: () -> Unit = {},
        onProgress: (FileContentSearchProgress) -> Unit = {}
    ): FileContentSearchResult {
        val cleanQuery = query.trim().take(MAX_CONTENT_QUERY_CHARS)
        require(cleanQuery.isNotBlank()) { "Enter text to search for." }
        val scan = searchInternal("all files", textOnly = true, ensureActive = ensureActive)
        val matches = ArrayList<ManagedFile>()
        var totalBytesRead = 0L
        var filesSearched = 0
        var filesSkipped = 0
        scan.files.forEachIndexed { index, file ->
            ensureActive()
            var bytesForFile = 0L
            val expectedBytes = file.sizeBytes.takeIf { it > 0L }
            fun report(completed: Int, bytes: Long) {
                onProgress(FileContentSearchProgress(completed, scan.files.size, file.name, bytes, expectedBytes))
            }
            report(index, 0L)
            val remainingBatchBytes = MAX_CONTENT_SEARCH_BATCH_BYTES - totalBytesRead
            if (file.sizeBytes !in 0..MAX_CONTENT_SEARCH_FILE_BYTES || remainingBatchBytes <= 0L ||
                (file.sizeBytes > 0L && file.sizeBytes > remainingBatchBytes)) {
                filesSkipped++
                report(index + 1, 0L)
                return@forEachIndexed
            }
            val fileLimit = minOf(MAX_CONTENT_SEARCH_FILE_BYTES, remainingBatchBytes)
            var bytesAccounted = false
            try {
                val input = context.contentResolver.openInputStream(Uri.parse(file.uri))
                if (input == null) {
                    filesSkipped++
                    report(index + 1, bytesForFile)
                    return@forEachIndexed
                }
                val result = input.use { stream ->
                    FileSafety.searchTextStream(
                        input = stream,
                        query = cleanQuery,
                        maxBytes = fileLimit,
                        expectedBytes = expectedBytes,
                        ensureActive = ensureActive,
                        onBytesRead = { bytes -> bytesForFile = bytes },
                        onProgress = { bytes -> report(index, bytes) }
                    )
                }
                totalBytesRead += result.bytesRead
                bytesAccounted = true
                if (result.containsQuery == null) {
                    filesSkipped++
                } else {
                    filesSearched++
                    if (result.containsQuery) matches += file
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!bytesAccounted) totalBytesRead += bytesForFile
                filesSkipped++
            }
            report(index + 1, bytesForFile)
        }
        return FileContentSearchResult(
            files = matches,
            filesSearched = filesSearched,
            filesSkipped = filesSkipped,
            bytesRead = totalBytesRead,
            filesConsidered = scan.files.size,
            entriesScanned = scan.filesScanned
        )
    }

    /** Checks all selected source metadata and the authorized destination before any batch writes begin. */
    fun preflightCopy(
        fileUris: List<String>,
        destinationRootUri: String,
        ensureActive: () -> Unit = {}
    ): FileCopyPreflightResult {
        val issues = ArrayList<String>()
        var knownBytes = 0L
        var unknownSizeFiles = 0
        fun issue(message: String) { if (issues.size < 5) issues += message }

        if (fileUris.isEmpty()) issue("Select at least one file.")
        if (fileUris.size > MAX_RESULTS) issue("A preflight supports at most $MAX_RESULTS selected files.")
        if (fileUris.distinct().size != fileUris.size) issue("The selection contains the same file more than once.")

        val destination = authorizedFolders().firstOrNull { it.uri == destinationRootUri }
        val root = destination?.let { DocumentFile.fromTreeUri(context, Uri.parse(it.uri)) }
        if (destination == null) issue("The destination is not an authorized folder.")
        else if (root == null) issue("Android could not reopen the authorized destination.")
        else if (!root.canWrite()) issue("The destination folder is read-only.")

        fileUris.distinct().take(MAX_RESULTS).forEachIndexed { index, sourceUri ->
            ensureActive()
            if (!isAuthorizedUri(Uri.parse(sourceUri))) {
                issue("Selected item ${index + 1} is outside NOVA's authorized folders.")
                return@forEachIndexed
            }
            val source = try { DocumentFile.fromSingleUri(context, Uri.parse(sourceUri)) } catch (_: Exception) { null }
            if (source == null || !source.isFile || !source.canRead()) {
                issue("Selected item ${index + 1} is not a readable file.")
                return@forEachIndexed
            }
            val name = source.name.orEmpty()
            if (!FileSafety.isSafeName(name)) issue("Selected item ${index + 1} has an unsafe filename.")
            val size = try { source.length().coerceAtLeast(0L) } catch (_: Exception) { 0L }
            if (size <= 0L) {
                unknownSizeFiles++
            } else if (size > MAX_COPY_FILE_BYTES) {
                issue("$name exceeds the ${formatBytes(MAX_COPY_FILE_BYTES)} per-file copy/move limit.")
            } else if (!FileSafety.copyBatchTotalFits(knownBytes, size, MAX_COPY_BATCH_BYTES)) {
                issue("The known source sizes exceed NOVA's ${formatBytes(MAX_COPY_BATCH_BYTES)} total batch limit.")
            } else {
                knownBytes += size
            }
        }
        return FileCopyPreflightResult(
            canProceed = issues.isEmpty(),
            fileCount = fileUris.size,
            knownBytes = knownBytes,
            unknownSizeFiles = unknownSizeFiles,
            issues = issues
        )
    }

    fun copyInto(
        sourceUri: String,
        destinationRootUri: String,
        move: Boolean = false,
        maxBytes: Long = MAX_COPY_FILE_BYTES,
        onProgress: (Long) -> Unit = {},
        ensureActive: () -> Unit = {}
    ): DeviceResult {
        val destination = authorizedFolders().firstOrNull { it.uri == destinationRootUri }
            ?: return DeviceResult.Failure("The destination is not an authorized folder.")
        val root = DocumentFile.fromTreeUri(context, Uri.parse(destination.uri))
            ?: return DeviceResult.Failure("The destination permission is no longer available.")
        if (!root.canWrite()) return DeviceResult.Failure("The destination folder is read-only.")
        if (!isAuthorizedUri(Uri.parse(sourceUri))) return DeviceResult.Failure("The source is outside NOVA's authorized folders.")
        val source = DocumentFile.fromSingleUri(context, Uri.parse(sourceUri))
            ?: return DeviceResult.Failure("The source file is not accessible.")
        if (!source.isFile || !source.canRead()) return DeviceResult.Failure("The selected source is not a readable file.")
        val sourceName = source.name ?: "copied-file"
        if (!FileSafety.isSafeName(sourceName)) return DeviceResult.Failure("The source file name is not safe to copy into this destination.")
        val limitBytes = minOf(maxBytes, MAX_COPY_FILE_BYTES)
        if (limitBytes <= 0L) return DeviceResult.Failure("The selected copy/move batch reached NOVA's safe size limit; no file was created.")
        val expectedBytes = source.length()
        if (expectedBytes > limitBytes) {
            return DeviceResult.Failure("$sourceName exceeds NOVA's ${formatBytes(limitBytes)} copy/move limit; the original was not changed.")
        }
        val name = uniqueName(root, sourceName)
        val output = root.createFile(source.type ?: "application/octet-stream", name)
            ?: return DeviceResult.Failure("Android could not create the destination file.")
        var bytesRead = 0L
        var bytesWritten = 0L
        var lastProgressBytes = 0L
        return try {
            context.contentResolver.openInputStream(source.uri)?.use { input ->
                context.contentResolver.openOutputStream(output.uri, "w")?.use { out ->
                    bytesWritten = FileSafety.copyStreamBounded(
                        input = input,
                        output = out,
                        limitBytes = limitBytes,
                        expectedBytes = expectedBytes,
                        ensureActive = ensureActive,
                        onBytesRead = { bytesRead = it },
                        onBytesWritten = { copied ->
                            bytesWritten = copied
                            if (copied - lastProgressBytes >= COPY_PROGRESS_INTERVAL_BYTES) {
                                lastProgressBytes = copied
                                onProgress(copied)
                            }
                        }
                    )
                } ?: throw IllegalStateException("Android could not write the destination file.")
            } ?: throw IllegalStateException("Android could not read the source file.")
            if (bytesWritten != lastProgressBytes) onProgress(bytesWritten)
            ensureActive()
            if (move) {
                val sourceDeleted = try { source.delete() } catch (_: Exception) { false }
                if (!sourceDeleted) {
                    return DeviceResult.Failure(
                        "The copy completed, but Android could not confirm deletion of the original. The destination copy was kept; check both locations before retrying.",
                        bytesAttempted = bytesRead
                    )
                }
            }
            DeviceResult.Success(
                if (move) "Moved ${source.name} to ${destination.label}." else "Copied ${source.name} to ${destination.label} as $name.",
                bytesTransferred = bytesWritten
            )
        } catch (cancelled: CancellationException) {
            FileSafety.removePartialOutput { output.delete() }
            throw cancelled
        } catch (error: Exception) {
            val partialRemoved = FileSafety.removePartialOutput { output.delete() }
            val cleanupStatus = if (partialRemoved) {
                "Any partial or rejected destination copy was removed."
            } else {
                "Android did not confirm removal of the partial destination; check the authorized folder."
            }
            DeviceResult.Failure(
                "${error.message ?: "The file copy failed; no overwrite was performed."} $cleanupStatus",
                bytesAttempted = bytesRead
            )
        }
    }

    fun rename(uri: String, newName: String): DeviceResult {
        if (!isAuthorizedUri(Uri.parse(uri))) return DeviceResult.Failure("The selected file is outside NOVA's authorized folders.")
        val clean = newName.trim().take(MAX_NAME_LENGTH)
        if (!FileSafety.isSafeName(clean)) return DeviceResult.Failure("Choose a valid file name without path separators or control characters.")
        val file = DocumentFile.fromSingleUri(context, Uri.parse(uri))
            ?: return DeviceResult.Failure("The selected file is no longer accessible.")
        if (!file.isFile) return DeviceResult.Failure("Only a selected file can be renamed.")
        return try {
            val renamed = file.renameTo(clean)
            if (renamed) DeviceResult.Success("Renamed the file to $clean.")
            else DeviceResult.Failure("Android did not rename the file. Nothing else was changed.")
        } catch (error: Exception) { DeviceResult.Failure(error.message ?: "Android could not rename the file.") }
    }

    fun deleteSelected(uri: String): DeviceResult {
        if (!isAuthorizedUri(Uri.parse(uri))) return DeviceResult.Failure("The selected file is outside NOVA's authorized folders.")
        val file = DocumentFile.fromSingleUri(context, Uri.parse(uri))
            ?: return DeviceResult.Failure("The selected file is no longer accessible.")
        if (!file.isFile) return DeviceResult.Failure("Only a selected file can be deleted; folders are never removed by this operation.")
        return try {
            if (file.delete()) DeviceResult.Success("Deleted ${file.name ?: "the selected file"}.")
            else DeviceResult.Failure("Android did not confirm deletion. The file may still exist.")
        } catch (error: Exception) { DeviceResult.Failure(error.message ?: "Android could not delete the file.") }
    }

    fun extractZip(zipUri: String, destinationRootUri: String, ensureActive: () -> Unit = {}): DeviceResult {
        val archiveUri = Uri.parse(zipUri)
        if (!isAuthorizedUri(archiveUri)) return DeviceResult.Failure("The ZIP file is outside NOVA's authorized folders.")
        val archive = DocumentFile.fromSingleUri(context, archiveUri)
            ?: return DeviceResult.Failure("Android could not reopen the selected ZIP file.")
        if (!archive.isFile || !archive.canRead()) return DeviceResult.Failure("Only a readable selected file can be extracted.")
        val rootFolder = authorizedFolders().firstOrNull { it.uri == destinationRootUri }
            ?: return DeviceResult.Failure("The extraction destination is not authorized.")
        val root = DocumentFile.fromTreeUri(context, Uri.parse(rootFolder.uri))
            ?: return DeviceResult.Failure("Android could not reopen the destination folder.")
        if (!root.canWrite()) return DeviceResult.Failure("The destination folder is read-only.")
        val created = ArrayList<DocumentFile>()
        val totalBytes = longArrayOf(0L)
        var entries = 0
        return try {
            val stream = context.contentResolver.openInputStream(archiveUri)
                ?: throw IllegalStateException("Android could not open the selected ZIP file.")
            ZipInputStream(BufferedInputStream(stream)).use { zip ->
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    entries++
                    if (entries > MAX_ZIP_ENTRIES) throw IllegalArgumentException("The archive has too many entries; extraction stopped safely.")
                    val segments = safeEntrySegments(entry.name)
                    var directory = root
                    for (part in segments.dropLast(1)) {
                        val child = directory.findFile(part)
                        directory = when {
                            child?.isDirectory == true -> child
                            child != null -> throw IllegalArgumentException("An existing file blocks the archive path ${entry.name}.")
                            else -> directory.createDirectory(part)?.also(created::add)
                                ?: throw IllegalStateException("Android could not create an extraction folder.")
                        }
                    }
                    if (entry.isDirectory) {
                        val existing = directory.findFile(segments.last())
                        if (existing == null) directory.createDirectory(segments.last())?.also(created::add)
                            ?: throw IllegalStateException("Android could not create an archive folder.")
                        else if (!existing.isDirectory) throw IllegalArgumentException("An existing file blocks the archive folder ${entry.name}.")
                        ensureActive()
                        require(zip.read(ByteArray(1)) < 0) { "Directory entries may not contain file data." }
                    } else {
                        val name = segments.last()
                        if (directory.findFile(name) != null) throw IllegalArgumentException("The destination already contains $name. Nothing was overwritten.")
                        val outputFile = directory.createFile("application/octet-stream", name)
                            ?: throw IllegalStateException("Android could not create $name.")
                        created += outputFile
                        context.contentResolver.openOutputStream(outputFile.uri, "w")?.use { out ->
                            val buffer = ByteArray(16 * 1024)
                            var fileBytes = 0L
                            while (true) {
                                ensureActive()
                                val count = zip.read(buffer)
                                if (count < 0) break
                                fileBytes += count
                                totalBytes[0] += count
                                if (fileBytes > MAX_ZIP_FILE_BYTES || totalBytes[0] > MAX_ZIP_TOTAL_BYTES) {
                                    throw IllegalArgumentException("Archive extraction exceeded NOVA's safe size limit.")
                                }
                                out.write(buffer, 0, count)
                            }
                        } ?: throw IllegalStateException("Android could not write $name.")
                    }
                    zip.closeEntry()
                }
            }
            ensureActive()
            DeviceResult.Success("Extracted $entries ZIP entries (${formatBytes(totalBytes[0])}) into ${rootFolder.label}. No existing files were overwritten.")
        } catch (cancelled: CancellationException) {
            created.asReversed().forEach { try { it.delete() } catch (_: Exception) { } }
            throw cancelled
        } catch (error: Exception) {
            created.asReversed().forEach { try { it.delete() } catch (_: Exception) { } }
            DeviceResult.Failure("ZIP extraction stopped safely: ${error.message ?: "unknown error"}. Newly created files were removed where the provider allowed it.")
        }
    }

    fun createZip(
        fileUris: List<String>,
        destinationRootUri: String,
        archiveName: String,
        ensureActive: () -> Unit = {}
    ): DeviceResult {
        if (fileUris.isEmpty() || fileUris.size > MAX_ZIP_ENTRIES) return DeviceResult.Failure("Select between 1 and $MAX_ZIP_ENTRIES authorized files to archive.")
        val roots = authorizedFolders()
        val destination = roots.firstOrNull { it.uri == destinationRootUri }
            ?: return DeviceResult.Failure("The ZIP destination is not authorized.")
        val root = DocumentFile.fromTreeUri(context, Uri.parse(destination.uri)) ?: return DeviceResult.Failure("The ZIP destination is unavailable.")
        if (!root.canWrite()) return DeviceResult.Failure("The ZIP destination is read-only.")
        val baseName = archiveName.trim().take(MAX_NAME_LENGTH)
        val cleanName = if (baseName.endsWith(".zip", true)) baseName else "$baseName.zip"
        if (!FileSafety.isSafeName(cleanName)) return DeviceResult.Failure("Choose a valid ZIP file name without path separators or control characters.")
        if (root.findFile(cleanName) != null) return DeviceResult.Failure("An item named $cleanName already exists; nothing was overwritten.")
        val output = root.createFile("application/zip", cleanName) ?: return DeviceResult.Failure("Android could not create the ZIP file.")
        return try {
            var total = 0L
            val archiveEntryNames = HashSet<String>()
            ZipOutputStream(BufferedOutputStream(context.contentResolver.openOutputStream(output.uri, "w")
                ?: throw IllegalStateException("Android could not write the ZIP file."))).use { zip ->
                fileUris.forEachIndexed { index, sourceUri ->
                    ensureActive()
                    if (!isAuthorizedUri(Uri.parse(sourceUri))) throw IllegalArgumentException("A selected file is outside NOVA's authorized folders.")
                    val file = DocumentFile.fromSingleUri(context, Uri.parse(sourceUri))
                        ?: throw IllegalArgumentException("A selected file is no longer accessible.")
                    if (!file.isFile || !file.canRead()) throw IllegalArgumentException("${file.name} is not a readable file.")
                    zip.putNextEntry(ZipEntry(FileSafety.uniqueArchiveEntry(file.name ?: "file-${index + 1}", index + 1, archiveEntryNames)))
                    context.contentResolver.openInputStream(file.uri)?.use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > MAX_ZIP_TOTAL_BYTES) throw IllegalArgumentException("The selected data exceeds the safe archive size limit.")
                            zip.write(buffer, 0, count)
                        }
                    } ?: throw IllegalStateException("Android could not read ${file.name}.")
                    zip.closeEntry()
                }
            }
            ensureActive()
            DeviceResult.Success("Created $cleanName from ${fileUris.size} selected files (${formatBytes(total)}).")
        } catch (cancelled: CancellationException) {
            try { output.delete() } catch (_: Exception) { }
            throw cancelled
        } catch (error: Exception) {
            try { output.delete() } catch (_: Exception) { }
            DeviceResult.Failure("ZIP creation failed: ${error.message ?: "unknown error"}. The partial archive was removed where possible.")
        }
    }

    fun findDuplicates(
        ensureActive: () -> Unit = {},
        onProgress: (DuplicateFileProgress) -> Unit = {}
    ): DuplicateFileSearchResult {
        val scan = search("all files", ensureActive)
        val files = scan.files
        val groups = LinkedHashMap<String, MutableList<ManagedFile>>()
        var totalHashedBytes = 0L
        var filesHashed = 0
        var filesSkipped = 0
        files.forEachIndexed { index, file ->
            ensureActive()
            var bytesForFile = 0L
            val expectedBytes = file.sizeBytes.takeIf { it > 0L }
            fun report(completed: Int, bytes: Long) {
                onProgress(DuplicateFileProgress(completed, files.size, file.name, bytes, expectedBytes))
            }
            report(index, bytesForFile)

            val remainingBatchBytes = MAX_HASH_BATCH_BYTES - totalHashedBytes
            if (file.sizeBytes !in 0..MAX_HASH_BYTES || remainingBatchBytes <= 0L ||
                (file.sizeBytes > 0L && file.sizeBytes > remainingBatchBytes)) {
                filesSkipped++
                report(index + 1, bytesForFile)
                return@forEachIndexed
            }
            val fileLimit = minOf(MAX_HASH_BYTES, remainingBatchBytes)
            var bytesAccounted = false
            try {
                val input = context.contentResolver.openInputStream(Uri.parse(file.uri))
                if (input == null) {
                    filesSkipped++
                    report(index + 1, bytesForFile)
                    return@forEachIndexed
                }
                val result = input.use { stream ->
                    FileSafety.hashStream(
                        input = stream,
                        maxBytes = fileLimit,
                        expectedBytes = expectedBytes,
                        ensureActive = ensureActive,
                        onBytesHashed = { bytes -> bytesForFile = bytes },
                        onProgress = { bytes -> report(index, bytes) }
                    )
                }
                totalHashedBytes += result.bytesHashed
                bytesAccounted = true
                val hash = result.sha256
                if (hash == null) {
                    filesSkipped++
                } else {
                    filesHashed++
                    // Include length with the digest so unequal streams cannot be grouped on a hash collision.
                    groups.getOrPut("${result.bytesHashed}:$hash") { ArrayList() }.add(file)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!bytesAccounted) totalHashedBytes += bytesForFile
                filesSkipped++
            }
            report(index + 1, bytesForFile)
        }
        val duplicateGroups = groups.mapNotNull { (key, filesInGroup) ->
            if (filesInGroup.size <= 1) null
            else DuplicateFileGroup(files = filesInGroup, sizeBytes = key.substringBefore(':').toLongOrNull() ?: filesInGroup.first().sizeBytes)
        }
        return DuplicateFileSearchResult(
            groups = duplicateGroups,
            filesHashed = filesHashed,
            filesSkipped = filesSkipped,
            bytesHashed = totalHashedBytes,
            filesConsidered = files.size,
            entriesScanned = scan.filesScanned
        )
    }

    private fun isAuthorizedUri(uri: Uri): Boolean = try {
        val documentId = android.provider.DocumentsContract.getDocumentId(uri)
        authorizedFolders().any { folder ->
            val treeUri = Uri.parse(folder.uri)
            if (!android.provider.DocumentsContract.isTreeUri(treeUri)) false
            else FileSafety.isDocumentInTree(
                uri.authority,
                documentId,
                treeUri.authority,
                android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            )
        }
    } catch (_: Exception) { false }

    private fun scan(
        directory: DocumentFile,
        rootUri: String,
        depth: Int,
        matcher: QueryMatcher,
        found: MutableList<ManagedFile>,
        onFolder: () -> Int,
        onFile: () -> Int,
        ensureActive: () -> Unit
    ) {
        if (depth > MAX_DEPTH || onFolder() > MAX_SCANNED_FOLDERS || found.size >= MAX_RESULTS) return
        val children = try { directory.listFiles() } catch (_: Exception) { emptyArray() }
        for (child in children) {
            ensureActive()
            if (found.size >= MAX_RESULTS || onFile() > MAX_SCANNED_FILES) return
            if (child.isDirectory) {
                scan(child, rootUri, depth + 1, matcher, found, onFolder, onFile, ensureActive)
            } else if (child.isFile && matcher.matches(child)) {
                found += ManagedFile(child.uri.toString(), rootUri, child.name ?: "unnamed file", child.length().coerceAtLeast(0), child.lastModified().coerceAtLeast(0), child.type)
            }
        }
    }

    private fun saveFolders(folders: List<AuthorizedFolder>) {
        prefs.edit().putString(KEY_FOLDERS, JSONArray().apply {
            folders.forEach { put(JSONObject().put("uri", it.uri).put("label", it.label)) }
        }.toString()).apply()
    }

    private fun uniqueName(root: DocumentFile, requested: String): String {
        require(FileSafety.isSafeName(requested)) { "The destination filename is not safe." }
        if (root.findFile(requested) == null) return requested
        val dot = requested.lastIndexOf('.')
        val base = if (dot > 0) requested.substring(0, dot) else requested
        val extension = if (dot > 0) requested.substring(dot) else ""
        for (index in 2..999) {
            val marker = " ($index)"
            val cleanExtension = extension.take((MAX_NAME_LENGTH - marker.length).coerceAtLeast(0))
            val baseLimit = (MAX_NAME_LENGTH - marker.length - cleanExtension.length).coerceAtLeast(0)
            val candidate = base.take(baseLimit) + marker + cleanExtension
            if (root.findFile(candidate) == null) return candidate
        }
        throw IllegalStateException("Too many duplicate filenames in the destination.")
    }

    private fun safeEntrySegments(raw: String): List<String> = FileSafety.safeArchiveEntrySegments(raw)

    private fun formatBytes(bytes: Long): String = when {
        bytes < 1_024 -> "$bytes B"
        bytes < 1_048_576 -> "%.1f KB".format(Locale.ROOT, bytes / 1_024.0)
        bytes < 1_073_741_824 -> "%.1f MB".format(Locale.ROOT, bytes / 1_048_576.0)
        else -> "%.2f GB".format(Locale.ROOT, bytes / 1_073_741_824.0)
    }

    private class QueryMatcher(query: String, private val textOnly: Boolean = false) {
        private val normalized = query.lowercase(Locale.ROOT)
        private val extension = if (textOnly) null else when {
            Regex("\\bpdfs?\\b").containsMatchIn(normalized) -> setOf("pdf")
            Regex("\\bapks?\\b").containsMatchIn(normalized) -> setOf("apk")
            Regex("\\bzips?\\b|archive").containsMatchIn(normalized) -> setOf("zip")
            Regex("\\bimages?\\b|photos?|pictures?").containsMatchIn(normalized) -> IMAGE_EXTENSIONS
            Regex("\\bvideos?\\b").containsMatchIn(normalized) -> VIDEO_EXTENSIONS
            else -> Regex("\\.([a-z0-9]{1,8})\\b").find(normalized)?.groupValues?.get(1)?.let(::setOf)
        }
        private val minBytes = if (textOnly) null else Regex("(?:larger|bigger|over|greater than)\\s+(\\d+)\\s*(kb|mb|gb)").find(normalized)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: 0L
            val multiplier = when (match.groupValues[2]) { "gb" -> 1_073_741_824L; "mb" -> 1_048_576L; else -> 1_024L }
            if (amount in 1..1_000_000) amount * multiplier else null
        }
        private val recentDays = if (textOnly) null else if (Regex("yesterday|recent|recently modified|downloaded yesterday").containsMatchIn(normalized)) 2 else null
        private val keywords = if (textOnly) emptyList() else normalized.split(Regex("[^a-z0-9]+"))
            .filter { it.length > 2 && it !in setOf("find", "show", "list", "search", "file", "files", "my", "the", "downloaded", "yesterday", "recent", "recently", "modified", "large", "larger", "bigger", "than", "over", "greater", "with", "all") }

        fun matches(file: DocumentFile): Boolean {
            val name = file.name.orEmpty()
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (textOnly && ext !in TEXT_EXTENSIONS) return false
            if (extension != null && ext !in extension) return false
            if (minBytes != null && file.length() < minBytes) return false
            if (recentDays != null && file.lastModified() > 0 && System.currentTimeMillis() - file.lastModified() > recentDays * 86_400_000L) return false
            if (extension == null && minBytes == null && recentDays == null && keywords.isNotEmpty() && keywords.none { name.contains(it, ignoreCase = true) }) return false
            return true
        }
    }

    companion object {
        const val MAX_AUTHORIZED_FOLDERS = 12
        const val MAX_RESULTS = 200
        const val MAX_SCANNED_FILES = 20_000
        const val MAX_SCANNED_FOLDERS = 2_000
        const val MAX_DEPTH = 16
        const val MAX_NAME_LENGTH = 120
        const val MAX_TEXT_BYTES = 256 * 1_024
        const val MAX_CONTENT_QUERY_CHARS = 160
        const val MAX_CONTENT_SEARCH_FILE_BYTES = 256L * 1_024
        const val MAX_CONTENT_SEARCH_BATCH_BYTES = 16L * 1_024 * 1_024
        const val MAX_COPY_FILE_BYTES = 512L * 1_024 * 1_024
        const val MAX_COPY_BATCH_BYTES = 1_500L * 1_024 * 1_024
        private const val COPY_PROGRESS_INTERVAL_BYTES = 1L * 1_024 * 1_024
        const val MAX_ZIP_ENTRIES = 2_000
        const val MAX_ZIP_FILE_BYTES = 128L * 1_024 * 1_024
        const val MAX_ZIP_TOTAL_BYTES = 512L * 1_024 * 1_024
        const val MAX_HASH_BYTES = 50L * 1_024 * 1_024
        const val MAX_HASH_BATCH_BYTES = 512L * 1_024 * 1_024
        private const val KEY_FOLDERS = "authorized_tree_uris"
        private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "json", "log")
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "3gp", "webm")
    }
}
