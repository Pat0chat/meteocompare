package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import kotlin.math.abs
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.PrecipitationEvidence

/**
 * Moteur de consensus hiérarchique des conditions météorologiques.
 *
 * Les codes WMO sont des catégories discrètes : un vote plat peut fragmenter
 * une majorité météorologiquement cohérente entre plusieurs sous-types proches
 * (`CLEAR`/`MAINLY_CLEAR`/`PARTLY_CLOUDY`/`OVERCAST`, ou
 * `DRIZZLE`/`RAIN_SHOWERS`/`RAIN`). Ce moteur vote donc du général vers le
 * particulier, avec le même équilibrage par lignée numérique que le consensus
 * V3 des autres variables.
 *
 * Hiérarchie :
 *
 * ROOT
 * ├─ NON_PRECIPITATION
 * │  ├─ SKY -> CLEAR / MAINLY_CLEAR / PARTLY_CLOUDY / OVERCAST
 * │  └─ FOG
 * └─ PRECIPITATION
 *    ├─ LIQUID -> DRIZZLE / RAIN_SHOWERS / RAIN
 *    ├─ FROZEN -> SNOW_SHOWERS / SNOW
 *    ├─ FREEZING_RAIN
 *    └─ THUNDERSTORM
 *
 * La branche SKY peut être affinée par une nébulosité centrale provenant de
 * plusieurs lignées indépendantes. Aucune combinaison de température médiane
 * d'un modèle et de précipitations médianes d'un autre ne devient une condition.
 *
 * Important : le [ForecastConsensus.Vote.percent] retourné reste toujours le
 * pourcentage d'accord sur la feuille WMO brute exacte. La consolidation
 * hiérarchique ne peut donc jamais embellir la convergence affichée.
 */
object WeatherConditionConsensus {

    /** Provenance de la condition centrale agrégée. */
    enum class AggregateSource {
        NATIVE_WMO_CONSENSUS,
        /** Native and independently derived same-model evidence both participate. */
        MIXED_EVIDENCE_CONSENSUS,
        /** Fallback catégoriel déduit des variables du même modèle. */
        DERIVED_MODEL_CONSENSUS,
        SINGLE_NATIVE_WMO,
        NONE
    }

    data class AggregateResolution(
        val vote: ForecastConsensus.Vote<WeatherCondition>,
        val source: AggregateSource
    )

    /** Native evidence has priority within each model, not an exclusive vote across models.
     * All available independent families participate; mixed agreement is not a confidence score.
     */
    @Suppress("UNUSED_PARAMETER") // Legacy medians cannot fabricate a categorical forecast.
    fun resolveAggregate(
        nativeEntries: List<ForecastConsensus.Entry<WeatherCondition>>,
        temperatureCentralC: Double?,
        precipitationCentralMm: Double?,
        cloudCoverPercent: Double?,
        cloudCoverFamilyCount: Int = 0,
        supportModels: Collection<WeatherModel>,
        localWeights: Map<WeatherModel, Double> = emptyMap(),
        derivedEntries: List<ForecastConsensus.Entry<WeatherCondition>> = emptyList(),
        skyLocalWeights: Map<WeatherModel, Double> = emptyMap()
    ): AggregateResolution {
        val native = nativeEntries.filter { it.value != WeatherCondition.UNKNOWN }.distinctBy { it.model }
        val nativeModels = native.map { it.model }.toSet()
        val derived = derivedEntries.filter { it.value != WeatherCondition.UNKNOWN && it.model !in nativeModels }
            .distinctBy { it.model }
        val usable = native + derived
        if (usable.isEmpty()) return AggregateResolution(ForecastConsensus.Vote(null, null, 0, 0), AggregateSource.NONE)
        val robustCloud = cloudCoverPercent.takeIf { cloudCoverFamilyCount >= 2 && usable.size > 1 }
        val vote = resolve(usable, robustCloud, localWeights, skyLocalWeights)
        val source = when {
            native.isNotEmpty() && derived.isNotEmpty() -> AggregateSource.MIXED_EVIDENCE_CONSENSUS
            native.isEmpty() -> AggregateSource.DERIVED_MODEL_CONSENSUS
            native.size == 1 -> AggregateSource.SINGLE_NATIVE_WMO
            else -> AggregateSource.NATIVE_WMO_CONSENSUS
        }
        return AggregateResolution(if (derived.isNotEmpty()) vote.copy(percent = null) else vote, source)
    }

    /** Shared diagnostic for all UI consumers; `agreement` is raw categorical
     * agreement, not a calibrated probability of being correct. */
    internal fun resolveDecision(
        nativeEntries: List<ForecastConsensus.Entry<WeatherCondition>>,
        derivedEntries: List<ForecastConsensus.Entry<WeatherCondition>> = emptyList(),
        cloudCoverPercent: Double? = null,
        cloudCoverFamilyCount: Int = 0,
        supportModels: Collection<WeatherModel> = emptyList(),
        localWeights: Map<WeatherModel, Double> = emptyMap(),
        skyLocalWeights: Map<WeatherModel, Double> = emptyMap(),
        modelDecisions: List<Pair<WeatherModel, ConditionDecision>> = emptyList(),
        precomputed: AggregateResolution? = null
    ): ConditionDecision {
        val aggregate = precomputed ?: resolveAggregate(nativeEntries, null, null, cloudCoverPercent,
            cloudCoverFamilyCount, supportModels, localWeights, derivedEntries, skyLocalWeights)
        val validEntries = (nativeEntries + derivedEntries)
            .filter { it.value != WeatherCondition.UNKNOWN }
        val choices = (validEntries.map { it.value } + modelDecisions.flatMap { it.second.alternatives }).distinct()
        val decisions = modelDecisions.distinctBy { it.first }.toMap()
        val entries = validEntries.distinctBy { it.model }
        val available = (entries.map { it.model } + decisions.filterValues {
            it.precipitationEvidence != PrecipitationEvidence.UNKNOWN
        }.keys).distinct()
        val availableFamilies = available.map(ForecastConsensus::groupFor).distinct().size
        val possibleFamilies = (supportModels + available).map(ForecastConsensus::groupFor).distinct().size
        val coverage = if (possibleFamilies == 0) 0.0 else availableFamilies.toDouble() / possibleFamilies
        val special = decisions.values.any { it.precipitationEvidence == PrecipitationEvidence.UNCERTAIN ||
            (it.condition == null && it.precipitationEvidence != PrecipitationEvidence.UNKNOWN) }
        var central = aggregate.vote.value
        var occurrence = when {
            central == null -> PrecipitationEvidence.UNKNOWN
            central in PRECIPITATION_CONDITIONS -> PrecipitationEvidence.WET
            else -> PrecipitationEvidence.DRY
        }
        if (special || (central == null && available.isNotEmpty())) {
            val weights = ForecastConsensus.familyBalancedWeights(available, localWeights)
            val skyWeights = ForecastConsensus.familyBalancedWeights(available, skyLocalWeights)
            val totals = mutableMapOf<WeatherCondition, Double>()
            val skyTotals = mutableMapOf<WeatherCondition, Double>()
            var unknownWet = 0.0
            var unknownDry = 0.0
            var wet = 0.0
            var dry = 0.0
            var unresolved = 0.0
            for (model in available) {
                val decision = decisions[model]
                val leaf = decision?.condition ?: entries.firstOrNull { it.model == model }?.value
                val weight = weights[model] ?: 0.0
                val evidence = decision?.precipitationEvidence ?: if (leaf in PRECIPITATION_CONDITIONS)
                    PrecipitationEvidence.WET else PrecipitationEvidence.DRY
                when (evidence) {
                    PrecipitationEvidence.WET -> {
                        wet += weight
                        if (leaf == null) unknownWet += weight
                        else totals[leaf] = (totals[leaf] ?: 0.0) + weight
                    }
                    PrecipitationEvidence.DRY -> {
                        dry += weight
                        if (leaf != null) {
                            totals[leaf] = (totals[leaf] ?: 0.0) + weight
                            skyTotals[leaf] = (skyTotals[leaf] ?: 0.0) + (skyWeights[model] ?: 0.0)
                        } else unknownDry += weight
                    }
                    // Contradictory codes are not proof of either wet or dry. A
                    // symmetric abstention prevents false dry consensus as well.
                    PrecipitationEvidence.UNCERTAIN, PrecipitationEvidence.UNKNOWN -> unresolved += weight
                }
            }
            val cloud = cloudCoverPercent?.takeIf { cloudCoverFamilyCount >= 2 && it.isFinite() && it in 0.0..100.0 }
                ?.let(WeatherCondition::fromCloudCover)
            occurrence = when {
                wet > dry + unresolved + 1e-12 -> PrecipitationEvidence.WET
                dry > wet + unresolved + 1e-12 -> PrecipitationEvidence.DRY
                else -> PrecipitationEvidence.UNCERTAIN
            }
            central = when (occurrence) {
                PrecipitationEvidence.WET -> {
                    // Unknown-phase votes cannot be allocated to rain or snow.
                    // Only assert a phase when a concrete leaf has a majority
                    // of all wet evidence; otherwise retain wet occurrence alone.
                    if (unknownWet > 0.0 && totals.filterKeys { it in PRECIPITATION_CONDITIONS }.values.maxOrNull()
                            ?.let { it > (wet + unresolved) / 2.0 } != true) null
                    else resolveWeightedNode(HIERARCHY.children[1], totals, skyTotals, null)
                }
                PrecipitationEvidence.DRY -> if (unknownDry > 0.0 && totals.filterKeys { it in NON_PRECIPITATION_CONDITIONS }.values.maxOrNull()
                        ?.let { it > (dry + unresolved) / 2.0 } != true) null
                    else resolveWeightedNode(HIERARCHY.children[0], totals, skyTotals, cloud)
                else -> null
            }
        }
        // Reliability means strong evidence for the selected leaf, not
        // unanimity or a calibrated probability. Count each lineage once,
        // include eligible missing families as possible dissent, and require
        // a native majority plus at least 75% exact support overall. A derived
        // vote confirming the native majority must not invalidate it.
        val strongAgreement = if (central == null || special || availableFamilies < 2 || coverage < 0.75) false else {
            val rawWeights = ForecastConsensus.familyBalancedWeights(available)
            val matching = entries.filter { it.value == central }
            val nativeMatching = nativeEntries.filter { it.value == central }.distinctBy { it.model }
            val nativeFamilies = nativeMatching.map { ForecastConsensus.groupFor(it.model) }.distinct().size
            val supportMass = matching.sumOf { rawWeights[it.model] ?: 0.0 }
            val nativeMass = nativeMatching.sumOf { rawWeights[it.model] ?: 0.0 }
            nativeFamilies >= 2 && supportMass + 1e-12 >= 0.75 * possibleFamilies &&
                nativeMass > 0.5 * possibleFamilies + 1e-12
        }
        val status = when {
            central == null && (choices.isNotEmpty() || occurrence != PrecipitationEvidence.UNKNOWN) -> ConditionStatus.AMBIGUOUS
            central == null -> ConditionStatus.UNAVAILABLE
            coverage <= 0.5 -> ConditionStatus.INCOMPLETE
            strongAgreement -> ConditionStatus.RELIABLE
            else -> ConditionStatus.ESTIMATED
        }
        return ConditionDecision(
            condition = central,
            status = status,
            origin = if (status == ConditionStatus.UNAVAILABLE) ConditionOrigin.NONE else ConditionOrigin.MODEL_CONSENSUS,
            coverage = coverage,
            agreement = aggregate.vote.percent?.div(100.0)?.takeUnless { special },
            alternatives = choices.filter { it != central },
            notablePhenomenon = (entries.map { it.value } + modelDecisions.mapNotNull { it.second.notablePhenomenon })
                .filter { !it.isSky }.maxByOrNull { it.severityRank },
            reasons = buildSet {
                if (status == ConditionStatus.AMBIGUOUS || entries.any { it.value != central }) add(ConditionReason.MODEL_DISAGREEMENT)
                if (status == ConditionStatus.UNAVAILABLE || coverage < 1.0) add(ConditionReason.MISSING_DATA)
                decisions.values.forEach { decision -> decision.reasons.forEach { reason ->
                    if (reason == ConditionReason.PRECIPITATION_PHASE_UNCERTAIN || reason == ConditionReason.WMO_PRECIPITATION_DISAGREEMENT ||
                        reason == ConditionReason.POSSIBLE_PRECIPITATION || reason == ConditionReason.POSSIBLE_FOG) add(reason)
                } }
            },
            precipitationEvidence = occurrence
        )
    }

    /**
     * Résout la condition centrale avec équilibrage par lignée à chaque niveau.
     *
     * @param entries conditions WMO (ou conditions inférées modèle par modèle)
     * @param cloudCoverPercent nébulosité centrale V3, utilisée uniquement si
     * la branche SKY remporte le consensus
     * @param localWeights pondérations locales optionnelles, bornées et
     * rééquilibrées par [ForecastConsensus.familyBalancedWeights]
     */
    fun resolve(
        entries: List<ForecastConsensus.Entry<WeatherCondition>>,
        cloudCoverPercent: Double?,
        localWeights: Map<WeatherModel, Double> = emptyMap(),
        skyLocalWeights: Map<WeatherModel, Double> = emptyMap()
    ): ForecastConsensus.Vote<WeatherCondition> {
        val valid = entries.filter { it.value != WeatherCondition.UNKNOWN }.distinctBy { it.model }
        val rawVote = ForecastConsensus.vote(valid)
        val cloudCondition = cloudCoverPercent?.takeIf { it.isFinite() && it in 0.0..100.0 }
            ?.let(WeatherCondition::fromCloudCover)
        if (valid.isEmpty()) return rawVote.copy(value = cloudCondition)
        val weights = ForecastConsensus.familyBalancedWeights(valid.map { it.model }, localWeights)
        val skyWeights = if (skyLocalWeights == localWeights) weights else
            ForecastConsensus.familyBalancedWeights(valid.map { it.model }, skyLocalWeights)
        val totals = mutableMapOf<WeatherCondition, Double>()
        val skyTotals = mutableMapOf<WeatherCondition, Double>()
        for (row in valid) {
            totals[row.value] = (totals[row.value] ?: 0.0) + (weights[row.model] ?: 0.0)
            if (row.value in NON_PRECIPITATION_CONDITIONS)
                skyTotals[row.value] = (skyTotals[row.value] ?: 0.0) + (skyWeights[row.model] ?: 0.0)
        }
        return rawVote.copy(value = resolveWeightedNode(HIERARCHY, totals, skyTotals, cloudCondition))
    }

    /**
     * Shared, conservative no-WMO fallback for Home, the hourly timeline and
     * current conditions. Cloud cover alone describes amount, not opacity.
     * Only a same-model high-cloud + solar refinement supported by the
     * independent-model sky vote can replace an inferred OVERCAST with VEILED.
     * Never changes native-WMO consensus or a rain/fog/snow condition.
     */
    fun refineVeiledWithoutNativeWmo(
        original: WeatherCondition?,
        nativeWmoAvailable: Boolean,
        cloudCoverPercent: Double?,
        resolvedPerModel: List<ForecastConsensus.Entry<WeatherCondition>>,
        localWeights: Map<WeatherModel, Double> = emptyMap()
    ): WeatherCondition? {
        if (nativeWmoAvailable || original != WeatherCondition.OVERCAST ||
            cloudCoverPercent == null || !cloudCoverPercent.isFinite() ||
            cloudCoverPercent < 90.0 || cloudCoverPercent > 100.0
        ) return original
        val refined = resolve(resolvedPerModel, cloudCoverPercent, localWeights).value
        return if (refined == WeatherCondition.VEILED) refined else original
    }

    /**
     * Variante destinée aux helpers/tests qui ne disposent pas d'identifiants
     * de modèles. La même hiérarchie est descendue avec une voix par valeur.
     */
    internal fun resolveUnweighted(
        values: List<WeatherCondition>,
        cloudCoverPercent: Double? = null
    ): WeatherCondition? {
        val counts = values.filter { it != WeatherCondition.UNKNOWN }.groupingBy { it }.eachCount()
            .mapValues { it.value.toDouble() }
        val cloudCondition = cloudCoverPercent?.takeIf { it.isFinite() && it in 0.0..100.0 }
            ?.let(WeatherCondition::fromCloudCover)
        return if (counts.isEmpty()) cloudCondition
        else resolveWeightedNode(HIERARCHY, counts, counts, cloudCondition)
    }

    /** Exact duration weights, no fabricated 15-minute votes or severity tie-break. */
    internal fun resolveDurations(seconds: Map<WeatherCondition, Long>): WeatherCondition? {
        val counts = seconds.filter { it.key != WeatherCondition.UNKNOWN && it.value > 0L }
            .mapValues { it.value.toDouble() }
        return if (counts.isEmpty()) null else resolveWeightedNode(HIERARCHY, counts, counts, null)
    }

    private enum class NodeId {
        ROOT,
        NON_PRECIPITATION,
        SKY,
        CLEAR,
        MAINLY_CLEAR,
        PARTLY_CLOUDY,
        VEILED,
        OVERCAST,
        FOG,
        PRECIPITATION,
        LIQUID,
        DRIZZLE,
        RAIN_SHOWERS,
        RAIN,
        FROZEN,
        SNOW_SHOWERS,
        SNOW,
        FREEZING_RAIN,
        THUNDERSTORM
    }

    private data class Node(
        val id: NodeId,
        val conditions: Set<WeatherCondition>,
        val children: List<Node> = emptyList(),
        val resolveSkyFromCloudCover: Boolean = false
    ) {
    }

    private fun leaf(id: NodeId, condition: WeatherCondition): Node =
        Node(id = id, conditions = setOf(condition))

    private val SKY_CONDITIONS = setOf(
        WeatherCondition.CLEAR,
        WeatherCondition.MAINLY_CLEAR,
        WeatherCondition.PARTLY_CLOUDY,
        WeatherCondition.VEILED,
        WeatherCondition.OVERCAST
    )

    private val LIQUID_PRECIPITATION_CONDITIONS = setOf(
        WeatherCondition.DRIZZLE,
        WeatherCondition.RAIN_SHOWERS,
        WeatherCondition.RAIN
    )

    private val FROZEN_PRECIPITATION_CONDITIONS = setOf(
        WeatherCondition.SNOW_SHOWERS,
        WeatherCondition.SNOW
    )

    private val PRECIPITATION_CONDITIONS =
        LIQUID_PRECIPITATION_CONDITIONS +
            FROZEN_PRECIPITATION_CONDITIONS +
            WeatherCondition.FREEZING_RAIN +
            WeatherCondition.THUNDERSTORM

    private val NON_PRECIPITATION_CONDITIONS = SKY_CONDITIONS + WeatherCondition.FOG

    private val HIERARCHY = Node(
        id = NodeId.ROOT,
        conditions = NON_PRECIPITATION_CONDITIONS + PRECIPITATION_CONDITIONS,
        children = listOf(
            Node(
                id = NodeId.NON_PRECIPITATION,
                conditions = NON_PRECIPITATION_CONDITIONS,
                children = listOf(
                    Node(
                        id = NodeId.SKY,
                        conditions = SKY_CONDITIONS,
                        children = listOf(
                            leaf(NodeId.CLEAR, WeatherCondition.CLEAR),
                            leaf(NodeId.MAINLY_CLEAR, WeatherCondition.MAINLY_CLEAR),
                            leaf(NodeId.PARTLY_CLOUDY, WeatherCondition.PARTLY_CLOUDY),
                            leaf(NodeId.VEILED, WeatherCondition.VEILED),
                            leaf(NodeId.OVERCAST, WeatherCondition.OVERCAST)
                        ),
                        resolveSkyFromCloudCover = true
                    ),
                    leaf(NodeId.FOG, WeatherCondition.FOG)
                )
            ),
            Node(
                id = NodeId.PRECIPITATION,
                conditions = PRECIPITATION_CONDITIONS,
                children = listOf(
                    Node(
                        id = NodeId.LIQUID,
                        conditions = LIQUID_PRECIPITATION_CONDITIONS,
                        children = listOf(
                            leaf(NodeId.DRIZZLE, WeatherCondition.DRIZZLE),
                            leaf(NodeId.RAIN_SHOWERS, WeatherCondition.RAIN_SHOWERS),
                            leaf(NodeId.RAIN, WeatherCondition.RAIN)
                        )
                    ),
                    Node(
                        id = NodeId.FROZEN,
                        conditions = FROZEN_PRECIPITATION_CONDITIONS,
                        children = listOf(
                            leaf(NodeId.SNOW_SHOWERS, WeatherCondition.SNOW_SHOWERS),
                            leaf(NodeId.SNOW, WeatherCondition.SNOW)
                        )
                    ),
                    leaf(NodeId.FREEZING_RAIN, WeatherCondition.FREEZING_RAIN),
                    leaf(NodeId.THUNDERSTORM, WeatherCondition.THUNDERSTORM)
                )
            )
        )
    ).also(::validateHierarchy)

    /**
     * Garde structurelle : toute nouvelle valeur de WeatherCondition doit être
     * explicitement positionnée dans l'arbre, sans chevauchement ni trou.
     */
    private fun validateHierarchy(node: Node) {
        require(node.conditions.isNotEmpty()) { "Condition hierarchy node ${node.id} is empty" }
        if (node.id == NodeId.ROOT) {
            val expected = WeatherCondition.entries.filter { it != WeatherCondition.UNKNOWN }.toSet()
            require(node.conditions == expected) {
                "Condition hierarchy does not cover every known condition"
            }
        }
        if (node.children.isEmpty()) {
            require(node.conditions.size == 1) {
                "Condition leaf ${node.id} must contain exactly one condition"
            }
            return
        }
        require(node.children.map(Node::id).distinct().size == node.children.size) {
            "Condition hierarchy node ${node.id} contains duplicate child ids"
        }
        val flattened = node.children.flatMap(Node::conditions)
        require(flattened.toSet().size == flattened.size) {
            "Condition hierarchy node ${node.id} contains overlapping child conditions"
        }
        require(flattened.toSet() == node.conditions) {
            "Condition hierarchy node ${node.id} children do not exactly cover the parent"
        }
        node.children.forEach(::validateHierarchy)
    }

    private fun resolveWeightedNode(
        node: Node,
        occurrence: Map<WeatherCondition, Double>,
        sky: Map<WeatherCondition, Double>,
        cloudCondition: WeatherCondition?
    ): WeatherCondition? {
        val weights = if (node.id == NodeId.NON_PRECIPITATION || node.id == NodeId.SKY) sky else occurrence
        if (node.resolveSkyFromCloudCover && cloudCondition != null && cloudCondition in node.conditions) {
            val skyMass = node.conditions.sumOf { weights[it] ?: 0.0 }
            if ((cloudCondition == WeatherCondition.OVERCAST || cloudCondition == WeatherCondition.PARTLY_CLOUDY) &&
                (weights[WeatherCondition.VEILED] ?: 0.0) > skyMass / 2.0) return WeatherCondition.VEILED
            return cloudCondition
        }
        if (node.children.isEmpty()) return node.conditions.singleOrNull()
        var best: Node? = null
        var bestMass = 0.0
        var tied = false
        for (child in node.children) {
            val mass = child.conditions.sumOf { weights[it] ?: 0.0 }
            if (mass > bestMass + 1e-12) {
                best = child
                bestMass = mass
                tied = false
            } else if (mass > 0.0 && abs(mass - bestMass) <= 1e-12) tied = true
        }
        if (tied || best == null) return null
        return resolveWeightedNode(best, occurrence, sky, cloudCondition)
    }
}
