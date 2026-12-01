plugins {
    alias(libs.plugins.buildconfig) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.plugin.compose) apply false
    alias(libs.plugins.kotlin.plugin.serialization) apply false
}

// The patch number of the version is the number of commits that the current one comes after in the history, as KaTTY's: each commit of a branch has
// its own, greater than the one before, and it stays a number, which the version of a macOS bundle must be. It is 0 outside a git checkout, and a
// shallow clone counts only what it fetched: a build that is distributed needs the whole history.
val commitsBefore = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { (it.trim().toIntOrNull() ?: 1) - 1 }

// A working tree with changes that are not committed (modified, staged or new files that git does not ignore) is the next commit: its patch number
// is one more, so that a build before the commit and one after it have the same version. What changes inside the jcef submodule is not a change of
// this repository (its build writes there); moving it to another commit is. A value source, whose result only is what the configuration cache
// compares: editing a file that was already changed does not make it miss, only a tree that becomes clean or dirty does. Not `sh -c`, which
// Windows does not have.
abstract class UncommittedChanges : ValueSource<Boolean, ValueSourceParameters.None> {
    @get:javax.inject.Inject
    abstract val exec: ExecOperations

    override fun obtain(): Boolean {
        val output = java.io.ByteArrayOutputStream()
        val result = exec.exec {
            commandLine("git", "status", "--porcelain", "--ignore-submodules=dirty")
            standardOutput = output
            errorOutput = java.io.OutputStream.nullOutputStream()
            isIgnoreExitValue = true
        }
        return result.exitValue == 0 && output.toString().isNotBlank()
    }
}

val uncommitted = providers.of(UncommittedChanges::class.java) {}

allprojects {
    group = "app.kash"
    // macOS does not accept a bundle version whose first number is 0.
    version = "1.0.${commitsBefore.get() + if (uncommitted.get()) 1 else 0}"
}
