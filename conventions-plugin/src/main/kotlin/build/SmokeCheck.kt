package build

/**
 * GBL-019 — one asserted property of a deliverable, recorded by a
 * `@Tag("smoke")` test.
 *
 * `id` is the stable name of the property (`pdf-pages`, `mp4-duration`…), so two
 * runs are comparable. A blank id or a duplicate id is a programming error: the
 * report must never hide a check behind an identical id.
 */
data class SmokeCheck(
    val id: String,
    val passed: Boolean,
    val detail: String = "",
) {
    init {
        require(id.isNotBlank()) { "SmokeCheck id must not be blank" }
    }
}
