package dsl

import jetbrains.buildServer.configs.kotlin.*

/** Sets [BuildType.artifactRules] from the rules declared in [configure]. */
internal fun BuildType.artifactRules(configure: ArtifactRulesScope.() -> Unit) {
    artifactRules = ArtifactRulesScope().apply(configure).format()
}

/**
 * Publishing rules of a build.
 *
 * An exclusion has no destination, so it is not limited to the [destination] it is declared in.
 * TeamCity applies rules in order of appearance, so exclusions are put after all inclusions.
 */
internal class ArtifactRulesScope {
    private val rules = mutableListOf<String>()

    /** Publishes files matching this pattern without a destination. */
    operator fun String.unaryPlus() {
        rules += "+:$this"
    }

    /** Publishes files matching this pattern without a destination. */
    operator fun String.unaryMinus() {
        rules += "-:$this"
    }

    /** Publishes the files matched by [configure] into the [target], an archive or a directory. */
    fun destination(target: String, configure: DestinationScope.() -> Unit) {
        DestinationScope(target).configure()
    }

    fun format() = rules.joinToString("\n")

    inner class DestinationScope(private val target: String) {
        operator fun String.unaryPlus() {
            rules += "+:$this => $target"
        }
    }
}
