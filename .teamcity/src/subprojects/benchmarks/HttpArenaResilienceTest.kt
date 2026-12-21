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

        configureArenaParameters()
    }
}
