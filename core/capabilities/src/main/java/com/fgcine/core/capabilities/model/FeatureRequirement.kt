package com.fgcine.core.capabilities.model

import kotlinx.serialization.Serializable

@Serializable
enum class FeatureLevel(val icon: String, val label: String) {
    DISPONIVEL("✅", "Disponível"),
    LIMITADO("⚠️", "Limitado"),
    INDISPONIVEL("❌", "Indisponível"),
}

@Serializable
data class FeatureVerdict(
    val id: String,
    val name: String,
    val section: String,
    val level: FeatureLevel,
    val reason: String,
)

/** Uma capacidade de que um recurso depende. Devolve o nível e o porquê, sempre em português. */
class FeatureRequirement(
    val capability: String,
    private val check: (DeviceProfile) -> Result,
) {
    data class Result(val level: FeatureLevel, val reason: String)

    fun evaluate(profile: DeviceProfile): Result = check(profile)
}

/** Um recurso da especificação e as capacidades de que ele depende. O pior requisito decide o nível. */
class Feature(
    val id: String,
    val name: String,
    val section: String,
    val requirements: List<FeatureRequirement>,
) {
    fun evaluate(profile: DeviceProfile): FeatureVerdict {
        val results = requirements.map { it.evaluate(profile) }
        val worst = results.maxOfOrNull { it.level.ordinal }?.let { FeatureLevel.entries[it] } ?: FeatureLevel.DISPONIVEL
        val reasons = results
            .filter { it.level == worst }
            .map { it.reason }
            .filter { it.isNotBlank() }
            .distinct()
        return FeatureVerdict(id, name, section, worst, reasons.joinToString(" "))
    }
}

internal fun ok(reason: String = "") = FeatureRequirement.Result(FeatureLevel.DISPONIVEL, reason)
internal fun limited(reason: String) = FeatureRequirement.Result(FeatureLevel.LIMITADO, reason)
internal fun no(reason: String) = FeatureRequirement.Result(FeatureLevel.INDISPONIVEL, reason)
