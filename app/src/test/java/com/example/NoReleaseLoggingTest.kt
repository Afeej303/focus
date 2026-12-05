package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class NoReleaseLoggingTest {

    private data class ForbiddenPattern(
        val label: String,
        val regex: Regex,
    )

    private val forbiddenPatterns = listOf(
        ForbiddenPattern("android.util.Log", Regex("""android\.util\.Log""")),
        ForbiddenPattern("Log.d(", Regex("""\bLog\.d\(""")),
        ForbiddenPattern("Log.w(", Regex("""\bLog\.w\(""")),
        ForbiddenPattern("Log.e(", Regex("""\bLog\.e\(""")),
        ForbiddenPattern("Log.i(", Regex("""\bLog\.i\(""")),
        ForbiddenPattern("Log.v(", Regex("""\bLog\.v\(""")),
        ForbiddenPattern("println(", Regex("""\bprintln\(""")),
        ForbiddenPattern("printStackTrace", Regex("""\bprintStackTrace\b""")),
    )

    @Test
    fun mainSources_containNoDirectLoggingOutsideAppLog() {
        val mainJavaDir = listOf(
            File("src/main/java"),
            File("app/src/main/java"),
        ).firstOrNull { it.isDirectory }
            ?: error("Unable to locate app/src/main/java from ${File("").absolutePath}")

        val sourceFiles = mainJavaDir
            .walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .toList()

        assertTrue("Expected source files under ${mainJavaDir.path}", sourceFiles.isNotEmpty())
        assertTrue(
            "Expected AppLog.kt to exist under ${mainJavaDir.path}",
            sourceFiles.any { it.name == "AppLog.kt" },
        )

        val violations = mutableListOf<String>()
        sourceFiles
            .filterNot { it.name == "AppLog.kt" }
            .forEach { file ->
                val relativePath = file.relativeTo(mainJavaDir).path
                file.readLines().forEachIndexed { index, line ->
                    for (pattern in forbiddenPatterns) {
                        if (pattern.regex.containsMatchIn(line)) {
                            violations += "$relativePath:${index + 1} contains '${pattern.label}'"
                        }
                    }
                }
            }

        if (violations.isNotEmpty()) {
            fail(
                "Direct logging calls are forbidden outside AppLog.kt:\n" +
                    violations.joinToString("\n"),
            )
        }
    }

    @Test
    fun forbiddenPatterns_detectDirectLoggingButAllowAppLog() {
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("import android.util.Log") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("Log.d(TAG, \"msg\")") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("Log.w(TAG, \"msg\")") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("Log.e(TAG, \"msg\")") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("Log.i(TAG, \"msg\")") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("Log.v(TAG, \"msg\")") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("println(\"hello\")") })
        assertTrue(forbiddenPatterns.any { it.regex.containsMatchIn("error.printStackTrace()") })

        assertFalse(forbiddenPatterns.any { it.regex.containsMatchIn("AppLog.d(TAG) { \"msg\" }") })
        assertFalse(forbiddenPatterns.any { it.regex.containsMatchIn("AppLog.w(TAG) { \"msg\" }") })
        assertFalse(forbiddenPatterns.any { it.regex.containsMatchIn("AppLog.e(TAG) { \"msg\" }") })
    }
}
