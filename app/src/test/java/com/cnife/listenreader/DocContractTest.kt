package com.cnife.listenreader

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DocContractTest {

    @Test
    fun agentsMd_staysPointerOnlyAndIndexesRetainedDocs() {
        val violations = validateAgentsMd(read("AGENTS.md"), repoRoot())
        assertTrue("AGENTS.md 入口契约违规：$violations", violations.isEmpty())
    }

    @Test
    fun agentsMdValidator_rejectsCommandsAndMissingPointers() {
        val bad = """
            ## 验证

            ```bash
            ./gradlew :app:testDebugUnitTest
            ```
        """.trimIndent()
        val violations = validateAgentsMd(bad, repoRoot())
        assertTrue(violations.any { it.contains("代码块") })
        assertTrue(violations.any { it.contains("GLOSSARY.md") })
        assertTrue(violations.any { it.contains("verify-listen-reader") })
        assertTrue(validateAgentsMd(agentsWithAllPointers(), repoRoot()).isEmpty())
    }

    @Test
    fun verificationSnapshots_matchUiSnapshotTest() {
        val violations = validateSnapshotTable(
            read("docs/agents/verification.md"),
            read("app/src/test/java/com/cnife/listenreader/ui/UiSnapshotTest.kt"),
        )
        assertTrue("快照表与 UiSnapshotTest 不一致：$violations", violations.isEmpty())
    }

    @Test
    fun snapshotTableValidator_rejectsMissingDuplicateAndStaleEntries() {
        val source = """
            captureSnapshot("alpha")
            captureSnapshot("beta")
        """.trimIndent()
        val doc = """
            | `alpha.png` | a |
            | `alpha.png` | dup |
            | `stale.png` | old |
        """.trimIndent()
        val violations = validateSnapshotTable(doc, source)
        assertTrue(violations.any { it.contains("缺少快照：beta") })
        assertTrue(violations.any { it.contains("重复快照：alpha") })
        assertTrue(violations.any { it.contains("多余快照：stale") })
        assertTrue(validateSnapshotTable("| `alpha.png` | a |\n| `beta.png` | b |", source).isEmpty())
    }

    @Test
    fun verificationDebugCommands_matchReceiver() {
        val violations = validateDebugCommands(
            read("docs/agents/verification.md"),
            read("app/src/debug/java/com/cnife/listenreader/debug/DebugControlReceiver.kt"),
        )
        assertTrue("调试命令表与 DebugControlReceiver 不一致：$violations", violations.isEmpty())
    }

    @Test
    fun debugCommandValidator_rejectsMissingAndExtraCommands() {
        val source = """
            when (command) {
                "alpha" -> alpha()
                "beta" -> beta()
            }
        """.trimIndent()
        val doc = """
            命令清单：

            | `cmd` | 作用 |
            | --- | --- |
            | `alpha` | a |
            | `gamma` | g |
        """.trimIndent()
        val violations = validateDebugCommands(doc, source)
        assertTrue(violations.any { it.contains("缺少命令：beta") })
        assertTrue(violations.any { it.contains("多余命令：gamma") })
        val good = """
            命令清单：

            | `cmd` | 作用 |
            | --- | --- |
            | `alpha` | a |
            | `beta` | b |
        """.trimIndent()
        assertTrue(validateDebugCommands(good, source).isEmpty())
    }

    @Test
    fun markdownDocs_haveNoDeadRelativeLinks() {
        val violations = markdownDocFiles(repoRoot()).flatMap { file ->
            val relative = file.relativeTo(repoRoot()).invariantSeparatorsPath
            validateRelativeLinks(file.readText(), file.absoluteFile.parentFile)
                .map { "$relative: $it" }
        }
        assertTrue("文档存在失效相对链接：$violations", violations.isEmpty())
    }

    @Test
    fun relativeLinkValidator_rejectsMissingTarget() {
        val base = File(repoRoot(), "docs/agents")
        val violations = validateRelativeLinks("[缺失](__missing_target__.md)", base)
        assertTrue(violations.any { it.contains("__missing_target__.md") })
        assertTrue(validateRelativeLinks("[存在](verification.md)", base).isEmpty())
        assertTrue(validateRelativeLinks("[外部](https://example.test/a)", base).isEmpty())
    }

    @Test
    fun verifySkill_featureMapAndScriptsMatchPackage() {
        val violations = validateSkillPackage(repoRoot())
        assertTrue("verify-listen-reader 技能包不一致：$violations", violations.isEmpty())
    }

    @Test
    fun skillPackageValidator_rejectsOrphansAndBadHeadings() {
        val readme = """
            | 功能 | 路由 | 文件 |
            | --- | --- | --- |
            | 甲 | `a` | `alpha.md` |
        """.trimIndent()
        val files = mapOf(
            "alpha.md" to "# 甲\n\n## Sub-features\n\n## How to get to it (user POV)\n\n## Driving it with hs\n\n## Gotchas\n",
            "beta.md" to "# 乙\n\n## Sub-features\n",
        )
        val violations = validateFeaturePackage(readme, files)
        assertTrue(violations.any { it.contains("未登记功能文件：beta.md") })
        assertTrue(violations.any { it.contains("beta.md 缺少标题：## How to get to it (user POV)") })
        assertTrue(
            validateFeaturePackage(readme, mapOf("alpha.md" to files.getValue("alpha.md"))).isEmpty(),
        )
    }

    private fun agentsWithAllPointers(): String = """
        justfile README.md just check-fast just check-full
        GLOSSARY.md docs/adr/ docs/research/ docs/design/
        docs/agents/release.md docs/agents/issue-tracker.md docs/agents/verification.md
        .agents/skills/verify-listen-reader/SKILL.md
        .ael/system.k .github/workflows/ci.yml .github/workflows/release.yml .githooks/pre-commit
    """.trimIndent()

    private fun validateAgentsMd(text: String, root: File): List<String> {
        val violations = mutableListOf<String>()
        if (Regex("(?m)^\\s*```").containsMatchIn(text)) {
            violations += "AGENTS.md 不应包含代码块，命令细节归属按需文档"
        }
        if (Regex("(?m)^\\s*(?:ANDROID_HOME=\\S+\\s+)?\\./gradlew\\b").containsMatchIn(text)) {
            violations += "AGENTS.md 不应包含 gradle 命令行"
        }
        for (token in listOf("just check-fast", "just check-full")) {
            if (!text.contains(token)) violations += "AGENTS.md 缺少工作区门禁入口：$token"
        }
        val exact = listOf(
            "justfile",
            "README.md",
            "GLOSSARY.md",
            ".ael/system.k",
            "docs/agents/release.md",
            "docs/agents/issue-tracker.md",
            "docs/agents/verification.md",
            ".githooks/pre-commit",
        )
        for (path in exact) {
            if (!text.contains(path)) violations += "AGENTS.md 缺少入口指针：$path"
        }
        for (dir in listOf("docs/adr", "docs/research", "docs/design")) {
            val hasMarkdown = File(root, dir).listFiles()
                ?.any { it.isFile && it.extension == "md" } == true
            if (hasMarkdown && !text.contains("$dir/")) {
                violations += "AGENTS.md 缺少入口指针：$dir/"
            }
        }
        val skills = File(root, ".agents/skills").listFiles()
            ?.filter { File(it, "SKILL.md").isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        for (skill in skills) {
            val path = ".agents/skills/${skill.name}/SKILL.md"
            if (!text.contains(path)) violations += "AGENTS.md 缺少入口指针：$path"
        }
        val workflows = File(root, ".github/workflows").listFiles()
            ?.filter { it.isFile && it.extension in setOf("yml", "yaml") }
            ?.sortedBy { it.name }
            .orEmpty()
        for (workflow in workflows) {
            val path = ".github/workflows/${workflow.name}"
            if (!text.contains(path) && !text.contains(".github/workflows/")) {
                violations += "AGENTS.md 缺少入口指针：$path"
            }
        }
        return violations
    }

    private fun validateSnapshotTable(doc: String, testSource: String): List<String> {
        val generated = Regex("captureSnapshot\\(\"([\\w-]+)\"")
            .findAll(testSource)
            .map { it.groupValues[1] }
            .toList()
        val documented = Regex("`([\\w-]+\\.png)`")
            .findAll(doc)
            .map { it.groupValues[1].removeSuffix(".png") }
            .toList()
        val violations = mutableListOf<String>()
        generated.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
            .forEach { violations += "重复生成快照：$it" }
        documented.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
            .forEach { violations += "重复快照：$it" }
        (generated.toSet() - documented.toSet()).sorted()
            .forEach { violations += "缺少快照：$it" }
        (documented.toSet() - generated.toSet()).sorted()
            .forEach { violations += "多余快照：$it" }
        return violations
    }

    private fun validateDebugCommands(doc: String, receiverSource: String): List<String> {
        val sourceCommands = Regex("\"([a-z_]+)\"\\s*->\\s*\\w+\\(")
            .findAll(receiverSource)
            .map { it.groupValues[1] }
            .toSet()
        val documented = doc.substringAfter("命令清单", "")
            .lines()
            .dropWhile { !it.trim().startsWith("|") }
            .takeWhile { it.trim().startsWith("|") }
            .drop(2)
            .mapNotNull { line ->
                line.trim().trim('|').split('|').firstOrNull()
                    ?.trim()
                    ?.trim('`')
                    ?.takeIf { Regex("[a-z_]+").matches(it) }
            }
        val violations = mutableListOf<String>()
        documented.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
            .forEach { violations += "重复命令：$it" }
        (sourceCommands - documented.toSet()).sorted()
            .forEach { violations += "缺少命令：$it" }
        (documented.toSet() - sourceCommands).sorted()
            .forEach { violations += "多余命令：$it" }
        return violations
    }

    private fun validateRelativeLinks(text: String, baseDir: File): List<String> {
        val violations = mutableListOf<String>()
        val link = Regex("!?\\[[^\\]]*\\]\\(([^)]+)\\)")
        for (match in link.findAll(text)) {
            val raw = match.groupValues[1].trim().substringBefore(' ').trim('<', '>')
            val target = raw.substringBefore('#')
            if (target.isEmpty() || target.startsWith("http://") || target.startsWith("https://") ||
                target.startsWith("mailto:")
            ) {
                continue
            }
            if (!File(baseDir, target).exists()) violations += "缺少链接目标：$raw"
        }
        return violations
    }

    private fun markdownDocFiles(root: File): List<File> {
        val roots = listOf(
            "AGENTS.md",
            "GLOSSARY.md",
            "docs/agents",
            "docs/adr",
            "docs/research",
            "docs/design",
            ".agents/skills",
        )
        return roots.flatMap { entry ->
            val file = File(root, entry)
            when {
                file.isFile -> listOf(file)
                file.isDirectory -> file.walkTopDown()
                    .filter { it.isFile && it.extension == "md" }
                    .toList()
                else -> emptyList()
            }
        }.distinct().sortedBy { it.path }
    }

    private fun validateSkillPackage(root: File): List<String> {
        val skillDir = File(root, ".agents/skills/verify-listen-reader")
        val skillText = File(skillDir, "SKILL.md").readText()
        val featuresDir = File(skillDir, "features")
        val actualFiles = featuresDir.listFiles()
            ?.filter { it.isFile && it.extension == "md" && it.name != "README.md" }
            ?.sortedBy { it.name }
            .orEmpty()
        val featureContents = actualFiles.associate { it.name to it.readText() }
        val violations = validateFeaturePackage(
            File(featuresDir, "README.md").readText(),
            featureContents,
        ).toMutableList()

        val scriptsDir = File(skillDir, "scripts")
        val scripts = scriptsDir.listFiles()
            ?.filter { it.isFile && it.extension == "sh" }
            ?.sortedBy { it.name }
            .orEmpty()
        val scriptNames = scripts.map { it.name }.toSet()
        for (match in Regex("scripts/([\\w.-]+\\.sh)").findAll(skillText)) {
            val name = match.groupValues[1]
            if (name !in scriptNames) violations += "SKILL.md 引用了不存在的脚本：$name"
        }
        val listed = Regex("\\|\\s*`scripts/([\\w.-]+\\.sh)`")
            .findAll(skillText.substringAfter("## Helpers", ""))
            .map { it.groupValues[1] }
            .toSet()
        for (script in scripts) {
            if (script.name in listed) continue
            val sourced = scripts.any { other ->
                other.name != script.name && other.readText().contains("scripts/${script.name}")
            }
            if (!sourced) violations += "技能脚本既未登记也未复用：${script.name}"
        }
        return violations
    }

    private fun validateFeaturePackage(readme: String, files: Map<String, String>): List<String> {
        val mapped = Regex("\\|\\s*[^|]+\\|\\s*`[^`]+`\\s*\\|\\s*`([\\w.-]+\\.md)`\\s*\\|")
            .findAll(readme)
            .map { it.groupValues[1] }
            .toList()
        val violations = mutableListOf<String>()
        mapped.groupingBy { it }.eachCount().filterValues { it > 1 }.keys.sorted()
            .forEach { violations += "功能地图重复登记：$it" }
        for (name in files.keys.sorted()) {
            if (name !in mapped) violations += "未登记功能文件：$name"
        }
        for (name in mapped.sorted()) {
            if (name !in files) violations += "功能地图指向不存在的文件：$name"
        }
        val headings = listOf(
            "## Sub-features",
            "## How to get to it (user POV)",
            "## Driving it with hs",
            "## Gotchas",
        )
        for ((name, text) in files) {
            for (heading in headings) {
                if (!text.contains("\n$heading\n") && !text.startsWith("$heading\n")) {
                    violations += "$name 缺少标题：$heading"
                }
            }
        }
        return violations
    }

    private fun read(path: String): String = File(repoRoot(), path).readText()

    private fun repoRoot(): File {
        val current = File(".").canonicalFile
        return if (File(current, "app/src/main").isDirectory) current else current.parentFile
    }
}
