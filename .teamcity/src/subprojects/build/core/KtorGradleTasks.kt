package subprojects.build.core

import dsl.scriptFile
import jetbrains.buildServer.configs.kotlin.BuildType
import jetbrains.buildServer.configs.kotlin.buildSteps.script

internal const val KTOR_ABI_CHECK_TASK = "ktor.abiCheckTask"
internal const val KTOR_CLIENT_AUTH_PROJECT = "ktor.clientAuthProject"

/** Selects task names for the PR target, falling back to the branch of a regular build. */
internal fun BuildType.useBranchAwareKtorTasks() {
    params {
        // The PR feature supplies this parameter only for pull request builds.
        param("teamcity.pullRequest.targetBranch", "")
        param("env.KTOR_BUILD_BRANCH", "%teamcity.build.branch%")
        param("env.KTOR_PR_TARGET_BRANCH", "%teamcity.pullRequest.targetBranch%")
        param(KTOR_ABI_CHECK_TASK, "checkKotlinAbi")
        param(KTOR_CLIENT_AUTH_PROJECT, ":ktor-client-auth")
    }

    steps {
        script {
            name = "Select Ktor Gradle tasks"
            scriptFile("select_ktor_gradle_tasks.sh")
        }
    }
}
