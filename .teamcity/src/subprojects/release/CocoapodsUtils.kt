package subprojects.release

import dsl.*
import jetbrains.buildServer.configs.kotlin.*
import jetbrains.buildServer.configs.kotlin.buildSteps.*

/**
 * Installs CocoaPods for the next steps of the build. The agent needs no Homebrew and no `sudo`:
 * when its Ruby can't install gems, the step uses a portable Ruby from the temporary directory of the build.
 */
fun BuildSteps.installCocoapods() {
    script {
        name = "Install Cocoapods"
        scriptFile("install_cocoapods.sh")
    }
}
