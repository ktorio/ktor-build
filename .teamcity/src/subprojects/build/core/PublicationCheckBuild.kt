package subprojects.build.core

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.build.*
import subprojects.build.gradle.*

private const val MACOS_CHECKS_RESOURCE = "MacOSChecks"

/**
 * Checks that the public ABI match the dumps stored in the repository.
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
    }

    useGradleEnvironment(NativeEntry.MacOSArm64, GradleUserHome.Full, repo = repo)
    cancelPreviousBuilds()
    enableRustForRelevantChanges(NativeEntry.MacOSArm64.os)

    steps {
        gradle {
            name = "Check ABI"
            tasks = "checkKotlinAbi"
            gradleParams = "$GradleParams"
            jdkHome = Env.JDK_LTS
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
