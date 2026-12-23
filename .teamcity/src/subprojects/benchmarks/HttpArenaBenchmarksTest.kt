package subprojects.benchmarks

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*

fun Project.HttpArenaBenchmarksTest() {
    buildType {
        id("HttpArenaBenchmarks")
        name = "HttpArena Benchmarks"

        vcs {
            root(VCSHttpArenaBenchmarks)
            checkoutMode = CheckoutMode.ON_AGENT
        }

        artifactRules = "+:results => results.zip"

        steps {
            setupArenaHost()

            script {
                name = "Run HttpArena benchmark"
                // Assigns CPU counts.  This might not be necessary anymore...
                scriptContent = bashScript("""
                    # Tests are intentionally unquoted so that several can be passed space-separated; empty runs all
                    ./scripts/benchmark.sh "${'$'}HTTPARENA_FRAMEWORK" ${'$'}HTTPARENA_TESTS --save
                """)
            }
        }

        configureArenaParameters()

        params {
            text(
                name = "httparena.tests",
                value = "",
                description = "Space-separated benchmark tests to run (e.g. baseline). Leave empty to run all benchmarks",
                allowEmpty = true,
            )
            param("env.HTTPARENA_TESTS", "%httparena.tests%")
            param("env.RUNS", "5")
            param("env.COOLDOWN_TEST", "3")
            param("env.COOLDOWN_RUN", "3")
        }
    }
}
