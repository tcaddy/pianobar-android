package com.aistudio.pianobar.kxuvzq.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HardcodedStringsTest {

    private val kotlinLiteralPatterns = listOf(
        Regex("""\bText\(\s*"[^"$]"""),
        Regex("""\btext\s*=\s*"[^"$]"""),
        Regex("""\bcontentDescription\s*=\s*"[^"$]"""),
        Regex("""\bsetContentText\("[^"$]"""),
        Regex("""\bsetSubText\("[^"$]"""),
        Regex("""\bsetContentTitle\("[^"$]""")
    )

    private val xmlLiteralPattern = Regex("""android:(text|contentDescription)="(?!@string/)""")

    @Test
    fun noHardcodedVisibleTextLiteralsInMainSources() {
        val mainDir = listOf(File("src/main"), File("app/src/main"))
            .firstOrNull { it.isDirectory }
            ?: error("Cannot find main source directory")

        val violations = mutableListOf<String>()

        File(mainDir, "java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    if (kotlinLiteralPatterns.any { it.containsMatchIn(line) }) {
                        violations += "${file.relativeTo(mainDir)}:${index + 1}: $line"
                    }
                }
            }

        File(mainDir, "res/layout").walkTopDown()
            .filter { it.isFile && it.extension == "xml" }
            .forEach { file ->
                file.readLines().forEachIndexed { index, line ->
                    if (xmlLiteralPattern.containsMatchIn(line)) {
                        violations += "${file.relativeTo(mainDir)}:${index + 1}: $line"
                    }
                }
            }

        assertTrue(
            "Visible text must use string resources:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }
}
