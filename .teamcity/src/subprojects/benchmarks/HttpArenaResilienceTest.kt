package subprojects.benchmarks

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.Agents.EXTRA_LARGE
import subprojects.build.gradle.installCacheRedirectorStep

fun Project.HttpArenaResilienceTest() {
    buildType {
        id("HttpArenaResilience")
        name = "HttpArena Resilience"

        vcs {
            root(VCSHttpArenaBenchmarks)
            checkoutMode = CheckoutMode.ON_AGENT
        }

        artifactRules = "+:results => results.zip"

        steps {
            setupArenaHost()

            script {
                name = "Run HttpArena resilience tests"
                scriptContent = bashScript("""
                    ./scripts/resilience.sh "${'$'}HTTPARENA_FRAMEWORK" --save
                """)
            }
        }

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
        }

        requirements {
            agent(
                os = Agents.OS.Linux,
                hardwareCapacity = EXTRA_LARGE
            )
            exists("docker.server.version")
        }
    }
}
