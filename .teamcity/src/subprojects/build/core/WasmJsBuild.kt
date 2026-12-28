package subprojects.build.core

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.build.*
import subprojects.build.gradle.*

class WasmJsBuild(
    private val jsEntry: JSEntry,
    private val repo: KtorRepository = Core,
) : BuildType({
    id(repo.id("KtorMatrixWasmJs_${jsEntry.name}".toId()))
    name = repo.name("WasmJS on ${jsEntry.name}")
    val artifactsToPublish = formatArtifacts(
        "+:**/build/**/*.jar",
        "+:**/build/**/yarn.lock",
    )
    artifactRules = formatArtifacts(artifactsToPublish, junitReportArtifact, memoryReportArtifact, testServerArtifact)

    vcs {
        root(repo.vcsRoot)
    }

    params {
        extraGradleParams()
    }

    useGradleEnvironment(Agents.OS.Linux, GradleUserHome.Light, repo = repo)
    cancelPreviousBuilds()

    runInContainer(jsEntry)
    useBranchAwareKtorTasks()

    steps {
        val commonGradleParams = "--info $GradleParams"

        // Compile separately to not run Kotlin daemon and browsers at the same time
        gradle {
            name = "Compile Wasm Js tests"
            tasks = "wasmJsTestTestDevelopmentExecutableCompileSync"
            gradleParams = commonGradleParams
        }
        gradle {
            name = "Test Wasm Js"
            tasks = "cleanWasmJsTest wasmJsTest -x%$KTOR_CLIENT_AUTH_PROJECT%:wasmJsBrowserTest"
            gradleParams = "--continue -Penable-js-tests $commonGradleParams"
        }
    }

    defaultBuildFeatures()
})
