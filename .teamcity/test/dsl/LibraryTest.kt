package dsl

import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import jetbrains.buildServer.configs.kotlin.vcs.*
import org.junit.Test
import subprojects.*
import subprojects.benchmarks.BuildKtorForBenchmarks
import subprojects.build.*
import subprojects.build.core.*
import subprojects.build.gradle.*
import subprojects.release.*
import subprojects.release.publishing.*
import kotlin.io.path.*
import kotlin.test.*

/** Checks what a project needs to use the DSL as a library. Tests run outside the settings directory, see `pom.xml`. */
class LibraryTest {
    private val vcsRoot = GitVcsRoot {
        id("IsolatedSource")
        name = "Isolated source"
        url = "https://example.test/source.git"
        branch = "refs/heads/main"
    }
    private val repo = KtorRepository(vcsRoot, "Isolated_", "Isolated ")
    private val linuxEnvironment get() = repo.gradleEnvironments.first { it.os == Agents.OS.Linux }

    private fun BuildType.script(name: String): String = when (val step = steps.items.single { it.name == name }) {
        is ScriptBuildStep -> step.scriptContent!!
        is PowerShellStep -> (step.scriptMode as PowerShellStep.ScriptMode.Script).content!!
        else -> error("${step.name} is not a script step")
    }

    @Test
    fun `environments use the root, ID and URL of their repository`() {
        val environment = linuxEnvironment

        assertEquals("Isolated_GradleEnvironment_Linux", environment.id.toString())
        assertEquals("Isolated Gradle Environment (Linux)", environment.name)
        assertEquals(listOf(vcsRoot.id), environment.vcs.entries.map { it.root.id })
        val checkouts = environment.steps.items.filterIsInstance<ScriptBuildStep>()
            .filter { it.name.startsWith("Check out") }.map { it.scriptContent!! }
        assertTrue(checkouts.isNotEmpty())
        assertTrue(checkouts.all { "git fetch --depth=1 https://example.test/source.git" in it }, "$checkouts")
    }

    @Test
    fun `verification builds use environments of their repository`() {
        val builds = createCoreVerificationBuilds(repo)
        val coreEnvironments = Core.gradleEnvironments.map { it.id.toString() }

        fun BuildType.dependencyIds() = dependencies.items.map { it.buildTypeId.id.toString() }
        assertTrue("Isolated_GradleEnvironment_Linux" in builds.jvmCompileBuild.dependencyIds())
        assertTrue(builds.builds.isNotEmpty())
        for (build in builds.builds + builds.jvmCompileBuild) {
            val ids = build.dependencyIds()
            assertTrue(ids.none { it in coreEnvironments }, "${build.name}: $ids")
        }
    }

    @Test
    fun `Ktor core builds resolve branch specific tasks before running Gradle`() {
        val publication = PublicationCheckBuild(repo)
        fun BuildType.gradleStep(name: String) = steps.items.filterIsInstance<GradleBuildStep>()
            .single { it.name == name }

        assertEquals("%$KTOR_ABI_CHECK_TASK%", publication.gradleStep("Check ABI").tasks)

        val javascript = JavaScriptBuild(js, repo)
        assertEquals("cleanJsTest jsTest -x%$KTOR_CLIENT_AUTH_PROJECT%:jsBrowserTest", javascript.gradleStep("Test Js").tasks)

        val wasm = WasmJsBuild(js, repo)
        assertEquals("cleanWasmJsTest wasmJsTest -x%$KTOR_CLIENT_AUTH_PROJECT%:wasmJsBrowserTest", wasm.gradleStep("Test Wasm Js").tasks)

        for (build in listOf(publication, javascript, wasm)) {
            val selectorIndex = build.steps.items.indexOfFirst { it.name == "Select Ktor Gradle tasks" }
            val gradleIndex = build.steps.items.indexOfFirst { it is GradleBuildStep }
            assertTrue(selectorIndex >= 0 && selectorIndex < gradleIndex, build.name)
            assertEquals("", build.params.params.single { it.name == "teamcity.pullRequest.targetBranch" }.value)
            assertEquals("checkKotlinAbi", build.params.params.single { it.name == KTOR_ABI_CHECK_TASK }.value)
            assertEquals(":ktor-client-auth", build.params.params.single { it.name == KTOR_CLIENT_AUTH_PROJECT }.value)
            assertEquals(publication.script("Select Ktor Gradle tasks"), build.script("Select Ktor Gradle tasks"))
        }

        val benchmarkPublish = BuildKtorForBenchmarks.steps.items.filterIsInstance<GradleBuildStep>().single()
        assertEquals(JVM_AND_COMMON_LOCAL_PUBLISH_TASKS, benchmarkPublish.tasks)
    }

    @Test
    fun `task selector handles direct builds and PR targets for all supported branches`() {
        val selector = PublicationCheckBuild(repo).script("Select Ktor Gradle tasks")
        val scriptFile = createTempFile(suffix = ".sh")
        scriptFile.writeText(selector)
        try {
            fun checkSelection(buildBranch: String, targetBranch: String?, qodana: Boolean) {
                val process = ProcessBuilder("bash", scriptFile.toString()).redirectErrorStream(true)
                    .apply {
                        environment()["KTOR_BUILD_BRANCH"] = buildBranch
                        environment().remove("KTOR_PR_TARGET_BRANCH")
                        if (targetBranch != null) environment()["KTOR_PR_TARGET_BRANCH"] = targetBranch
                    }.start()
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor(), output)
                val abi = if (qodana) "apiCheck" else "checkKotlinAbi"
                val auth = if (qodana) ":ktor-client:ktor-client-plugins:ktor-client-auth" else ":ktor-client-auth"
                assertEquals(
                    listOf(
                        "##teamcity[setParameter name='$KTOR_ABI_CHECK_TASK' value='$abi']",
                        "##teamcity[setParameter name='$KTOR_CLIENT_AUTH_PROJECT' value='$auth']",
                    ),
                    output.lines().filter { it.startsWith("##teamcity[") },
                    "build=$buildBranch target=$targetBranch\n$output",
                )
            }

            for (branch in listOf("main", "release/3.x", "qodana-ide-analysis-test")) {
                val qodana = branch == "qodana-ide-analysis-test"
                for (ref in listOf(branch, "refs/heads/$branch")) {
                    checkSelection(ref, null, qodana)
                    checkSelection(ref, "", qodana)
                    checkSelection("pull/6151", ref, qodana)
                }
            }
            checkSelection("qodana-ide-analysis-test", "refs/heads/main", false)
            checkSelection("<default>", "", false)
            checkSelection("feature/qodana-ide-analysis-test", null, false)
        } finally {
            scriptFile.deleteIfExists()
        }
    }

    @Test
    fun `publishing builds prompt for the release version by default`() {
        val version = PublishJvmToMavenBuild(repo).params.params.single { it.name == "releaseVersion" }

        assertEquals("", version.value)
        assertNotNull(version.spec)
    }

    @Test
    fun `publishing builds of a repository with version tags use the tag as the release version`() {
        val tagged = repo.copy(releaseVersionFromTag = true)
        val builds = listOf(PublishJvmToMavenBuild(tagged), PublishCustomTaskToMavenBuild(tagged))

        for (build in builds) {
            val version = build.params.params.single { it.name == "releaseVersion" }
            assertEquals("%teamcity.build.branch%", version.value, build.name)
            assertNull(version.spec, build.name)
        }
    }

    @Test
    fun `step conditions for the OS use a parameter that every agent reports`() {
        val conditions = PublishCustomTaskToMavenBuild(repo).steps.items.flatMap { it.conditions.items }

        assertTrue(conditions.isNotEmpty())
        assertEquals(setOf("teamcity.agent.jvm.os.name"), conditions.map { it.param }.toSet() - "prepublish_script")
    }

    @Test
    fun `files load from the classpath outside the settings directory`() {
        for (directory in listOf("scripts", "gradle.init.d", "gradle-runner")) {
            assertFalse(Path(directory).exists(), directory)
        }

        val script = requireNotNull(javaClass.getResource("/scripts/cancel_previous_builds.sh")).readText()
        assertEquals(script, JvmCompileBuild(repo).script("Cancel Previous Builds"))

        val userHome = linuxEnvironment.script("Reset Gradle user home")
        assertTrue("init.d/disable-cache-cleanup.init.gradle.kts" in userHome, userHome)
        assertTrue("gradle-runner-init.gradle" in userHome, userHome)
    }

    @Test
    fun `Linux and macOS environments have no PowerShell step`() {
        for (environment in repo.gradleEnvironments.filter { it.os != Agents.OS.Windows }) {
            val powerShell = environment.steps.items.filterIsInstance<PowerShellStep>().map { it.name }
            assertEquals(emptyList(), powerShell, environment.name)
        }
    }

    @Test
    fun `Windows environment writes the user home files with any PowerShell edition`() {
        val environment = repo.gradleEnvironments.single { it.os == Agents.OS.Windows }
        val step = environment.steps.items.single { it.name == "Reset Gradle user home" } as PowerShellStep

        assertNull(step.edition)
    }

    /** Runs the shell step that resets the user home. Returns the exit code and the output. */
    private fun resetUserHome(userHome: String?): Pair<Int, String> {
        // TeamCity replaces the escaped symbol before it runs the script
        val script = linuxEnvironment.script("Reset Gradle user home").replace("%%", "%")
        val scriptFile = createTempFile(suffix = ".sh")
        try {
            scriptFile.writeText(script)
            val process = ProcessBuilder("bash", scriptFile.toString()).redirectErrorStream(true)
                .apply { environment().remove("GRADLE_USER_HOME") }
                .apply { if (userHome != null) environment()["GRADLE_USER_HOME"] = userHome }
                .start()
            val output = process.inputStream.bufferedReader().readText()
            return process.waitFor() to output
        } finally {
            scriptFile.deleteIfExists()
        }
    }

    @Test
    fun `shell step removes only a directory with the name of the Gradle user home`() {
        val parent = createTempDirectory("reset-user-home")
        try {
            val kept = (parent / "kept.txt").apply { writeText("kept") }
            val relative = parent.relativeTo(Path("").toAbsolutePath()) / "gradle-user-home"
            val unsafe = listOf(null, "", "/", parent.toString(), "$parent/", "$parent/gradle-user-home-old", relative.toString())

            for (userHome in unsafe) {
                val (exitCode, output) = resetUserHome(userHome)
                assertNotEquals(0, exitCode, "GRADLE_USER_HOME=$userHome: $output")
                assertTrue("removes only" in output, "GRADLE_USER_HOME=$userHome: $output")
                assertEquals("kept", kept.readText())
                assertEquals(listOf("kept.txt"), parent.listDirectoryEntries().map { it.name })
            }
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    @Test
    fun `shell step replaces the Gradle user home with the files of the DSL`() {
        fun resource(path: String) = requireNotNull(javaClass.getResource(path)).readText().trimEnd() + "\n"
        val parent = createTempDirectory("reset-user-home")
        val home = (parent / "gradle-user-home").createDirectory()
        try {
            (home / "stale.txt").writeText("stale")
            val (exitCode, output) = resetUserHome(home.toString())
            assertEquals(0, exitCode, output)

            for (name in initScripts.keys) {
                assertEquals(resource("/gradle.init.d/$name.txt"), (home / "init.d" / name).readText(), name)
            }
            assertEquals(resource("/gradle-runner/init_v2.gradle"), (home / "gradle-runner-init.gradle").readText())
            assertTrue((home / "gradle.properties").readText().startsWith("org.gradle.java.installations.fromEnv="))
            assertEquals(initScripts.size + 2, home.toFile().walkTopDown().count { it.isFile })
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    /**
     * Runs the step that packs the user home, with only [tools] on the `PATH`.
     * Returns the directory that the step writes to, or `null` when a tool isn't installed.
     */
    private fun packUserHome(parent: java.nio.file.Path, tools: List<String>): java.nio.file.Path? {
        val home = (parent / "gradle-user-home").createDirectories()
        (home / "caches").createDirectories()
        (home / "caches" / "library.jar").writeText("library")
        (home / "daemon").createDirectories()
        (home / "daemon" / "daemon.log").writeText("log")
        java.nio.file.Files.createLink(home / "caches" / "linked.jar", home / "caches" / "library.jar")

        val bin = (parent / "bin").createDirectories()
        val path = System.getenv("PATH").split(java.io.File.pathSeparator).map { Path(it) }
        for (tool in tools) {
            val file = path.map { it / tool }.firstOrNull { it.isExecutable() } ?: return null
            java.nio.file.Files.createSymbolicLink(bin / tool, file)
        }
        val archives = (parent / "archives").createDirectories()
        val script = (parent / "pack.sh").apply {
            writeText(linuxEnvironment.script("Pack Gradle user home (Full)").replace("%system.teamcity.build.tempDir%", "$archives"))
        }
        val process = ProcessBuilder((bin / "bash").toString(), script.toString()).redirectErrorStream(true)
            .apply { environment().clear() }
            .apply { environment()["PATH"] = bin.toString() }
            .apply { environment()["GRADLE_USER_HOME"] = home.toString() }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
        return archives
    }

    /**
     * Runs the step that installs CocoaPods with fake programs on the `PATH`. Each fake program writes its name
     * and arguments to the output. [ruby] is the exit code of the fake Ruby: 0 when the agent can install gems.
     * Returns the exit code and the output, or `null` when a tool isn't installed.
     */
    private fun installCocoapods(parent: java.nio.file.Path, ruby: Int): Pair<Int, String>? {
        val bin = (parent / "bin").createDirectories()
        val path = System.getenv("PATH").split(java.io.File.pathSeparator).map { Path(it) }
        for (tool in listOf("bash", "sh", "mktemp", "uname", "shasum", "tar", "rm", "mkdir", "cat", "chmod")) {
            val file = path.map { it / tool }.firstOrNull { it.isExecutable() } ?: return null
            java.nio.file.Files.createSymbolicLink(bin / tool, file)
        }
        fun fake(name: String, body: String) = (bin / name).apply {
            writeText("#!/bin/sh\necho \"$name $*\"\n$body\n")
            toFile().setExecutable(true)
        }
        fake("ruby", "exit $ruby")
        fake("gem", "exit 0")
        fake("pod", "exit 0")
        // Writes a file that isn't the Ruby archive to the path after `-o`
        fake("curl", "while [ \"$1\" != -o ]; do shift; done; echo fake > \"$2\"")

        val publisher = PublishMacOSNativeToMavenBuild(repo)
        val script = (parent / "cocoapods.sh").apply { writeText(publisher.script("Install Cocoapods")) }
        val temp = (parent / "tmp").createDirectories()
        val process = ProcessBuilder((bin / "bash").toString(), script.toString()).redirectErrorStream(true)
            .apply { environment().clear() }
            .apply { environment()["PATH"] = bin.toString() }
            .apply { environment()["TMPDIR"] = temp.toString() }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    @Test
    fun `agent whose Ruby installs gems gets CocoaPods from its own Ruby`() {
        val parent = createTempDirectory("install-cocoapods")
        try {
            val (exitCode, output) = installCocoapods(parent, ruby = 0) ?: return

            assertEquals(0, exitCode, output)
            assertContains(output, "gem install cocoapods --no-document")
            assertContains(output, "pod --version")
            assertFalse("curl" in output, output)
            assertFalse("setParameter" in output, output)
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    @Test
    fun `agent whose Ruby can't install gems downloads a portable Ruby and checks its checksum`() {
        val parent = createTempDirectory("install-cocoapods")
        try {
            val (exitCode, output) = installCocoapods(parent, ruby = 1) ?: return

            assertFalse("gem install" in output, output)
            assertContains(output, "curl --proto =https")
            assertContains(output, "https://github.com/Homebrew/homebrew-portable-ruby/releases/download/")
            // The fake archive has another checksum, so the step stops before it runs a program of the archive
            assertNotEquals(0, exitCode, output)
            assertFalse("setParameter" in output, output)
            assertEquals(emptyList(), (parent / "tmp").listDirectoryEntries().flatMap { it.listDirectoryEntries() }.filter { it.isDirectory() })
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    /**
     * Runs the step that prepares the signing key with a fake `gpg` on the `PATH`, which writes its arguments
     * to the output. The fake `gpg` fails for the first [failedSends] attempts to send the key.
     * Returns the exit code and the output, or `null` when a tool isn't installed.
     */
    private fun prepareKeys(parent: java.nio.file.Path, failedSends: Int): Pair<Int, String>? {
        val bin = (parent / "bin").createDirectories()
        val path = System.getenv("PATH").split(java.io.File.pathSeparator).map { Path(it) }
        for (tool in listOf("sh", "mkdir", "rm", "sed", "cat")) {
            val file = path.map { it / tool }.firstOrNull { it.isExecutable() } ?: return null
            java.nio.file.Files.createSymbolicLink(bin / tool, file)
        }
        fun fake(name: String, body: String = "") = (bin / name).apply {
            writeText("#!/bin/sh\necho \"$name $*\"\n$body\n")
            toFile().setExecutable(true)
        }
        fake("tty")
        fake("gpgconf")
        val sends = parent / "sends"
        fake(
            "gpg",
            """
            mkdir -p .gnupg
            case "$*" in *--send-keys*)
              echo attempt >> "$sends"
              if [ "$(sed -n '$=' "$sends")" -le $failedSends ]; then exit 2; fi
            esac
            """.trimIndent(),
        )
        val script = (parent / "keys.sh").apply { writeText(PublishJvmToMavenBuild(repo).script("Prepare Keys (Unix)")) }
        val process = ProcessBuilder((bin / "sh").toString(), script.toString()).redirectErrorStream(true)
            .apply { environment().clear() }
            .apply { environment()["PATH"] = bin.toString() }
            .apply { environment()["SIGN_KEY_LOCATION"] = (parent / "keys").toString() }
            .apply { environment()["SIGN_KEY_ID"] = "0xtest" }
            .apply { environment()["SIGN_KEY_PUBLIC"] = "public" }
            .apply { environment()["SIGN_KEY_PRIVATE"] = "private" }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    private val send = "gpg --keyserver hkps://keyserver.ubuntu.com --send-keys 0xtest"

    @Test
    fun `agent with gpg on its PATH imports the keys and keeps its PATH`() {
        val parent = createTempDirectory("prepare-keys")
        try {
            val (exitCode, output) = prepareKeys(parent, failedSends = 0) ?: return

            assertEquals(0, exitCode, output)
            assertEquals(
                listOf("gpg --batch --import keyfile", "gpg --allow-secret-key-import --batch --import keyfile", send),
                output.lines().filter { it.startsWith("gpg ") },
                output,
            )
            assertFalse("setParameter" in output, output)
            assertFalse("brew" in output, output)
            assertFalse((parent / "keys" / "keyfile").exists())
            assertFalse((parent / "keys" / ".gnupg" / "dirmngr.conf").exists())
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    @Test
    fun `key that the keyserver doesn't get is sent again without IPv6`() {
        val parent = createTempDirectory("prepare-keys")
        try {
            val (exitCode, output) = prepareKeys(parent, failedSends = 1) ?: return

            assertEquals(0, exitCode, output)
            assertEquals(listOf(send, "gpgconf --kill dirmngr", send), output.lines().filter { it == send || it.startsWith("gpgconf ") }, output)
            assertEquals("disable-ipv6", (parent / "keys" / ".gnupg" / "dirmngr.conf").readText().trim())
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    @Test
    fun `key step fails when the keyserver doesn't get the key in two attempts`() {
        val parent = createTempDirectory("prepare-keys")
        try {
            val (exitCode, output) = prepareKeys(parent, failedSends = 2) ?: return

            assertNotEquals(0, exitCode, output)
            assertEquals(2, output.lines().count { it == send }, output)
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    private val packTools = listOf("bash", "sh", "find", "cp", "mv", "tar", "rm", "uname")

    @Test
    fun `agent without zstd leaves a copy of the user home for TeamCity to pack`() {
        val parent = createTempDirectory("pack-user-home")
        try {
            val archives = assertNotNull(packUserHome(parent, packTools))
            val copy = archives / "gradle-user-home-full.tar.zst.unpacked"

            assertEquals(listOf(copy.name), archives.listDirectoryEntries().map { it.name })
            assertEquals("library", (copy / "caches" / "library.jar").readText())
            assertEquals("library", (copy / "caches" / "linked.jar").readText())
            assertFalse((copy / "daemon").exists())

            val rules = linuxEnvironment.artifactRules.lines()
            assertTrue("+:%system.teamcity.build.tempDir%/${copy.name}/** => gradle-user-home-full.tar.zst" in rules, "$rules")
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    @Test
    fun `agent with zstd packs the user home itself`() {
        val parent = createTempDirectory("pack-user-home")
        try {
            // Null on a machine without zstd
            val archives = packUserHome(parent, packTools + "zstd") ?: return

            assertEquals(listOf("gradle-user-home-full.tar.zst"), archives.listDirectoryEntries().map { it.name })
            assertTrue((archives / "gradle-user-home-full.tar.zst").fileSize() > 0)
            assertTrue("+:%system.teamcity.build.tempDir%/gradle-user-home-full.tar.zst" in linuxEnvironment.artifactRules.lines())
        } finally {
            parent.toFile().deleteRecursively()
        }
    }

    @Test
    fun `files in the working directory override classpath resources`() {
        val path = Path("scripts/cancel_previous_builds.sh")
        path.parent.createDirectories()
        try {
            path.writeText("echo local-script")

            assertEquals("echo local-script", JvmCompileBuild(repo).script("Cancel Previous Builds"))
        } finally {
            path.deleteIfExists()
            path.parent.deleteIfExists()
        }
    }

    @Test
    fun `signing credentials exclude Maven Central credentials`() {
        val project = Project { params { signingCredentials() } }
        val names = project.params.params.map { it.name }

        assertTrue("env.SIGN_KEY_PRIVATE" in names)
        assertTrue("env.SIGN_KEY_PASSPHRASE" in names)
        assertFalse(names.any { it.contains("mavenCentral") })
    }

    @Test
    fun `signing credentials read the key from parameters of a parent project`() {
        val project = Project { params { signingCredentials() } }
        val values = project.params.params.associate { it.name to it.value }

        assertEquals("%sign.key.id%", values["env.SIGN_KEY_ID"])
        assertEquals("%sign.key.public%", values["env.SIGN_KEY_PUBLIC"])
        assertEquals("%sign.key.passphrase%", values["env.SIGN_KEY_PASSPHRASE"])
        assertEquals("%sign.key.private%", values["env.SIGN_KEY_PRIVATE"])
    }

    @Test
    fun `publishing credentials include signing and Maven Central credentials`() {
        val project = Project { params { publishingCredentials() } }
        val names = project.params.params.map { it.name }

        assertTrue("env.SIGN_KEY_PRIVATE" in names)
        assertTrue("env.ORG_GRADLE_PROJECT_mavenCentralUsername" in names)
        assertTrue("env.ORG_GRADLE_PROJECT_mavenCentralPassword" in names)
    }
}
