package subprojects.plugins

import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import jetbrains.buildServer.configs.kotlin.triggers.finishBuildTrigger
import jetbrains.buildServer.configs.kotlin.vcs.GitVcsRoot
import subprojects.*
import subprojects.Agents.OS
import subprojects.build.*
import subprojects.release.*
import subprojects.release.publishing.*

private const val PublishPluginsToPluginPortal = ":ktor-gradle-plugin:publishPlugins"
private const val PublishPluginsToSpace = ":ktor-gradle-plugin:publish"
private const val NestedBuildGradleParams = "-p ktor-build-plugins -Pktorbuild.kotlinVersion=2.5.0"
private val WaitForKtorMavenArtifacts = BuildType {
    id("Ktor_KtorPublish_WaitForMavenArtifacts")
    name = "Wait for Maven artifacts"
}

object ProjectGradlePlugin : Project({
    id("ProjectKtorGradlePlugin")
    name = "Ktor Gradle Plugin"
    description = "Publish Ktor Gradle Plugin"

    subProject(ProjectKtorGradlePluginLegacy)

    params {
        defaultGradleParams()
        password("env.PUBLISHING_USER", value = "%space.packages.user%")
        password("env.PUBLISHING_PASSWORD", value = "%space.packages.secret%")
        param("env.PUBLISHING_URL", value = "%space.packages.url%")
        param("env.BUILD_NUMBER", value = "%build.counter%")
        param("env.GIT_BRANCH", value = "%teamcity.build.branch%")
    }

    publishToPluginPortal(
        id = "PublishGradlePlugin",
        name = "Build and publish Ktor Gradle Plugin EAP to Gradle Plugin Portal",
        gradleParams = "$NestedBuildGradleParams -PeapVersion=%build.counter%",
    )

    val releasePlugin = publishToPluginPortal(
        id = "PublishGradlePluginRelease",
        name = "Build and publish Ktor Gradle Plugin Release to Gradle Plugin Portal",
        gradleParams = "$NestedBuildGradleParams -PreleaseVersion=%dep.Ktor_KtorPublish_WaitForMavenArtifacts.releaseVersion%",
    )

    releasePlugin.dependencies {
        snapshot(WaitForKtorMavenArtifacts) {
            onDependencyFailure = FailureAction.FAIL_TO_START
            onDependencyCancel = FailureAction.CANCEL
            reuseBuilds = ReuseBuilds.SUCCESSFUL
        }
    }

    releasePlugin.triggers {
        finishBuildTrigger {
            buildType = "Ktor_KtorPublish_WaitForMavenArtifacts"
            successfulOnly = true
            branchFilter = "${BranchFilter.DefaultBranch}\n${BranchFilter.ReleaseBranches}"
        }
    }

    publishToPluginPortal(
        id = "PublishGradlePluginBeta",
        name = "Build and publish Ktor Gradle Plugin Beta to Gradle Plugin Portal",
        gradleParams = "$NestedBuildGradleParams -PeapVersion=%build.counter%",
    )

    buildType {
        id("PublishGradleEAPPlugin")
        name = "Build and publish Ktor Gradle EAP Plugin to Space Packages"

        vcs {
            root(VCSCore)
        }

        requirements {
            agent(OS.Linux, hardwareCapacity = Agents.ANY)
        }

        triggers {
            weeklyEapBranchesTrigger()
        }

        steps {
            gradle {
                name = "Stage Ktor test dependencies to Maven Local"
                tasks = "publishJvmAndCommonPublications"
                gradleParams = "-Dktorbuild.publishToMavenLocal=true"
                jdkHome = Env.JDK_LTS
            }
            gradle {
                name = "Publish to Space Packages"
                tasks = PublishPluginsToSpace
                gradleParams = "$NestedBuildGradleParams -Pspace -PeapVersion=%build.counter%"
                jdkHome = Env.JDK_LTS
            }
        }
    }

    buildType {
        id("TestGradlePlugin")
        name = "Test Ktor Gradle Plugin"

        vcs {
            root(VCSCore)
        }

        params {
            param("env.PUBLISHING_URL", value = "")
        }

        requirements {
            agent(OS.Linux, hardwareCapacity = Agents.ANY)
        }

        triggers {
            onChangeDefaultOrPullRequest()
        }

        features {
            githubCommitStatusPublisher()
        }

        checkKtorReleased()

        steps {
            gradle {
                name = "Publish Ktor test dependencies to Maven Local"
                tasks = "publishJvmAndCommonPublications"
                gradleParams = "-Dktorbuild.publishToMavenLocal=true"
                jdkHome = Env.JDK_LTS
            }
            gradle {
                name = "Run nested plugin test matrix"
                tasks = ":ktor-compiler-plugin:allTests :ktor-gradle-plugin:test :ktor-gradle-plugin:allVersionedFunctionalTests"
                gradleParams = NestedBuildGradleParams
                jdkHome = Env.JDK_LTS
                whenKtorReleased()
            }
        }
    }
})

private object ProjectKtorGradlePluginLegacy : Project({
    id("ProjectKtorGradlePluginLegacy")
    name = "Legacy (ktor-build-plugins)"

    publishToPluginPortal(
        id = "PublishGradlePluginLegacy",
        name = "Build and publish Ktor Gradle Plugin EAP to Gradle Plugin Portal",
        vcsRoot = VCSKtorBuildPlugins,
        publishTask = ":plugin:publishPlugins",
        nestedBuildGradleParams = null,
        shouldStageKtorTestDependencies = false,
        gradleParams = "-PversionSuffix=eap-%build.counter%",
    )

    publishToPluginPortal(
        id = "PublishGradlePluginReleaseLegacy",
        name = "Build and publish Ktor Gradle Plugin Release to Gradle Plugin Portal",
        vcsRoot = VCSKtorBuildPlugins,
        publishTask = ":plugin:publishPlugins",
        nestedBuildGradleParams = null,
        shouldStageKtorTestDependencies = false,
    )

    publishToPluginPortal(
        id = "PublishGradlePluginBetaLegacy",
        name = "Build and publish Ktor Gradle Plugin Beta to Gradle Plugin Portal",
        vcsRoot = VCSKtorBuildPlugins,
        publishTask = ":plugin:publishPlugins",
        nestedBuildGradleParams = null,
        shouldStageKtorTestDependencies = false,
        gradleParams = "-PversionSuffix=beta-%build.counter%",
    )

    buildType {
        id("PublishGradleEAPPluginLegacy")
        name = "Build and publish Ktor Gradle EAP Plugin to Space Packages"

        vcs {
            root(VCSKtorBuildPlugins)
        }

        requirements {
            agent(OS.Linux, hardwareCapacity = Agents.ANY)
        }

        steps {
            gradle {
                name = "Publish to Space Packages"
                tasks = ":plugin:publish"
                gradleParams = "-Pspace -PversionSuffix=eap-%build.counter%"
                jdkHome = Env.JDK_LTS
            }
        }
    }
})

private fun Project.publishToPluginPortal(
    id: String,
    name: String,
    vcsRoot: GitVcsRoot = VCSCore,
    publishTask: String = PublishPluginsToPluginPortal,
    nestedBuildGradleParams: String? = NestedBuildGradleParams,
    shouldStageKtorTestDependencies: Boolean = true,
    gradleParams: String? = null,
): BuildType = buildType {
    id(id)
    this.name = name

    vcs {
        root(vcsRoot)
    }

    requirements {
        agent(OS.Linux, hardwareCapacity = Agents.ANY)
    }

    params {
        publishingCredentials()
    }

    steps {
        if (shouldStageKtorTestDependencies) {
            gradle {
                this.name = "Stage Ktor test dependencies to Maven Local"
                tasks = "publishJvmAndCommonPublications"
                this.gradleParams = "-Dktorbuild.publishToMavenLocal=true"
                jdkHome = Env.JDK_LTS
            }
        }
        prepareKeyFile(OS.Linux.name)
        gradle {
            this.name = "Publish"
            tasks = publishTask
            this.gradleParams = listOfNotNull(
                nestedBuildGradleParams,
                gradleParams,
                GPG_DEFAULT_GRADLE_ARGS,
                "--no-configuration-cache",
                "--info",
                "--stacktrace",
            ).joinToString(" ")
            jdkHome = Env.JDK_LTS
        }
        cleanupKeyFile(OS.Linux.name)
    }
}
