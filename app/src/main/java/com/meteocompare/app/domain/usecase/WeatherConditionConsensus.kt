package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import kotlin.math.abs
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.PrecipitationEvidence
import com.meteocompare.app.domain.util.PrecipitationAmountEvidence
import com.meteocompare.app.domain.util.ConditionAgreementDetails
import com.meteocompare.app.domain.util.ConditionVoteDetail
import com.meteocompare.app.domain.util.SkySelectionReason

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
        // Legacy WMO-only metric stays separate; ConditionDecision.agreement
        // now reports selected-leaf support from both native and derived votes.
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
        precomputed: AggregateResolution? = null,
        captureVotes: Boolean = false,
        periodWeighted: Boolean = false
    ): ConditionDecision {
        val validEntries = (nativeEntries + derivedEntries)
            .filter { it.value != WeatherCondition.UNKNOWN }
        val choices = (validEntries.map { it.value } + modelDecisions.flatMap { it.second.alternatives }).distinct()
        val decisions = modelDecisions.distinctBy { it.first }.toMap()
        val entries = validEntries.distinctBy { it.model }
        val entryByModel = entries.associateBy { it.model }
        val available = (entries.map { it.model } + decisions.filterValues {
            it.precipitationEvidence != PrecipitationEvidence.UNKNOWN || (periodWeighted && it.coverage > 0.0)
        }.keys).distinct()
        val availableFamilies = available.map(ForecastConsensus::groupFor).distinct().size
        val expectedModels = (supportModels + available).distinct()
        val possibleFamilies = expectedModels.map(ForecastConsensus::groupFor).distinct().size
        // For periods use expected sibling weights before multiplying by observed duration.
        // Missing siblings and uncovered hours cannot inflate the remaining weights.
        // Daily WMO is a maximum, not dominant-hour evidence; only use it as an
        // explicitly estimated fallback if no duration evidence exists at all.
        val maximumOnly = periodWeighted && available.none { model ->
            decisions[model]?.let { it.coverage > 0.0 && it.origin != ConditionOrigin.DAILY_WMO_MAXIMUM } == true
        }
        fun temporal(model: WeatherModel): Double = if (!periodWeighted) 1.0 else
            decisions[model]?.let { if (it.origin == ConditionOrigin.DAILY_WMO_MAXIMUM)
                if (maximumOnly) 1.0 else 0.0 else it.coverage } ?: 0.0
        val rawBase = ForecastConsensus.familyBalancedWeights(if (periodWeighted) expectedModels else available)
        fun effective(models: Collection<WeatherModel>, local: Map<WeatherModel, Double>): Map<WeatherModel, Double> {
            val base = if (local.isEmpty() && (periodWeighted || models == available)) rawBase
                else ForecastConsensus.familyBalancedWeights(if (periodWeighted) expectedModels else models, local)
            return if (!periodWeighted) base else models.associateWith { (base[it] ?: 0.0) * temporal(it) }
        }
        val rawWeights = effective(available, emptyMap())
        val coverage = if (possibleFamilies == 0) 0.0 else if (periodWeighted)
            (available.sumOf { (rawBase[it] ?: 0.0) * (decisions[it]?.coverage ?: 0.0) } / possibleFamilies).coerceIn(0.0,1.0)
        else availableFamilies.toDouble() / possibleFamilies
        val special = decisions.values.any { it.precipitationEvidence == PrecipitationEvidence.UNCERTAIN ||
            (it.condition == null && it.precipitationEvidence != PrecipitationEvidence.UNKNOWN) }
        // The Home only needs the selected category, not the legacy WMO-only
        // Vote object. Reuse its diagnostic weights instead of resolving twice.
        val robustCloud = cloudCoverPercent?.takeIf { cloudCoverFamilyCount >= 2 && entries.size > 1 && it.isFinite() && it in 0.0..100.0 }
            ?.let(WeatherCondition::fromCloudCover)
        // Reuse the exact same effective weights for selection, subtype check and explanation.
        // Do not share across temporal/independent evidence sets (different denominators).
        val entryModels = entries.map { it.model }
        var cachedEntryWeights: Map<WeatherModel, Double>? = null
        var cachedEntrySkyWeights: Map<WeatherModel, Double>? = null
        fun entryWeights(): Map<WeatherModel, Double> = cachedEntryWeights ?: effective(entryModels, localWeights)
            .also { cachedEntryWeights = it }
        fun entrySkyWeights(): Map<WeatherModel, Double> = if (skyLocalWeights == localWeights) entryWeights()
            else cachedEntrySkyWeights ?: effective(entryModels, skyLocalWeights).also { cachedEntrySkyWeights = it }
        var central = if (periodWeighted || special) null else if (precomputed != null) precomputed.vote.value
            else if (entries.isEmpty()) null else {
                selectWeighted(entries, entryWeights(), entrySkyWeights(), robustCloud)
            }
        var occurrence = when {
            central == null -> PrecipitationEvidence.UNKNOWN
            central in PRECIPITATION_CONDITIONS -> PrecipitationEvidence.WET
            else -> PrecipitationEvidence.DRY
        }
        val occurrenceBranch = periodWeighted || special || (central == null && available.isNotEmpty())
        val votingModels = if (occurrenceBranch) available else entryModels
        // Compute effective vote weights once and reuse them for export.
        val occurrenceWeights = if (occurrenceBranch) effective(votingModels, localWeights) else if (captureVotes) entryWeights() else emptyMap()
        val selectionSkyWeights = if (skyLocalWeights == localWeights) occurrenceWeights
            else if (occurrenceBranch) effective(votingModels, skyLocalWeights) else if (captureVotes) entrySkyWeights() else emptyMap()
        if (occurrenceBranch && available.isNotEmpty()) {
            val weights = occurrenceWeights
            val skyWeights = selectionSkyWeights
            val totals = mutableMapOf<WeatherCondition, Double>()
            val skyTotals = mutableMapOf<WeatherCondition, Double>()
            var unknownWet = 0.0
            var unknownDry = 0.0
            var wet = 0.0
            var dry = 0.0
            var unresolved = 0.0
            for (model in available) {
                val decision = decisions[model]
                val leaf = decision?.condition ?: entryByModel[model]?.value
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
        // Preserve the occurrence decision but do not assert a minority subtype.
        // Use the effective weights of the actual selection (including temporal coverage).
        var genericType = false
        if (occurrence == PrecipitationEvidence.WET) {
            val weights = if (occurrenceBranch) occurrenceWeights else entryWeights()
            var wetTotal = 0.0; var liquid = 0.0; var frozen = 0.0; var selected = 0.0
            for (model in weights.keys) {
                val leaf = decisions[model]?.condition ?: entryByModel[model]?.value
                val evidence = decisions[model]?.precipitationEvidence ?: if (leaf in PRECIPITATION_CONDITIONS)
                    PrecipitationEvidence.WET else PrecipitationEvidence.DRY
                if (evidence != PrecipitationEvidence.WET) continue
                val weight = weights[model] ?: 0.0
                wetTotal += weight
                if (leaf in LIQUID_PRECIPITATION_CONDITIONS) liquid += weight
                if (leaf in FROZEN_PRECIPITATION_CONDITIONS) frozen += weight
                if (leaf != null && leaf == central) selected += weight
            }
            if (wetTotal > 0.0 && (central == null || selected <= wetTotal / 2.0 + 1e-12)) {
                central = when {
                    liquid > wetTotal / 2.0 + 1e-12 -> WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN
                    frozen > wetTotal / 2.0 + 1e-12 -> WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN
                    else -> WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN
                }
                genericType = true
            }
        }
        // Reliability means strong evidence for the selected leaf, not
        // unanimity or a calibrated probability. Count each lineage once,
        // include eligible missing families as possible dissent, and require
        // a native majority plus at least 75% exact support overall. A derived
        // vote confirming the native majority must not invalidate it.
        val nativeModels = nativeEntries.mapTo(hashSetOf()) { it.model }
        val expectedMass = possibleFamilies.toDouble()
        fun amountShare(mass: Double): Double? = if (expectedMass > 0)
            (mass / expectedMass).coerceIn(0.0, 1.0) else null
        fun share(mass: Double): Double? = if (availableFamilies >= 2) amountShare(mass) else null
        fun modelEvidence(model: WeatherModel): PrecipitationEvidence = decisions[model]?.precipitationEvidence
            ?: entryByModel[model]?.value?.let {
                if (it in PRECIPITATION_CONDITIONS) PrecipitationEvidence.WET else PrecipitationEvidence.DRY
            } ?: PrecipitationEvidence.UNKNOWN
        var exactMass = 0.0; var nativeMass = 0.0
        var wetMass = 0.0; var dryMass = 0.0; var uncertainMass = 0.0
        val wetFamilies = hashSetOf<ForecastConsensus.Group>()
        val nativeFamilies = hashSetOf<ForecastConsensus.Group>()
        val phaseMass = mutableMapOf<WeatherCondition, Double>()
        var snowWithAmount = 0.0; var stormWithAmount = 0.0; var freezingWithAmount = 0.0
        for (model in available) {
            val leaf = entryByModel[model]?.value
            val weight = rawWeights[model] ?: 0.0
            when (modelEvidence(model)) {
                PrecipitationEvidence.WET -> {
                    wetMass += weight
                    if (!periodWeighted && model in nativeModels && (decisions[model]?.amountEvidence == PrecipitationAmountEvidence.TRACE ||
                        decisions[model]?.amountEvidence == PrecipitationAmountEvidence.MEASURABLE)) {
                        when (leaf) {
                            WeatherCondition.SNOW, WeatherCondition.SNOW_SHOWERS -> snowWithAmount += weight
                            WeatherCondition.THUNDERSTORM -> stormWithAmount += weight
                            WeatherCondition.FREEZING_RAIN -> freezingWithAmount += weight
                            else -> Unit
                        }
                    }
                    wetFamilies += ForecastConsensus.groupFor(model)
                    if (leaf in PRECIPITATION_CONDITIONS && leaf != null)
                        phaseMass[leaf] = (phaseMass[leaf] ?: 0.0) + weight
                }
                PrecipitationEvidence.DRY -> dryMass += weight
                else -> { uncertainMass += weight; continue }
            }
            if (central != null && leaf == central) {
                exactMass += weight
                if (model in nativeModels) {
                    nativeMass += weight
                    nativeFamilies += ForecastConsensus.groupFor(model)
                }
            }
        }
        val strongAgreement = central != null && !maximumOnly && !special && availableFamilies >= 2 && coverage >= 0.75 &&
            nativeFamilies.size >= 2 && exactMass + 1e-12 >= 0.75 * possibleFamilies &&
            nativeMass > 0.5 * possibleFamilies + 1e-12
        val status = when {
            central == null && (choices.isNotEmpty() || occurrence != PrecipitationEvidence.UNKNOWN) -> ConditionStatus.AMBIGUOUS
            central == null -> ConditionStatus.UNAVAILABLE
            coverage <= 0.5 && !maximumOnly -> ConditionStatus.INCOMPLETE
            strongAgreement -> ConditionStatus.RELIABLE
            else -> ConditionStatus.ESTIMATED
        }
        val exactSupport = central?.takeUnless { it.isGenericPrecipitation }?.let { share(exactMass) }
        val occurrenceSupport = when (occurrence) {
            PrecipitationEvidence.WET -> share(wetMass)
            PrecipitationEvidence.DRY -> share(dryMass)
            else -> null
        }
        // Independent cloud votes include fog/wet models if they report sky
        // evidence. They are NOT used to replace a precipitation/fog icon.
        val skyByModel = buildMap {
            for (row in entries) if (row.value.isSky && row.model !in decisions) put(row.model, row.value)
            for ((model, decision) in decisions) decision.skyCondition?.takeIf { it.isSky }?.let { put(model, it) }
        }
        val skyFamilies = if (skyByModel.keys == rawWeights.keys) availableFamilies
            else skyByModel.keys.map(ForecastConsensus::groupFor).distinct().size
        val independentSkyWeights = if (!periodWeighted && skyByModel.keys == rawWeights.keys) rawWeights else effective(skyByModel.keys, emptyMap())
        val skyMass = mutableMapOf<WeatherCondition, Double>()
        for ((model, sky) in skyByModel) skyMass[sky] = (skyMass[sky] ?: 0.0) + (independentSkyWeights[model] ?: 0.0)
        val bestSkyMass = skyMass.values.maxOrNull()
        val bestSky = bestSkyMass?.let { maxMass -> skyMass.filterValues { abs(it - maxMass) < 1e-12 }.keys.singleOrNull() }
        val observedSkyMass = skyMass.values.sum()
        val skyAgreement = if (skyFamilies >= 2 && bestSkyMass != null && observedSkyMass > 0.0)
            (bestSkyMass / observedSkyMass).coerceIn(0.0,1.0) else null
        val skyReference = central?.takeIf { it.isSky } ?: bestSky
        val hierarchicalSkyAgreement = if (skyReference != null && skyFamilies >= 2 && observedSkyMass > 0.0)
            (skyMass.entries.sumOf { (leaf, mass) -> if (adjacentSky(skyReference, leaf)) mass else 0.0 } / observedSkyMass).coerceIn(0.0,1.0) else null
        val phaseAgreement = if (wetFamilies.size >= 2 && wetMass > 0)
            ((phaseMass.values.maxOrNull() ?: 0.0) / wetMass).coerceIn(0.0,1.0) else null
        // Amount-only evidence participates here even if no valid sky/phase
        // vote is available. Rebalance these models separately by family.
        val amountModels = decisions.filterValues { it.amountEvidence != PrecipitationAmountEvidence.UNKNOWN }.keys
        val amountWeights = if (amountModels == rawWeights.keys && !periodWeighted) rawWeights else ForecastConsensus.familyBalancedWeights(amountModels)
        val amountFamilies = if (amountModels == rawWeights.keys) availableFamilies
            else amountModels.map(ForecastConsensus::groupFor).distinct().size
        val amountDenominator = if (expectedModels.containsAll(amountModels)) possibleFamilies
            else (expectedModels + amountModels).map(ForecastConsensus::groupFor).distinct().size
        var traceMass = 0.0; var measurableMass = 0.0; var zeroMass = 0.0
        for (model in amountModels) {
            val weight = amountWeights[model] ?: 0.0
            when (decisions[model]?.amountEvidence) {
                PrecipitationAmountEvidence.TRACE -> traceMass += weight
                PrecipitationAmountEvidence.MEASURABLE -> measurableMass += weight
                PrecipitationAmountEvidence.ZERO -> zeroMass += weight
                else -> Unit
            }
        }
        fun amountFraction(mass: Double): Double? = if (amountFamilies > 0 && amountDenominator > 0)
            (mass / amountDenominator).coerceIn(0.0,1.0) else null
        // Same raw, expected-family denominator as exact agreement. Unknown phase
        // and thunderstorms do not prove liquid or snow; missing families remain in the denominator.
        val parentMass = when {
            central in LIQUID_PRECIPITATION_CONDITIONS -> phaseMass.entries.sumOf { (leaf, mass) -> if (leaf in LIQUID_PRECIPITATION_CONDITIONS) mass else 0.0 }
            central in FROZEN_PRECIPITATION_CONDITIONS -> phaseMass.entries.sumOf { (leaf, mass) -> if (leaf in FROZEN_PRECIPITATION_CONDITIONS) mass else 0.0 }
            occurrence == PrecipitationEvidence.WET -> wetMass
            occurrence == PrecipitationEvidence.DRY -> dryMass
            else -> null
        }
        val details = ConditionAgreementDetails(
            occurrenceSupport, skyAgreement, phaseAgreement,
            central?.takeUnless { it.isGenericPrecipitation }?.let { share(nativeMass) }, share(uncertainMass),
            amountFraction(traceMass), amountFraction(measurableMass), amountFraction(amountFamilies.toDouble()),
            share(wetMass), share(dryMass),
            if (skyFamilies > 0) amountShare(observedSkyMass) else null,
            hierarchicalSkyAgreement,
            occurrenceSupport != null && occurrenceSupport >= 0.75 && availableFamilies >= 2 && coverage >= 0.75,
            amountFraction(zeroMass),
            if (!periodWeighted && amountFamilies > 0) share(snowWithAmount) else null,
            if (!periodWeighted && amountFamilies > 0) share(stormWithAmount) else null,
            if (!periodWeighted && amountFamilies > 0) share(freezingWithAmount) else null,
            parentMass?.let(::share)
        )
        val selectedSky = central?.takeIf { it.isSky }
        val explanationSkyMass = if (selectedSky == null) skyMass else {
            val effectiveSky = if (occurrenceBranch) selectionSkyWeights else entrySkyWeights()
            buildMap<WeatherCondition, Double> {
                for ((model, weight) in effectiveSky) {
                    val leaf = if (occurrenceBranch) decisions[model]?.condition ?: entryByModel[model]?.value else entryByModel[model]?.value
                    if (leaf?.isSky == true && (!occurrenceBranch || modelEvidence(model) == PrecipitationEvidence.DRY) && weight > 0.0)
                        put(leaf, (get(leaf) ?: 0.0) + weight)
                }
            }
        }
        val explanationMass = explanationSkyMass.values.sum()
        val skyVoteShares = if (explanationMass > 0.0) explanationSkyMass.mapValues { it.value / explanationMass } else emptyMap()
        val skySelectionReason = when {
            skyVoteShares.isEmpty() -> null
            selectedSky == null -> SkySelectionReason.INDEPENDENT_EVIDENCE
            else -> {
                val cloud = if (occurrenceBranch) cloudCoverPercent?.takeIf { cloudCoverFamilyCount >= 2 && it.isFinite() && it in 0.0..100.0 }?.let(WeatherCondition::fromCloudCover) else robustCloud
                val choice = cloudSkyChoice(SKY_CONDITIONS, explanationSkyMass, cloud)
                if (choice != null && choice.first == selectedSky) choice.second
                else if ((skyVoteShares[selectedSky] ?: 0.0) > 0.5 + 1e-12) SkySelectionReason.MAJORITY
                else SkySelectionReason.CATEGORY_MODE
            }
        }
        val aggregateAmount = when {
            details.measurableShare?.let { it > 0.5 } == true -> PrecipitationAmountEvidence.MEASURABLE
            details.traceShare?.let { it > 0.5 } == true -> PrecipitationAmountEvidence.TRACE
            amountFraction(zeroMass)?.let { it >= 1.0 - 1e-12 } == true -> PrecipitationAmountEvidence.ZERO
            ((if (zeroMass > 1e-12) 1 else 0) + (if (traceMass > 1e-12) 1 else 0) + (if (measurableMass > 1e-12) 1 else 0)) >= 2 -> PrecipitationAmountEvidence.MIXED
            else -> PrecipitationAmountEvidence.UNKNOWN
        }
        val audit = if (captureVotes) {
            // Exactly the family-balancing input set used by the selected
            // hierarchical branch; no reweighting on a fabricated model set.
            (supportModels + available + amountModels + skyByModel.keys).distinct().map { model ->
                val leaf = decisions[model]?.condition ?: entryByModel[model]?.value
                ConditionVoteDetail(model, leaf, modelEvidence(model),
                    decisions[model]?.amountEvidence ?: PrecipitationAmountEvidence.UNKNOWN,
                    model in nativeModels, model in supportModels || model in available,
                    rawWeights[model] ?: 0.0, occurrenceWeights[model] ?: 0.0,
                    if (leaf in NON_PRECIPITATION_CONDITIONS && (!occurrenceBranch || modelEvidence(model) == PrecipitationEvidence.DRY))
                        selectionSkyWeights[model] ?: 0.0 else 0.0,
                    skyByModel[model], independentSkyWeights[model] ?: 0.0, amountWeights[model] ?: 0.0,
                    if (periodWeighted) decisions[model]?.coverage ?: 0.0 else null)
            }
        } else null
        return ConditionDecision(
            condition = central,
            status = status,
            origin = if (status == ConditionStatus.UNAVAILABLE) ConditionOrigin.NONE else ConditionOrigin.MODEL_CONSENSUS,
            coverage = coverage,
            agreement = exactSupport,
            alternatives = choices.filter { it != central },
            notablePhenomenon = (entries.map { it.value } + modelDecisions.mapNotNull { it.second.notablePhenomenon })
                .filter { !it.isSky }.maxByOrNull { it.severityRank },
            reasons = buildSet {
                if (status == ConditionStatus.AMBIGUOUS || entries.any { it.value != central }) add(ConditionReason.MODEL_DISAGREEMENT)
                if (status == ConditionStatus.UNAVAILABLE || coverage < 1.0) add(ConditionReason.MISSING_DATA)
                if (central?.isSky == true && exactMass <= 1e-12) add(ConditionReason.SKY_INTERPOLATION)
                if (genericType) add(ConditionReason.PRECIPITATION_TYPE_DISAGREEMENT)
                if (periodWeighted && coverage < 1.0) add(ConditionReason.PARTIAL_PERIOD)
                decisions.values.forEach { decision -> decision.reasons.forEach { reason ->
                    if (reason == ConditionReason.PRECIPITATION_PHASE_UNCERTAIN || reason == ConditionReason.WMO_PRECIPITATION_DISAGREEMENT ||
                        reason == ConditionReason.POSSIBLE_PRECIPITATION || reason == ConditionReason.POSSIBLE_FOG) add(reason)
                } }
            },
            precipitationEvidence = occurrence,
            amountEvidence = aggregateAmount,
            agreementDetails = details,
            votes = audit,
            skyCondition = bestSky,
            skyVoteShares = skyVoteShares,
            skySelectionReason = skySelectionReason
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
        val models = valid.map { it.model }
        val rawWeights = ForecastConsensus.familyBalancedWeights(models)
        val rawVote = ForecastConsensus.voteWithWeights(valid, rawWeights)
        val cloudCondition = cloudCoverPercent?.takeIf { it.isFinite() && it in 0.0..100.0 }
            ?.let(WeatherCondition::fromCloudCover)
        if (valid.isEmpty()) return rawVote.copy(value = cloudCondition)
        val weights = if (localWeights.isEmpty()) rawWeights else ForecastConsensus.familyBalancedWeights(models, localWeights)
        val skyWeights = if (skyLocalWeights == localWeights) weights else if (skyLocalWeights.isEmpty()) rawWeights else
            ForecastConsensus.familyBalancedWeights(models, skyLocalWeights)
        return rawVote.copy(value = selectWeighted(valid, weights, skyWeights, cloudCondition))
    }

    private fun selectWeighted(valid: List<ForecastConsensus.Entry<WeatherCondition>>,
        weights: Map<WeatherModel, Double>, skyWeights: Map<WeatherModel, Double>,
        cloudCondition: WeatherCondition?): WeatherCondition? {
        val totals = mutableMapOf<WeatherCondition, Double>()
        val skyTotals = mutableMapOf<WeatherCondition, Double>()
        for (row in valid) {
            totals[row.value] = (totals[row.value] ?: 0.0) + (weights[row.model] ?: 0.0)
            if (row.value in NON_PRECIPITATION_CONDITIONS)
                skyTotals[row.value] = (skyTotals[row.value] ?: 0.0) + (skyWeights[row.model] ?: 0.0)
        }
        return resolveWeightedNode(HIERARCHY, totals, skyTotals, cloudCondition)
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
        THUNDERSTORM,
        LIQUID_UNCERTAIN, FROZEN_UNCERTAIN, TYPE_UNCERTAIN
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
        WeatherCondition.RAIN,
        WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN
    )

    private val FROZEN_PRECIPITATION_CONDITIONS = setOf(
        WeatherCondition.SNOW_SHOWERS,
        WeatherCondition.SNOW,
        WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN
    )

    private val PRECIPITATION_CONDITIONS =
        LIQUID_PRECIPITATION_CONDITIONS +
            FROZEN_PRECIPITATION_CONDITIONS +
            WeatherCondition.FREEZING_RAIN +
            WeatherCondition.THUNDERSTORM + WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN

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
                            leaf(NodeId.RAIN, WeatherCondition.RAIN),
                            leaf(NodeId.LIQUID_UNCERTAIN, WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN)
                        )
                    ),
                    Node(
                        id = NodeId.FROZEN,
                        conditions = FROZEN_PRECIPITATION_CONDITIONS,
                        children = listOf(
                            leaf(NodeId.SNOW_SHOWERS, WeatherCondition.SNOW_SHOWERS),
                            leaf(NodeId.SNOW, WeatherCondition.SNOW),
                            leaf(NodeId.FROZEN_UNCERTAIN, WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN)
                        )
                    ),
                    leaf(NodeId.FREEZING_RAIN, WeatherCondition.FREEZING_RAIN),
                    leaf(NodeId.THUNDERSTORM, WeatherCondition.THUNDERSTORM),
                    leaf(NodeId.TYPE_UNCERTAIN, WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN)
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

    private fun skyRank(condition: WeatherCondition): Int? = when (condition) {
        WeatherCondition.CLEAR -> 0
        WeatherCondition.MAINLY_CLEAR -> 1
        WeatherCondition.PARTLY_CLOUDY -> 2
        WeatherCondition.OVERCAST -> 3
        else -> null // VEILED describes optical thickness, not ordinal cloud amount.
    }

    private fun adjacentSky(a: WeatherCondition, b: WeatherCondition): Boolean = a == b ||
        (skyRank(a)?.let { x -> skyRank(b)?.let { y -> abs(x - y) == 1 } } == true)

    private fun cloudSkyChoice(conditions: Set<WeatherCondition>, weights: Map<WeatherCondition, Double>,
        cloudCondition: WeatherCondition?): Pair<WeatherCondition, SkySelectionReason>? {
        if (cloudCondition == null || cloudCondition !in conditions) return null
        val skyMass = conditions.sumOf { weights[it] ?: 0.0 }
        val majority = conditions.firstOrNull { (weights[it] ?: 0.0) > skyMass / 2.0 + 1e-12 }
        if (majority != null) return majority to SkySelectionReason.MAJORITY
        if ((weights[cloudCondition] ?: 0.0) > 0.0) return cloudCondition to SkySelectionReason.CLOUD_DEPARTURE
        val rank = skyRank(cloudCondition)
        if (rank != null && conditions.any { (weights[it] ?: 0.0) > 0.0 && (skyRank(it) ?: rank) < rank } &&
            conditions.any { (weights[it] ?: 0.0) > 0.0 && (skyRank(it) ?: rank) > rank })
            return cloudCondition to SkySelectionReason.CLOUD_INTERPOLATION
        return null
    }

    private fun resolveWeightedNode(
        node: Node,
        occurrence: Map<WeatherCondition, Double>,
        sky: Map<WeatherCondition, Double>,
        cloudCondition: WeatherCondition?
    ): WeatherCondition? {
        val weights = if (node.id == NodeId.NON_PRECIPITATION || node.id == NodeId.SKY) sky else occurrence
        if (node.resolveSkyFromCloudCover) {
            cloudSkyChoice(node.conditions, weights, cloudCondition)?.let { return it.first }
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
