package com.seedzero.ai.voice

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoskModelValidationTest {
    @Test
    fun requiresCoreVoskAcousticAndDecodingFiles() {
        val root = Files.createTempDirectory("nova-vosk-model").toFile()
        try {
            assertFalse(VoskModelValidation.isValidModelRoot(root))
            listOf("am/final.mdl", "conf/mfcc.conf", "graph/Gr.fst", "graph/HCLr.fst").forEach { path ->
                val file = File(root, path)
                assertTrue(file.parentFile?.mkdirs() == true || file.parentFile?.isDirectory == true)
                file.writeText("valid")
            }
            assertTrue(VoskModelValidation.isValidModelRoot(root))
            File(root, "graph/HCLr.fst").delete()
            assertFalse(VoskModelValidation.isValidModelRoot(root))
            File(root, "conf/mfcc.conf").writeText("")
            assertFalse(VoskModelValidation.isValidModelRoot(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun acceptsACommonTopLevelDirectoryAndRejectsTraversalPaths() {
        val root = Files.createTempDirectory("nova-vosk-archive").toFile()
        try {
            assertEquals(listOf("vosk-model-small-en-us", "am", "final.mdl"), VoskModelValidation.safeZipSegments("./vosk-model-small-en-us/am/final.mdl"))
            val overDepth = (1..(VoskModelValidation.MAX_ZIP_PATH_SEGMENTS + 1)).joinToString("/") { "d" } + "/file"
            listOf("../escape", "/absolute/file", "C:/escape", "folder\\escape", "a/../b", overDepth, "x".repeat(VoskModelValidation.MAX_ZIP_PATH_LENGTH + 1)).forEach { path ->
                try {
                    VoskModelValidation.safeZipSegments(path)
                    throw AssertionError("Unsafe archive path was accepted: $path")
                } catch (_: IllegalArgumentException) { }
            }
            val modelRoot = File(root, "wrapper/vosk-model-small-en-us")
            listOf("am/final.mdl", "conf/mfcc.conf", "graph/Gr.fst", "graph/HCLr.fst").forEach { path ->
                val file = File(modelRoot, path)
                file.parentFile?.mkdirs()
                file.writeText("valid")
            }
            assertNotNull(VoskModelValidation.findModelRoot(root))
        } finally {
            root.deleteRecursively()
        }
    }
}
