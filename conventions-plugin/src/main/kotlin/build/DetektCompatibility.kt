package build

/**
 * Detekt availability policy (CNV-15.2, revisited for the 1.x -> 2.x upgrade).
 *
 * detekt 2.x requires **JDK 17 or newer** and is built/tested against modern
 * JDKs (25). The former policy hardcoded an upper bound of 22 because detekt
 * 1.23.8's embedded compiler could not target newer bytecode; 2.x removes that
 * limit, so the policy becomes a single lower bound. A pure object keeps the
 * rule explicit, unit-testable and free of Gradle types.
 */
object DetektCompatibility {

    /** Lowest Java major version detekt 2.x supports. */
    const val MIN_SUPPORTED_JAVA_VERSION = 17

    /**
     * @return `true` when detekt 2.x can run on [javaVersion] (`java.version`
     *   format, e.g. `17.0.9`, `25.0.5`, `1.8.0_402`). An unparsable value is
     *   treated as unsupported (safer: skip detekt instead of failing the build).
     */
    fun supports(javaVersion: String): Boolean {
        val major = javaVersion
            .substringBefore('.')
            .substringBefore('-')
            .toIntOrNull()
            ?: return false
        return major >= MIN_SUPPORTED_JAVA_VERSION
    }

    /** Human-readable diagnostic used by the lint plugin warning. */
    fun diagnostic(javaVersion: String): String =
        "detekt 2.x requires JVM >= $MIN_SUPPORTED_JAVA_VERSION (current: $javaVersion) — skipped."
}
