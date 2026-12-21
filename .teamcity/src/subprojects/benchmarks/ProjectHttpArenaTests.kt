package subprojects.benchmarks

import dsl.aptInstall
import dsl.bashScript
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.Agents.EXTRA_LARGE
import subprojects.build.gradle.installCacheRedirectorStep

object ProjectHttpArenaTests : Project({
    id("ProjectKtorHttpArenaBenchmarks")
    name = "HttpArena"

    vcsRoot(VCSHttpArenaBenchmarks)

    HttpArenaBenchmarksTest()
    HttpArenaComplianceTest()
    HttpArenaResilienceTest()
})

internal fun BuildSteps.setupArenaHost() {
    aptInstall("openssl", "libssl-dev", name = "Ensure OpenSSL is installed")
    script {
        name = "Check host tools"
        scriptContent = bashScript("""
            missing=0
            for tool in docker python3 curl sudo sysctl taskset cpupower xargs; do
                command -v ${'$'}tool >/dev/null 2>&1 || { echo "Missing required tool on agent: ${'$'}tool"; missing=1; }
            done
            exit ${'$'}missing
        """)
    }
    // Gradle runs inside docker build, so the agent's init script is copied into the Docker build context
    step(installCacheRedirectorStep())
    script {
        name = "Copy cache-redirector configuration into Docker build context"
        scriptContent = bashScript("""
                    dest=./frameworks/"${'$'}HTTPARENA_FRAMEWORK"/.cache-redirector
                    mkdir -p "${'$'}dest"
                    cp "${'$'}{GRADLE_USER_HOME:-${'$'}HOME/.gradle}/init.d/cache-redirector.init.gradle.kts" "${'$'}dest/"
                """)
    }
}

internal fun BuildType.configureArenaParameters() {
    dependencies {
        benchmarksSnapshotBuildDependency()
    }

    failureConditions {
        executionTimeoutMin = 120
    }

    params {
        text(
            name = "httparena.framework",
            value = "ktor-tuned",
            description = "Framework to benchmark",
            allowEmpty = false,
        )
        // Overrides ktor.branch of the shared Ktor build, which checks out this branch before building.
        // The value is set directly (not via a %reference%), so no unresolved reference reaches the dependency.
        text(
            name = "reverse.dep.${BuildKtorForBenchmarks.id}.ktor.branch",
            value = "",
            label = "Ktor branch",
            description = "Ktor branch to build and benchmark (e.g. main, release/3.x, my-feature). Empty uses the default branch",
            allowEmpty = true,
        )
        param("env.HTTPARENA_FRAMEWORK", "%httparena.framework%")
        // Passed to `docker build`: the Ktor version to build against, and the local Maven repository (with the
        // artifacts built by the dependency) as the `m2repo` named build context
        param(
            "env.FRAMEWORK_BUILD_ARGS",
            "--build-arg ENABLE_JFR=true " +
                "--build-arg KTOR_VERSION=${BuildKtorForBenchmarks.depParamRefs.buildNumber.ref} " +
                "--build-context m2repo=$MAVEN_LOCAL_PATH"
        )

        // GCANNON_CPUS and the thread counts are computed in the run step from the CPUs Docker reports
        param("env.LOADGEN_DOCKER", "true")
    }

    requirements {
        agent(
            os = Agents.OS.Linux,
            hardwareCapacity = EXTRA_LARGE
        )
        exists("docker.server.version")
    }
}
