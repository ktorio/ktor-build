package subprojects.testmetadata

import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*
import subprojects.*
import subprojects.Agents.OS
import subprojects.VCSKtorTestMetadata
import subprojects.build.*

/**
 * Builds the `ktor-test-metadata` compiler plugin (tags `@Flaky` and other annotated tests, turning a
 * tag selection into test-task filters for Ktor's own flaky-test infrastructure) and publishes its
 * three modules (`compiler-plugin`, `gradle-plugin`, `plugin-annotations`) to the private Space Maven
 * registry Ktor itself resolves them from. See `ktor`'s `FlakyTestsConfig.kt` / `libs.versions.toml`
 * for the consuming side.
 */
object ProjectKtorTestMetadata : Project({
    id("ProjectKtorTestMetadata")
    name = "Ktor Test Metadata"
    description = "Build and publish the Ktor Test Metadata compiler plugin"

    buildType(TestKtorTestMetadata)
    buildType(PublishKtorTestMetadata)
})

object TestKtorTestMetadata : BuildType({
    id("TestKtorTestMetadata")
    name = "Test Ktor Test Metadata"

    vcs {
        root(VCSKtorTestMetadata)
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

    steps {
        gradle {
            name = "Build"
            tasks = "build"
            jdkHome = Env.JDK_LTS
        }
    }
})

object PublishKtorTestMetadata : BuildType({
    id("PublishKtorTestMetadata")
    name = "Publish Ktor Test Metadata to Space Packages"
    description = "Manually triggered: publishes the current commit's version to Space. " +
        "Bump the version in devkit.settings.gradle.kts first for a new release."

    vcs {
        root(VCSKtorTestMetadata)
    }

    requirements {
        agent(OS.Linux, hardwareCapacity = Agents.ANY)
    }

    params {
        password("env.ORG_GRADLE_PROJECT_spaceUsername", value = "%space.packages.user%")
        password("env.ORG_GRADLE_PROJECT_spaceToken", value = "%space.packages.secret%")
    }

    steps {
        publishModule("compiler-plugin")
        publishModule("gradle-plugin")
        publishModule("plugin-annotations")
    }
})

private fun BuildSteps.publishModule(module: String) {
    gradle {
        name = "Publish $module"
        tasks = "publish"
        gradleParams = "--project-dir $module"
        jdkHome = Env.JDK_LTS
    }
}
