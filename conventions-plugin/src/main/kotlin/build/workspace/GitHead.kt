package build.workspace

import java.io.File

/**
 * GBL-017 D3 — the commit a working tree currently points at, read **without a
 * process**: `.git/HEAD` (direct SHA or symbolic ref), the ref file, then
 * `.git/packed-refs`. Pure and cheap, so `workspaceAffected` can compare every
 * source with the lock without spawning `git` per repository.
 *
 * Returns `null` when the directory is not a git checkout (the caller then treats
 * the source as affected — conservative, never a silent skip).
 */
object GitHead {

    /** 40-hex commit id pointed by `repoDir`, or `null` when it cannot be resolved. */
    fun read(repoDir: File): String? {
        val git = File(repoDir, ".git")
        if (!git.isDirectory) return null
        val head =
            File(git, "HEAD").takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return null
        if (!head.startsWith("ref:")) return head.takeIf { SHA.matches(it) }
        val ref = head.removePrefix("ref:").trim()
        val refFile = File(git, ref)
        if (refFile.isFile) {
            return refFile.readText().trim().takeIf { SHA.matches(it) }
        }
        val packed = File(git, "packed-refs")
        if (packed.isFile) {
            for (line in packed.readLines()) {
                if (line.isNotBlank() && !line.startsWith("#") && !line.startsWith("^")) {
                    val parts = line.split(" ")
                    if (parts.size == 2 && parts[1] == ref) return parts[0].takeIf { SHA.matches(it) }
                }
            }
        }
        return null
    }

    private val SHA = Regex("^[0-9a-f]{40}$")
}
