package subprojects.build.core

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.build.*
import subprojects.build.gradle.*

private const val MACOS_CHECKS_RESOURCE = "MacOSChecks"
private const val ARTIFACTS_CHECK_SUPPORTED = "artifacts_check.supported"

/**
 * Checks that the public ABI and the list of published artifacts match the dumps stored in the repository.
 *
 * Runs on macOS as the result is complete only there: Apple targets are not available on other hosts.
 * A project with this build, or its parent, should declare [macOSChecksResource].
 */
class PublicationCheckBuild(private val repo: KtorRepository) : BuildType({
    id(repo.id("PublicationCheck".toId()))
    name = repo.name("Check Publication")
    artifactRules = formatArtifacts(memoryReportArtifact)

    vcs {
        root(repo.vcsRoot)
    }

    params {
        extraGradleParams()
        param(ARTIFACTS_CHECK_SUPPORTED, "false")
    }

    useGradleEnvironment(NativeEntry.MacOSArm64, GradleUserHome.Full, repo = repo)
    cancelPreviousBuilds()
    enableRustForRelevantChanges(NativeEntry.MacOSArm64.os)
    useBranchAwareKtorTasks()

    steps {
        gradle {
            name = "Check ABI"
            tasks = "%$KTOR_ABI_CHECK_TASK%"
            gradleParams = "$GradleParams"
            jdkHome = Env.JDK_LTS
        }

        // TODO: Remove when all the built branches have artifact dumps
        script {
            name = "Check for artifact dumps"
            scriptContent = bashScript(
                """
                if [ -d artifacts ]; then
                    echo "##teamcity[setParameter name='$ARTIFACTS_CHECK_SUPPORTED' value='true']"
                else
                    echo "##teamcity[message text='No artifact dumps in this branch, the artifacts check is skipped' status='WARNING']"
                fi
                """
            )
            executionMode = BuildStep.ExecutionMode.RUN_ON_FAILURE
        }

        gradle {
            name = "Check published artifacts"
            tasks = "checkArtifacts"
            gradleParams = "$GradleParams"
            jdkHome = Env.JDK_LTS

            executionMode = BuildStep.ExecutionMode.RUN_ON_FAILURE
            conditions { equals(ARTIFACTS_CHECK_SUPPORTED, "true") }
        }
    }

    defaultBuildFeatures()

    features {
        sharedResources {
            readLock(MACOS_CHECKS_RESOURCE)
        }
    }
})

/**
 * Declares the resource limiting the number of macOS agents occupied by checks.
 *
 * At most 2 builds run on macOS at the same time, so one agent is always left for tests.
 */
fun ProjectFeatures.macOSChecksResource() {
    sharedResource {
        id = MACOS_CHECKS_RESOURCE
        name = MACOS_CHECKS_RESOURCE
        resourceType = quoted(1)
    }
}
