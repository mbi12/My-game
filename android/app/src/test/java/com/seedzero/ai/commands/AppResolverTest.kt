package com.seedzero.ai.commands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppResolverTest {
    private val installed = listOf(
        LaunchCandidate("Facebook", "com.facebook.katana", "FacebookActivity"),
        LaunchCandidate("Facebook Lite", "com.facebook.lite", "LiteActivity"),
        LaunchCandidate("Google Chrome", "com.android.chrome", "ChromeActivity"),
        LaunchCandidate("My Files", "com.huawei.filemanager", "FileManagerActivity"),
        LaunchCandidate("Huawei Browser", "com.huawei.browser", "BrowserActivity")
    )

    @Test
    fun resolvesBuiltInAliasesOnlyAgainstVisibleInstalledApps() {
        val facebook = AppResolver.resolve("fb", installed) as AppResolution.Found
        assertEquals("com.facebook.katana", facebook.app.packageName)
        val lite = AppResolver.resolve("fb lite", installed) as AppResolution.Found
        assertEquals("com.facebook.lite", lite.app.packageName)
        val chrome = AppResolver.resolve("Chrome", installed) as AppResolution.Found
        assertEquals("com.android.chrome", chrome.app.packageName)
        val files = AppResolver.resolve("file manager", installed) as AppResolution.Found
        assertEquals("com.huawei.filemanager", files.app.packageName)
    }

    @Test
    fun fuzzyMatchingIsCautiousAndAmbiguityRequiresAChoice() {
        val facebook = AppResolver.resolve("facebok", installed)
        assertTrue(facebook is AppResolution.Found)
        val ambiguousApps = listOf(
            LaunchCandidate("Facebook", "com.facebook.katana", "A"),
            LaunchCandidate("Facebook Lite", "com.facebook.lite", "B")
        )
        val result = AppResolver.resolve("facebook", ambiguousApps)
        assertTrue(result is AppResolution.Found)
        assertEquals("com.facebook.katana", (result as AppResolution.Found).app.packageName)
        assertTrue(AppResolver.resolve("bank", installed) is AppResolution.Missing)
    }

    @Test
    fun userAliasesAndRememberedChoicesAreRespected() {
        val apps = installed.map { if (it.packageName == "com.facebook.katana") it.copy(aliases = listOf("social app")) else it }
        val alias = AppResolver.resolve("social app", apps) as AppResolution.Found
        assertEquals("com.facebook.katana", alias.app.packageName)
        val preferred = AppResolver.resolve("browser", installed, "com.huawei.browser") as AppResolution.Found
        assertEquals("com.huawei.browser", preferred.app.packageName)
    }
}
