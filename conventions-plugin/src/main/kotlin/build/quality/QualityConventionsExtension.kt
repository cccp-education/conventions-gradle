package build.quality

/**
 * CNV-21-4 — the frozen `quality` convention has no per-build knob: the policy
 * lives in [QualityConventionsPlugin] and is identical for every consumer.
 * The extension exists only so a future additive opt-in can be introduced
 * without breaking the DSL contract.
 */
open class QualityConventionsExtension
