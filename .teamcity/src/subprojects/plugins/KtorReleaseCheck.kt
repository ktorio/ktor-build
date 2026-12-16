package subprojects.plugins

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*

/** Set to the Ktor version from the version catalog if it isn't released yet. */
private const val UnreleasedKtorVersion = "ktor.unreleasedVersion"

/** Checks whether the catalog's Ktor version is on Maven Central. Call it before adding other steps. */
internal fun BuildType.checkKtorReleased() {
    params {
        param(UnreleasedKtorVersion, "")
    }

    steps {
        script {
            name = "Check Ktor is released"
            scriptFile(
                "check_ktor_released.sh",
                suffix = "check_ktor_released '$UnreleasedKtorVersion' gradle/libs.versions.toml 'https://repo1.maven.org/maven2'",
            )
        }
    }
}

/** Skips the step if [checkKtorReleased] found that Ktor isn't released yet. */
internal fun BuildStep.whenKtorReleased() {
    conditions { equals(UnreleasedKtorVersion, "") }
}
