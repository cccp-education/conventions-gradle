package build.workspace

/**
 * GBL-022 D22.7 — **the agent proposes, the pilot decides.**
 *
 * The train/bump is never decided by the tooling: `workspaceProposeTrain` and
 * `workspaceNextVersion` only *read* and propose (artifact, current version, next
 * patch, surface status). `workspaceBump` refuses to write unless the pilot
 * confirmed it explicitly (`-Pworkspace.confirmBump=true`).
 */
object WorkspaceProposal {

    data class Line(val alias: String, val current: String, val next: String, val surface: String)

    fun build(versions: Map<String, String>, surfaceStatus: Map<String, String> = emptyMap()): List<Line> =
        versions.toSortedMap().map { (alias, raw) ->
            val current = raw.removePrefix("v")
            Line(
                alias = alias,
                current = current,
                next = WorkspaceVersions.nextPatch(current) ?: "?",
                surface = surfaceStatus[alias] ?: "unknown",
            )
        }

    fun render(lines: List<Line>, reason: String): String =
        buildString {
            appendLine("# Train proposal — nothing has been bumped or published")
            appendLine()
            appendLine("> The agent proposes; **the pilot decides**. No version was written.")
            appendLine("> To proceed: `./gradlew workspaceBump -Pworkspace.bump=<aliases> -Pworkspace.confirmBump=true -Pworkspace.releaseReason=\"…\"`")
            appendLine("> Then: `workspaceTrainPlan`, publish, `awaitPropagation`, catalogue.")
            if (reason.isNotBlank()) {
                appendLine()
                appendLine("Reason given: $reason")
            }
            appendLine()
            appendLine("| artefact | current | proposed | surface |")
            appendLine("|---|---|---|---|")
            lines.forEach { appendLine("| ${it.alias} | ${it.current} | ${it.next} | ${it.surface} |") }
        }

    /** `null` when the bump is allowed, otherwise the refusal message. */
    fun bumpRefusal(confirm: Boolean): String? =
        if (confirm) {
            null
        } else {
            "workspaceBump is a decision, not a suggestion: pass -Pworkspace.confirmBump=true " +
                "(propose first with workspaceProposeTrain). No agent may decide a bump."
        }
}
