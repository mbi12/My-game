package com.seedzero.ai.commands

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileAgentTest {
    @Test
    fun filenamesRejectPathTraversalAndControlCharacters() {
        assertTrue(FileSafety.isSafeName("report final.pdf"))
        assertFalse(FileSafety.isSafeName("../secrets.txt"))
        assertFalse(FileSafety.isSafeName("/data/data/secret"))
        assertFalse(FileSafety.isSafeName("folder\\child"))
        assertFalse(FileSafety.isSafeName(""))
        assertFalse(FileSafety.isSafeName("bad\u0000name"))
        assertFalse(FileSafety.isSafeName("x".repeat(FileAgent.MAX_NAME_LENGTH + 1)))
    }

    @Test
    fun zipEntryPathsAreBoundedAndStayInsideTheSelectedTree() {
        assertEquals(listOf("reports", "july.csv"), FileSafety.safeArchiveEntrySegments("reports/july.csv"))
        assertEquals(listOf("report.txt"), FileSafety.safeArchiveEntrySegments("report.txt"))
        listOf("../secrets", "/absolute/path", "C:/windows", "folder\\\\escape", "a/../b").forEach { path ->
            try {
                FileSafety.safeArchiveEntrySegments(path)
                throw AssertionError("Unsafe ZIP path was accepted: $path")
            } catch (_: IllegalArgumentException) { }
        }
    }

    @Test
    fun copyAndMoveByteLimitsAreEnforcedWithoutOverflow() {
        assertTrue(FileSafety.copyChunkFits(0L, 1_024, 1_024L))
        assertTrue(FileSafety.copyChunkFits(1_000L, 24, 1_024L))
        assertFalse(FileSafety.copyChunkFits(1_000L, 25, 1_024L))
        assertFalse(FileSafety.copyChunkFits(0L, -1, 1_024L))
        assertFalse(FileSafety.copyChunkFits(Long.MAX_VALUE, 1, Long.MAX_VALUE))
        assertTrue(FileSafety.copyBatchTotalFits(0L, 512L, 1_024L))
        assertTrue(FileSafety.copyBatchTotalFits(900L, 124L, 1_024L))
        assertFalse(FileSafety.copyBatchTotalFits(900L, 125L, 1_024L))
        assertFalse(FileSafety.copyBatchTotalFits(Long.MAX_VALUE, 1L, Long.MAX_VALUE))
        assertTrue(FileAgent.MAX_COPY_BATCH_BYTES > FileAgent.MAX_COPY_FILE_BYTES)
    }

    @Test
    fun boundedCopyAcceptsUnknownLengthFilesAtLimitAndRejectsGrowingOrOversizedStreams() {
        val exactOutput = ByteArrayOutputStream()
        var exactBytesRead = 0L
        val exactBytesWritten = FileSafety.copyStreamBounded(
            input = ByteArrayInputStream("12345".toByteArray()),
            output = exactOutput,
            limitBytes = 5L,
            expectedBytes = 0L,
            onBytesRead = { exactBytesRead = it }
        )
        assertEquals(5L, exactBytesWritten)
        assertEquals(5L, exactBytesRead)
        assertArrayEquals("12345".toByteArray(), exactOutput.toByteArray())
        assertTrue(FileSafety.sourceLengthMatches(0L, exactBytesWritten)) // Providers may report zero for unknown size.

        val oversizedOutput = ByteArrayOutputStream()
        var oversizedBytesRead = 0L
        try {
            FileSafety.copyStreamBounded(
                input = ByteArrayInputStream("123456789".toByteArray()),
                output = oversizedOutput,
                limitBytes = 5L,
                onBytesRead = { oversizedBytesRead = it }
            )
            throw AssertionError("Oversized input was copied without enforcing the bound.")
        } catch (_: IllegalArgumentException) { }
        assertArrayEquals("12345".toByteArray(), oversizedOutput.toByteArray())
        assertEquals(6L, oversizedBytesRead) // Only one byte past the cap is read to prove overflow.
        assertFalse(FileSafety.sourceLengthMatches(4L, 5L)) // Incorrect metadata cannot certify a short or growing source.
        assertFalse(FileSafety.sourceLengthMatches(6L, 5L))
        assertTrue(FileSafety.sourceLengthMatches(5L, 5L))

        val mismatchedOutput = ByteArrayOutputStream()
        try {
            FileSafety.copyStreamBounded(
                input = ByteArrayInputStream("12345".toByteArray()),
                output = mismatchedOutput,
                limitBytes = 8L,
                expectedBytes = 6L
            )
            throw AssertionError("Incorrect positive source length metadata was accepted.")
        } catch (_: IllegalStateException) { }
        assertArrayEquals("12345".toByteArray(), mismatchedOutput.toByteArray())
    }

    @Test
    fun duplicateHashRequiresACompleteBoundedStreamAndHonestLengthMetadata() {
        val progress = mutableListOf<Long>()
        val exact = FileSafety.hashStream(
            input = ByteArrayInputStream("abc".toByteArray()),
            maxBytes = 3L,
            expectedBytes = 3L,
            onProgress = { progress += it }
        )
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", exact.sha256)
        assertEquals(3L, exact.bytesHashed)
        assertEquals(listOf(3L), progress)

        val unknownLength = FileSafety.hashStream(
            input = ByteArrayInputStream(ByteArray(0)),
            maxBytes = 0L,
            expectedBytes = null
        )
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", unknownLength.sha256)

        val tooLarge = FileSafety.hashStream(
            input = ByteArrayInputStream("123456".toByteArray()),
            maxBytes = 5L,
            expectedBytes = 0L
        )
        assertNull(tooLarge.sha256)
        assertEquals(5L, tooLarge.bytesHashed)

        val wrongMetadata = FileSafety.hashStream(
            input = ByteArrayInputStream("12345".toByteArray()),
            maxBytes = 8L,
            expectedBytes = 6L
        )
        assertNull(wrongMetadata.sha256)
        assertEquals(5L, wrongMetadata.bytesHashed)
        assertTrue(FileAgent.MAX_HASH_BATCH_BYTES > FileAgent.MAX_HASH_BYTES)
    }

    @Test
    fun contentSearchIsCaseInsensitiveAndRejectsIncompleteOrOversizedFiles() {
        val content = "Private sample text: École".toByteArray(Charsets.UTF_8)
        val matched = FileSafety.searchTextStream(
            input = ByteArrayInputStream(content),
            query = "ÉCOLE",
            maxBytes = content.size.toLong(),
            expectedBytes = content.size.toLong()
        )
        assertEquals(true, matched.containsQuery)
        assertEquals(content.size.toLong(), matched.bytesRead)

        val notMatched = FileSafety.searchTextStream(
            input = ByteArrayInputStream(content),
            query = "missing phrase",
            maxBytes = content.size.toLong(),
            expectedBytes = null
        )
        assertEquals(false, notMatched.containsQuery)

        val tooLarge = FileSafety.searchTextStream(
            input = ByteArrayInputStream("123456".toByteArray()),
            query = "123",
            maxBytes = 5L
        )
        assertNull(tooLarge.containsQuery)
        assertEquals(5L, tooLarge.bytesRead)

        val wrongMetadata = FileSafety.searchTextStream(
            input = ByteArrayInputStream("short".toByteArray()),
            query = "short",
            maxBytes = 10L,
            expectedBytes = 7L
        )
        assertNull(wrongMetadata.containsQuery)
        assertTrue(FileAgent.MAX_CONTENT_SEARCH_BATCH_BYTES >= FileAgent.MAX_CONTENT_SEARCH_FILE_BYTES)
    }

    @Test
    fun partialDestinationCleanupReportsProviderFailureWithoutHidingIt() {
        var deleted = false
        assertTrue(FileSafety.removePartialOutput { deleted = true; true })
        assertTrue(deleted)
        assertFalse(FileSafety.removePartialOutput { false })
        assertFalse(FileSafety.removePartialOutput { throw IllegalStateException("Provider failed") })
    }

    @Test
    fun zipEntryNamesAreSanitizedAndMadeUnique() {
        val used = mutableSetOf<String>()
        assertEquals("report.txt", FileSafety.uniqueArchiveEntry("report.txt", 1, used))
        assertEquals("report (2).txt", FileSafety.uniqueArchiveEntry("report.txt", 2, used))
        assertEquals("report (3).txt", FileSafety.uniqueArchiveEntry("report.txt", 3, used))
        val hostile = FileSafety.uniqueArchiveEntry("../bad\\u0000name.txt", 4, used)
        assertTrue(FileSafety.isSafeName(hostile))
    }

    @Test
    fun documentAuthorizationRequiresTheGrantedProviderAndTreeBoundary() {
        assertTrue(FileSafety.isDocumentInTree("provider", "primary:docs/annual/report.pdf", "provider", "primary:docs"))
        assertTrue(FileSafety.isDocumentInTree("provider", "primary:docs", "provider", "primary:docs"))
        assertFalse(FileSafety.isDocumentInTree("other.provider", "primary:docs/report.pdf", "provider", "primary:docs"))
        assertFalse(FileSafety.isDocumentInTree("provider", "primary:docs-backup/report.pdf", "provider", "primary:docs"))
    }
}
