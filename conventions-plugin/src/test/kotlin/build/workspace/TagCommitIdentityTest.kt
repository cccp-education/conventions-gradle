package build.workspace

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** GBL-026 US-1 — the lock ref must be the dereferenced tagged commit. */
class TagCommitIdentityTest {
    private val tagObject = "a".repeat(40)
    private val commit = "b".repeat(40)

    private fun lock(
        tag: String = "v0.0.1",
        ref: String = commit,
    ) = """
        version: 1
        train: t1
        artifacts:
          a:
            layer: N0
            coordinate: education.cccp:a:0.0.1
            tag: $tag
            ref: $ref
        """.trimIndent() + "\n"

    @Test
    fun `an annotated tag resolves to its dereferenced commit`() {
        val remote =
            "$tagObject\trefs/tags/v0.0.1\n" +
                "$commit\trefs/tags/v0.0.1^{}\n"

        assertEquals(mapOf("v0.0.1" to commit), TagCommitIdentity.parseRemoteTags(remote))
        assertTrue(TagCommitIdentity.verify(lock(), TagCommitIdentity.parseRemoteTags(remote)).isEmpty())
    }

    @Test
    fun `a lightweight tag keeps its only commit`() {
        val remote = "$commit\trefs/tags/v0.0.1\n"

        assertEquals(mapOf("v0.0.1" to commit), TagCommitIdentity.parseRemoteTags(remote))
        assertTrue(TagCommitIdentity.verify(lock(), TagCommitIdentity.parseRemoteTags(remote)).isEmpty())
    }

    @Test
    fun `the dereferenced line wins even if the tag object line comes last`() {
        val remote =
            "$commit\trefs/tags/v0.0.1^{}\n" +
                "$tagObject\trefs/tags/v0.0.1\n"

        assertEquals(mapOf("v0.0.1" to commit), TagCommitIdentity.parseRemoteTags(remote))
    }

    @Test
    fun `non-tag refs and blank lines are ignored`() {
        val remote =
            "c".repeat(40) + "\tHEAD\n" +
                "\n" +
                "$commit\trefs/heads/main\n"

        assertTrue(TagCommitIdentity.parseRemoteTags(remote).isEmpty())
    }

    @Test
    fun `a moved tag is a finding`() {
        val remote = "$commit\trefs/tags/v0.0.1^{}\n"
        val findings = TagCommitIdentity.verify(lock(ref = "d".repeat(40)), TagCommitIdentity.parseRemoteTags(remote))

        assertTrue(findings.single().contains("points to $commit"), findings.toString())
        assertTrue(findings.single().contains("lock ref is ${"d".repeat(40)}"), findings.toString())
    }

    @Test
    fun `a missing tag is a finding`() {
        val findings = TagCommitIdentity.verify(lock(), emptyMap())

        assertEquals(listOf("'a': tag 'v0.0.1' is not pushed"), findings)
    }

    @Test
    fun `an unresolved ref is a finding`() {
        val findings = TagCommitIdentity.verify(lock(ref = "to-resolve"), emptyMap())

        assertEquals(listOf("'a': ref is still 'to-resolve'"), findings)
    }

    @Test
    fun `the comparison is case insensitive`() {
        val findings =
            TagCommitIdentity.verify(
                lock(ref = commit.uppercase()),
                TagCommitIdentity.parseRemoteTags("$commit\trefs/tags/v0.0.1\n"),
            )

        assertTrue(findings.isEmpty(), findings.toString())
    }

    @Test
    fun `the lock parser reads several artefacts and defaults a missing ref`() {
        val lock =
            """
            version: 1
            artifacts:
              a:
                tag: v0.0.1
                ref: ${"a".repeat(40)}
              b:
                tag: v0.0.2
            """.trimIndent() + "\n"

        assertEquals(
            listOf(
                TagCommitIdentity.LockEntry("a", "v0.0.1", "a".repeat(40)),
                TagCommitIdentity.LockEntry("b", "v0.0.2", "to-resolve"),
            ),
            TagCommitIdentity.parseLock(lock),
        )
    }
}
