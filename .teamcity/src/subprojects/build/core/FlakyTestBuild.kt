package subprojects.build.core

import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import jetbrains.buildServer.configs.kotlin.triggers.*
import subprojects.*
import subprojects.Agents.OS
import subprojects.build.*
import subprojects.build.gradle.*

/** Prefix TeamCity prepends to the relative ids declared in this project. */
private const val PROJECT_PREFIX = "Ktor_"

/** Relative TeamCity id of the Linux [CoreFlakyTestBuild]. */
private const val FLAKY_TEST_ID = "KtorCore_FlakyTest"

/**
 * External TeamCity id of the Linux [CoreFlakyTestBuild].
 *
 * The id declared via `id(...)` is relative, while triggers and the REST API need the
 * project-prefixed external id. Kept as a constant so the trigger in [CoreFlakyTestNotifier] and
 * the `quarantine.build.type` parameter read by `collect_quarantine.sh` cannot drift apart.
 */
const val FLAKY_TEST_BUILD_EXTERNAL_ID = PROJECT_PREFIX + FLAKY_TEST_ID

/**
 * Native targets whose quarantined tests can only run on a matching host, so they get a dedicated
 * per-OS flaky build. Linux is covered by [CoreFlakyTestBuild] itself; these add macOS and Windows
 * so a macosArm64- or mingwX64-only flaky test is actually sampled instead of silently going dark.
 */
val QUARANTINE_NATIVE_ENTRIES = listOf(NativeEntry.MacOSArm64, NativeEntry.MingwX64)

/** Relative TeamCity id of the per-OS native flaky build for [entry]. */
private fun nativeFlakyId(entry: NativeEntry): String = "${FLAKY_TEST_ID}_${entry.id}".toId()

/** Project-prefixed external id of the per-OS native flaky build for [entry]. */
fun nativeFlakyExternalId(entry: NativeEntry): String = PROJECT_PREFIX + nativeFlakyId(entry)

/**
 * External ids of every quarantine build the notifier consolidates: the Linux build plus one per
 * native OS. `collect_quarantine.sh` reads this list (space-joined) and unions their results.
 */
val FLAKY_TEST_BUILD_EXTERNAL_IDS: List<String> =
    listOf(FLAKY_TEST_BUILD_EXTERNAL_ID) + QUARANTINE_NATIVE_ENTRIES.map(::nativeFlakyExternalId)

/** Root-level aggregate task (see `wireFlakyTestAggregationTasks` in `ktor`'s `FlakyTestsConfig.kt`) for [testTask]. */
private fun flakyAggregateTask(testTask: String): String =
    ":flaky" + testTask.replaceFirstChar(Char::uppercase)

// Required for the aggregate tasks to resolve: under `ktor`'s configuration-on-demand, an
// unqualified root task only configures the root project, so the task wouldn't even be registered.
private const val NO_CONFIGURE_ON_DEMAND = "--no-configure-on-demand"

/**
 * Runs the quarantined tests that every other build skips, so they keep producing data instead of
 * going dark.
 *
 * Deliberately excluded from the `KtorCore_All` composite: a quarantined test is expected to fail
 * sometimes, so it must never gate a pull request. It runs on a schedule instead, and each run is
 * one sample of whether the test still flips — which is what [CoreFlakyTestNotifier] reports on.
 *
 * `@io.ktor.test.Flaky` is a TestMetadata-tagged annotation: the TestMetadata compiler plugin tags
 * every test it covers `flaky`, uniformly across JVM, JS, WasmJs and Native, and `-PtestTags.include`
 * selects by that tag on the module's normal test task — there is no separate `flakyTest` task or
 * `_flaky` name convention anymore. Each step below runs [flakyAggregateTask], which runs that task
 * with that selector in every module that applies the plugin.
 *
 * This Linux build covers JVM, JS, WasmJs and linuxX64. macOS and Windows native targets are covered
 * by [CoreNativeFlakyTestBuild] (see [QUARANTINE_NATIVE_ENTRIES]), because Kotlin/Native tests only
 * run on a matching host.
 */
object CoreFlakyTestBuild : BuildType({
    id(FLAKY_TEST_ID)
    name = "Flaky (Quarantined) Tests"
    description = "Runs @Flaky-tagged tests that the regular builds exclude"
    artifactRules = formatArtifacts(junitReportArtifact, memoryReportArtifact, testServerArtifact)

    vcs {
        root(VCSCore)
    }

    params {
        extraGradleParams()
    }

    triggers {
        schedule {
            schedulingPolicy = daily {
                hour = 4
                timezone = "Europe/Moscow"
            }
            branchFilter = BranchFilter.DefaultBranch
            // Sampling flakiness over time is the point, so run even without new commits.
            triggerBuild = always()
            param("revisionRuleBuildBranch", "<default>")
        }
    }

    useGradleEnvironment(OS.Linux, GradleUserHome.Light, configurationCache = false)

    steps {
        gradle {
            name = "Run quarantined tests (JVM)"
            tasks = flakyAggregateTask("jvmTest")
            gradleParams = "-PtestTags.include=flaky $NO_CONFIGURE_ON_DEMAND --continue " +
                "-Ptest.jdk=${JDKEntry.JavaLTS.version} $GradleParams"
            jdkHome = Env.JDK_LTS
            enableStacktrace = true
        }

        gradle {
            name = "Run quarantined tests (JS, WasmJs)"
            tasks = "${flakyAggregateTask("jsNodeTest")} ${flakyAggregateTask("wasmJsNodeTest")}"
            gradleParams = "-PtestTags.include=flaky $NO_CONFIGURE_ON_DEMAND -Penable-js-tests --continue $GradleParams"
            setupDockerForJavaScriptTests(js)
        }

        gradle {
            name = "Run quarantined tests (Native)"
            tasks = flakyAggregateTask("linuxX64Test")
            gradleParams = "-PtestTags.include=flaky $NO_CONFIGURE_ON_DEMAND --continue $GradleParams"
            jdkHome = Env.JDK_LTS
        }
    }

    defaultBuildFeatures()
})

/**
 * Per-OS native quarantine build: runs the `@Flaky`-tagged tests for a single native [entry] on a
 * matching host, so macosArm64/mingwX64 quarantined tests keep producing data (the Linux
 * [CoreFlakyTestBuild] can only run linuxX64). One instance per [QUARANTINE_NATIVE_ENTRIES] entry;
 * [CoreFlakyTestNotifier] consolidates them via [FLAKY_TEST_BUILD_EXTERNAL_IDS].
 */
class CoreNativeFlakyTestBuild(private val entry: NativeEntry) : BuildType({
    id(nativeFlakyId(entry))
    name = "Flaky (Quarantined) Tests ${entry.name} ${entry.arch}"
    description = "Runs @Flaky-tagged ${entry.target} tests that the regular builds exclude"
    artifactRules = formatArtifacts(junitReportArtifact, memoryReportArtifact, testServerArtifact)

    vcs {
        root(VCSCore)
    }

    params {
        extraGradleParams()
    }

    triggers {
        schedule {
            schedulingPolicy = daily {
                hour = 4
                timezone = "Europe/Moscow"
            }
            branchFilter = BranchFilter.DefaultBranch
            triggerBuild = always()
            param("revisionRuleBuildBranch", "<default>")
        }
    }

    useGradleEnvironment(entry, GradleUserHome.Full, configurationCache = false)

    steps {
        if (entry.os == OS.Windows) {
            powerShell {
                name = "Remove git from PATH"
                scriptMode = script {
                    content = """
                        ${'$'}oldPath = [Environment]::GetEnvironmentVariable('Path', 'Machine')
                        ${'$'}newPath = (${'$'}oldPath.Split(';') | Where-Object { ${'$'}_ -ne "C:\Program Files\Git\usr\bin" }) -join ';'
                        [Environment]::SetEnvironmentVariable('Path', ${'$'}newPath, 'Machine')
                    """.trimIndent()
                }
            }
            defineTCPPortRange()
        }

        gradle {
            name = "Run quarantined tests (${entry.targetTask(suffix = "Test")})"
            tasks = flakyAggregateTask(entry.targetTask(suffix = "Test"))
            gradleParams = "-PtestTags.include=flaky $NO_CONFIGURE_ON_DEMAND --continue $GradleParams"
            jdkHome = Env.JDK_LTS
        }
    }

    defaultBuildFeatures()
})
