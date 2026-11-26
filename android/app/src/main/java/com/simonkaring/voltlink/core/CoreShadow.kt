package com.simonkaring.voltlink.core

import com.simonkaring.voltlink.BuildConfig

/**
 * Shadow comparison against the shared Rust core (voltlink-core) during its rollout.
 *
 * Debug builds run the Rust implementation next to the Kotlin one and report any
 * disagreement; the Kotlin result stays authoritative. Release builds never call Rust.
 * Reports go to stderr (logcat tag `System.err`) so JVM unit tests need no Log mock:
 * `adb logcat | grep CoreShadow`. Turn every reported input into a `core/fixtures` case.
 */
object CoreShadow {
    fun <T> compare(name: String, input: String, native: T, rust: () -> T) {
        if (!BuildConfig.DEBUG) return
        val shadow = runCatching(rust).getOrElse {
            System.err.println("CoreShadow $name failed for input=${input.quoted()}: $it")
            return
        }
        if (shadow != native) {
            System.err.println("CoreShadow $name mismatch input=${input.quoted()} native=$native rust=$shadow")
        }
    }

    private fun String.quoted() = "\"" + replace("\r", "\\r").replace("\n", "\\n") + "\""
}
