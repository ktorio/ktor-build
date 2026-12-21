package subprojects.benchmarks

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.Agents.EXTRA_LARGE

fun Project.HttpArenaComplianceTest() {
    buildType {
        id("HttpArenaCompliance")
        name = "HttpArena Compliance"

        vcs {
            root(VCSHttpArenaBenchmarks)
            checkoutMode = CheckoutMode.ON_AGENT
        }

        artifactRules = "+:results => results.zip"

        steps {
            setupArenaHost()

            script {
                name = "Run HttpArena compliance tests"
                scriptContent = bashScript("""
                    ./scripts/spec.sh "${'$'}HTTPARENA_FRAMEWORK" --save
                """)
            }
        }

        configureArenaParameters()
    }
}
