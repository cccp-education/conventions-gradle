package build.workspace

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceProfileGuardTest {

    @Test
    fun `source conventions are forbidden in release`() {
        val finding =
            WorkspaceProfileGuard.sourceConventionsViolation(
                WorkspaceProfile.RELEASE,
                "source",
            )

        assertNotNull(finding)
        assertTrue(finding.contains("build.conventions=source is forbidden"), finding)
        assertTrue(finding.contains("release"), finding)
    }

    @Test
    fun `source conventions are allowed in source profiles outside the CI restriction`() {
        assertNull(WorkspaceProfileGuard.sourceConventionsViolation(WorkspaceProfile.LOCAL, "source"))
        assertNull(WorkspaceProfileGuard.sourceConventionsViolation(WorkspaceProfile.CI, "source"))
        assertNull(WorkspaceProfileGuard.sourceConventionsViolation(WorkspaceProfile.CI, "source", ciEnvironment = true))
        assertNull(WorkspaceProfileGuard.sourceConventionsViolation(WorkspaceProfile.LOCAL, " SOURCE "))
    }

    @Test
    fun `source conventions are allowed in CI only with the ci profile`() {
        val finding =
            WorkspaceProfileGuard.sourceConventionsViolation(
                WorkspaceProfile.LOCAL,
                "source",
                ciEnvironment = true,
            )

        assertNotNull(finding)
        assertTrue(finding.contains("forbidden in CI unless workspace.profile=ci"), finding)
    }

    @Test
    fun `non source build conventions are never flagged`() {
        assertNull(WorkspaceProfileGuard.sourceConventionsViolation(WorkspaceProfile.RELEASE, "release"))
        assertNull(WorkspaceProfileGuard.sourceConventionsViolation(WorkspaceProfile.LOCAL, null))
    }

    @Test
    fun `release workspace mode is refused in source profiles`() {
        listOf(WorkspaceProfile.LOCAL, WorkspaceProfile.CI).forEach { profile ->
            val finding = WorkspaceProfileGuard.workspaceModeViolation(profile, "release")

            assertNotNull(finding, profile.id)
            assertTrue(finding.contains("workspace.mode=release requires workspace.profile=release"), finding)
        }
        assertNull(WorkspaceProfileGuard.workspaceModeViolation(WorkspaceProfile.LOCAL, "integration"))
        assertNull(WorkspaceProfileGuard.workspaceModeViolation(WorkspaceProfile.CI, "artifact"))
        assertNull(WorkspaceProfileGuard.workspaceModeViolation(WorkspaceProfile.RELEASE, "release"))
    }

    @Test
    fun `publication tasks are refused outside the release profile`() {
        assertNull(WorkspaceProfileGuard.publicationViolation(WorkspaceProfile.RELEASE, "publishPlugins"))
        listOf(WorkspaceProfile.LOCAL, WorkspaceProfile.CI).forEach { profile ->
            val finding = WorkspaceProfileGuard.publicationViolation(profile, "publishToMavenLocal")

            assertNotNull(finding, profile.id)
            assertTrue(finding.contains("publication is forbidden"), finding)
            assertTrue(finding.contains("workspace.profile=${profile.id}"), finding)
        }
        assertNotNull(WorkspaceProfileGuard.publicationViolation(WorkspaceProfile.LOCAL, ":sub:publish"))
        assertNull(WorkspaceProfileGuard.publicationViolation(WorkspaceProfile.LOCAL, "assemble"))
    }

    @Test
    fun `validate aggregates the profile findings`() {
        assertTrue(
            WorkspaceProfileGuard.validate(
                WorkspaceProfile.LOCAL,
                "release",
                "integration",
            ).isEmpty(),
        )
        assertEquals(
            1,
            WorkspaceProfileGuard.validate(
                WorkspaceProfile.RELEASE,
                "source",
                "release",
            ).size,
        )
        assertEquals(
            1,
            WorkspaceProfileGuard.validate(
                WorkspaceProfile.CI,
                "release",
                "release",
            ).size,
        )
    }
}
