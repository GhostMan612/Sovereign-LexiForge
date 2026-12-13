// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

import android.content.Context
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.sovereign.lexiforge.data.lexicon.DownloadIntegrity
import com.sovereign.lexiforge.util.PerfTrace
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Real on-device llama.cpp inference. Detects GGUF models under filesDir/models/
 * and drives the native engine with Moto G-friendly defaults.
 *
 * Prompt is split into a static systemPrefix (persona + compact tool signatures)
 * and a dynamic turnSuffix (user prompt + grounded tool context). The native
 * engine KV-caches the system prefix so turn 2+ skip re-encoding it.
 */
class LocalGgufLlmProvider(
    private val context: Context,
    private val onBusyChange: (Boolean) -> Unit = {},
    private val nCtx: Int = DEFAULT_N_CTX,
    private val nThreads: Int = DEFAULT_N_THREADS,
    private val selectedModel: String? = null,
    private val recommendedTier: GgufTier = GgufTier.LITE,
    private val onDebugLog: ((String) -> Unit)? = null,
    private val personaStore: PersonaMemoryStore? = null,
    /** When set, models resolve from the shared folder first (spec §8, §12); legacy filesDir/models is the fallback. */
    private val sharedStore: SharedGgufStore? = null,
    /** BG-P1: thermal-headroom instrumentation (polling + logging only, no shedding); null disables it. */
    private val thermalGuard: ThermalGuard? = null,
    /** BG-P3: ADPF hint session for the native generate call; null disables it. */
    private val hintSession: InferenceHintSession? = null,
) : LlmProvider {
    override val providerName: String = "On-Board GGUF (llama.cpp)"

    private val modelDir = File(context.filesDir, "models")

    /**
     * Shared-store fd hold (spec §8): the native engine loads from a
     * `/proc/self/fd/<n>` path and stats it on later turns, so the
     * ParcelFileDescriptor must stay open for the model's lifetime. It is
     * closed only in [close] (after nativeClose) or when a different model
     * is resolved. Reused across turns for the same file.
     */
    private var heldModelPfd: ParcelFileDescriptor? = null
    private var heldModelFile: String? = null

    /**
     * Legacy-path trust cache (name:size:mtime -> SHA-256). Re-hashing a
     * multi-GB GGUF on every turn would make a verified model unusable, and
     * the key makes a replaced file re-verify instead of inheriting trust.
     */
    private val legacyVerified = mutableMapOf<String, String>()

    /** A model resolved to a loadable path — legacy file or shared-folder fd. */
    sealed interface ResolvedModel {
        val displayName: String
        val path: String
        data class Legacy(override val path: String, override val displayName: String) : ResolvedModel
        data class Shared(override val path: String, override val displayName: String, val sha256: String?) : ResolvedModel
    }

    /** Decision for one legacy model file, before caching/logging. */
    sealed interface LegacyTrust {
        data class Verified(val sha256: String) : LegacyTrust
        data class RefusedUnknown(val sha256: String) : LegacyTrust
        data class Mismatch(val expected: String, val actual: String) : LegacyTrust
        data object Unreadable : LegacyTrust
    }

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    /**
     * M4: one generation at a time per provider instance. The JNI side already
     * holds `g_mutex` for the whole generate call (jni.cpp), so concurrent
     * turns stall rather than crash — but without this lock a cancelled turn
     * keeps the native engine busy while a new turn queues behind it with no
     * way to bail out. `Mutex.withLock` is cancellable, so a turn cancelled
     * while queued throws instead of waiting out the in-flight generation.
     * SW-K1: this lock is per provider instance, and across an engine swap
     * two instances exist at once (retired, closing on IO; new, generating)
     * — the lock alone cannot stop a retired close from cancelling the new
     * provider's turn. That is the generation key's job ([beginGeneration]):
     * the native cancel flag is keyed per generation, not shared.
     */
    private val generationMutex = Mutex()

    /**
     * SW-K1: this provider's identity in the native generation-key space.
     * Instance ids are allocated once per provider, never reused.
     */
    private val instanceId: Long = nextInstanceId.incrementAndGet()
    private val generationSequence = AtomicLong(0)

    /**
     * SW-K1: key of the generation currently running on this provider, or
     * [NO_GENERATION_KEY] when idle. Written at generation start (inside the
     * generation lock) and cleared when the generation ends, so
     * [cancelGeneration] and [close] can name exactly the generation they
     * mean — never a fresh generation on a swapped-in provider.
     */
    @Volatile
    private var currentGenerationKey: Long = NO_GENERATION_KEY

    /**
     * SW-K1: allocate this generation's key and record it as in-flight.
     * Called inside [withGenerationLock] at the start of [complete].
     */
    internal fun beginGeneration(): Long {
        val key = generationKey(instanceId, generationSequence.incrementAndGet())
        currentGenerationKey = key
        return key
    }

    /**
     * SW-K1: clear the in-flight key, but only if it is still this
     * generation's. A stale end (e.g. a superseded generation finishing
     * after its replacement started) must not clear the live key.
     */
    internal fun endGeneration(key: Long) {
        if (currentGenerationKey == key) currentGenerationKey = NO_GENERATION_KEY
    }

    /** Test seam: the key a cancel would name right now, or [NO_GENERATION_KEY]. */
    internal fun inFlightGenerationKey(): Long = currentGenerationKey

    /**
     * M4: runs [block] with generation serialised. Internal so JVM unit tests
     * can exercise the mechanism directly: the JNI engine is unavailable on
     * the JVM, so `complete()` itself cannot run there.
     */
    internal suspend fun <T> withGenerationLock(block: suspend () -> T): T =
        generationMutex.withLock { block() }

    fun modelInfo(): List<Pair<String, Long>> =
        modelDir.takeIf { it.isDirectory }
            ?.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) }
            ?.map { it.name to it.length() }
            ?.sortedBy { it.first }
            ?: emptyList()

    /**
     * Resolve the model for this turn (spec §8, §12). When a shared folder
     * grant is held, the shared scan wins: the explicit [selectedModel] when
     * it is present there, otherwise the suggester's pick. Verification
     * failures throw [OnDeviceAiException] — a mismatched file is never
     * loaded, and never silently replaced by another model. When no shared
     * model resolves (no grant, nothing present, suggestion is a download),
     * the legacy filesDir/models selection is the fallback, so un-migrated
     * models keep working until the user moves them.
     */
    private suspend fun resolveModel(): ResolvedModel? {
        val store = sharedStore
        if (store != null && store.hasGrant()) {
            val scan = store.scan()
            val profile = runCatching { DeviceSpecInspector(context).inspect() }
                .map { DeviceProfile(totalRamMb = it.totalRamMb, availableRamMb = it.availableRamMb, cpuCores = it.cpuCores) }
                .getOrElse { DeviceProfile(totalRamMb = 0L, availableRamMb = 0L, cpuCores = 0) }
            val chosen: SharedGgufStore.ModelInfo? = if (selectedModel != null) {
                scan.models.firstOrNull { it.file == selectedModel }
            } else {
                val present = scan.models.map { info ->
                    ModelCandidate(
                        file = info.file,
                        name = info.name,
                        paramsB = info.paramsB,
                        bytes = info.bytes,
                        quant = info.quant,
                        fileType = 15, // GGUF MOSTLY_Q4_K_M
                        verified = info.verified,
                        present = true,
                        tier = GgufTier.fromFileName(info.file),
                    )
                }
                when (val suggestion = GgufTier.suggest(profile, present)) {
                    // Only a present model can load; a download recommendation
                    // or nothing-fitting falls through to the legacy dir.
                    is Suggestion.Recommended ->
                        if (suggestion.candidate.present) scan.models.firstOrNull { it.file == suggestion.candidate.file } else null
                    is Suggestion.NoneAvailable -> null
                }
            }
            if (chosen != null) return verifyAndOpenShared(store, chosen)
        }
        val selected = selectModelFile(modelInfo(), selectedModel, recommendedTier) ?: return null
        val legacyFile = File(modelDir, selected)
        verifyLegacyModelFile(legacyFile)
        return ResolvedModel.Legacy(legacyFile.absolutePath, selected)
    }

    /**
     * GGUF trust gate for the legacy filesDir/models path (the shared path
     * has its own gate in [verifyAndOpenShared]). Catalog-pinned files must
     * match their SHA-256; a file no catalog knows is refused - it can go to
     * the shared folder, where Settings confirms it per hash. Verified files
     * are cached for the process. Never loads an unverified model.
     */
    private fun verifyLegacyModelFile(file: File) {
        val expected = GgufTier.fromFileName(file.name)?.expectedSha256
        val cacheKey = "${file.name}:${file.length()}:${file.lastModified()}"
        synchronized(legacyVerified) { legacyVerified[cacheKey] }?.let { cached ->
            if (expected == null || !cached.equals(expected, ignoreCase = true)) {
                throw OnDeviceAiException("Model failed verification: ${file.name}. It will not be loaded.")
            }
            return
        }
        when (val trust = evaluateLegacyTrust(file, expected)) {
            is LegacyTrust.Verified -> {
                synchronized(legacyVerified) { legacyVerified[cacheKey] = trust.sha256 }
                onDebugLog?.invoke("model_trust file=${file.name} sha256=${trust.sha256} decision=verified")
            }
            is LegacyTrust.RefusedUnknown -> {
                onDebugLog?.invoke("model_trust file=${file.name} sha256=${trust.sha256} decision=refused-unknown")
                throw OnDeviceAiException(
                    "Model ${file.name} is not a known catalog model (SHA-256 ${trust.sha256}). " +
                        "It will not be loaded. Move it to the shared models folder and confirm it in Settings → Models.",
                )
            }
            is LegacyTrust.Mismatch -> {
                onDebugLog?.invoke("model_trust file=${file.name} sha256=${trust.actual} decision=refused-mismatch")
                throw OnDeviceAiException(
                    "Model failed verification: ${file.name} does not match the expected SHA-256. It will not be loaded.",
                )
            }
            LegacyTrust.Unreadable -> throw OnDeviceAiException(
                "Model failed verification: ${file.name} could not be read for hashing.",
            )
        }
    }

    /**
     * Verify-before-load (spec §8) + fd hold. The catalog SHA-256 is
     * authoritative for catalog tiers: a file the index already marks
     * verified against that pin loads without a re-hash; any other file is
     * stream-hashed and compared, then recorded verified on a match. A
     * mismatch throws — the file is never loaded. A file no catalog knows
     * loads only after the user confirms its hash in Settings (§11).
     * The model is never copied to app cache for loading.
     */
    private fun verifyAndOpenShared(store: SharedGgufStore, info: SharedGgufStore.ModelInfo): ResolvedModel {
        val tier = GgufTier.fromFileName(info.file)
        val expectedSha = tier?.expectedSha256
        val sha: String? = when {
            info.verified && expectedSha != null &&
                info.sha256?.equals(expectedSha, ignoreCase = true) == true -> info.sha256
            expectedSha != null -> {
                // The index's recorded SHA is advisory, never trusted here:
                // a false entry claiming the pin would bypass verification.
                // Stream-hash the actual file, compare to the catalog pin,
                // record verified on a match (later loads then skip the hash).
                val actual = runCatching { store.sha256Of(info.uri) }.getOrNull()
                    ?: throw OnDeviceAiException("Model failed verification: ${info.file} could not be read for hashing.")
                if (!actual.equals(expectedSha, ignoreCase = true)) {
                    throw OnDeviceAiException(
                        "Model failed verification: ${info.file} does not match the expected SHA-256. It will not be loaded.",
                    )
                }
                store.recordVerified(info.file, actual)
                actual
            }
            else -> {
                // No catalog pin exists for this file, so the recorded SHA
                // (computed by a scan streaming the file) is what the
                // confirmation dialog shows. Re-hashing a multi-GB file on
                // every turn would make confirmed-unknown models unusable.
                val actual = info.sha256 ?: runCatching { store.sha256Of(info.uri) }.getOrNull()
                    ?: throw OnDeviceAiException("Model failed verification: ${info.file} could not be read for hashing.")
                if (!store.isUnknownConfirmed(actual)) {
                    throw UnknownModelConfirmationRequired(info.file, actual)
                }
                actual
            }
        }
        // Reuse the held fd across turns for the same file; open a new one
        // only when the model changes. The fd stays open while the model is
        // loaded — the native engine stats the /proc/self/fd path.
        if (heldModelFile != info.file || heldModelPfd == null) {
            heldModelPfd?.let { runCatching { it.close() } }
            heldModelPfd = store.openModelFd(info)
            heldModelFile = info.file
        }
        val pfd = heldModelPfd
            ?: throw OnDeviceAiException("Could not open ${info.file} in the shared folder.")
        return ResolvedModel.Shared(store.fdPath(pfd), info.file, sha)
    }

    override suspend fun complete(
        prompt: String,
        toolContextJson: String,
        tools: List<ToolSpec>,
    ): LlmResponse = withContext(Dispatchers.Default) {
        val resolved = try {
            resolveModel()
        } catch (e: UnknownModelConfirmationRequired) {
            return@withContext LlmResponse(
                content = "The model ${e.file} is not a known catalog model (SHA-256 ${e.sha256}). " +
                    "Confirm it in Settings → Models before loading.",
                requiresModelSetup = true,
            )
        }
        if (resolved == null) {
            return@withContext LlmResponse(content = MODEL_SETUP_MESSAGE, requiresModelSetup = true)
        }
        if (!nativeAvailable) {
            throw OnDeviceAiException("The on-device AI library is unavailable for this device. Use offline commands or install a compatible build.")
        }

        // M4: one generation at a time. The busy flag is set inside the lock
        // so it reflects actual generation, not time spent queued behind
        // another turn.
        withGenerationLock {
            _isLoading.value = true
            onBusyChange(true)
            // SW-K1: key this generation before any native call, so a
            // turn-cancel or a retired-provider close can name exactly this
            // generation — never a later one.
            val generationKey = beginGeneration()
            try {
                val modelPath = resolved.path
                // PF-1 (PF-M1): prompt budgeting (includes the native token
                // count, which touches the model) and the native generate
                // call, which loads the GGUF on the first turn and generates
                // on every turn. Separate slices so a slow first turn (load)
                // reads apart from slow later turns (decode).
                val prepared = PerfTrace.section("LexiForge.gguf.prepare") {
                    buildBudgetedPrompt(
                        prompt, toolContextJson, tools, personaStore?.soulPromptSlice().orEmpty(), nCtx,
                    ) { prefix, suffix ->
                        val count = nativeTokenCount(modelPath, prefix, suffix, nCtx, nThreads)
                        if (count < 0) throw OnDeviceAiException("The on-device model could not prepare this request. Check the installed model in Settings.")
                        count
                    }
                }
                onDebugLog?.invoke("prompt_budget input_tokens=${prepared.inputTokens} reserved_output=$DEFAULT_MAX_TOKENS n_ctx=$nCtx shortened=${prepared.shortened} compacted=${prepared.compacted}")
                // M4: bail before the blocking native call if the turn was
                // cancelled during prompt budgeting. In-flight native generation
                // polls the JNI cancel flag for this generation's key (set by
                // cancelGeneration on turn-cancel, or by nativeClose for the
                // closing provider's own generation) per token and returns
                // GGUF_CANCELLED; the check after the call additionally stops
                // a stale result being parsed and spoken.
                ensureActive()
                // BG-P1: sample headroom for the duration of the native
                // generate call; the outer finally stops the guard.
                thermalGuard?.start()
                // BG-P3: ADPF hint session for the generate call; closed
                // (with the actual duration reported) when it returns.
                val generateStartedNanos = System.nanoTime()
                val raw = try {
                    hintSession?.begin()
                    PerfTrace.section("LexiForge.gguf.generate") {
                        nativeGenerateWithPrefix(
                            modelPath,
                            prepared.systemPrefix,
                            prepared.turnSuffix,
                            nCtx,
                            nThreads,
                            DEFAULT_MAX_TOKENS,
                            generationKey,
                        )
                    }
                } finally {
                    hintSession?.let {
                        it.reportActualWorkDuration(System.nanoTime() - generateStartedNanos)
                        it.close()
                    }
                }
                ensureActive()
                onDebugLog?.invoke("model=${resolved.displayName} raw=${raw.take(500)}")
                val parsed = validateParsedCalls(parseGenerated(raw), tools)
                onDebugLog?.invoke("model=${resolved.displayName} parsed calls=${parsed.toolCalls.map { it.name }} malformed=${parsed.malformedToolCalls.size} content=${parsed.content.take(200)}")
                parsed
            } finally {
                thermalGuard?.stop()
                endGeneration(generationKey)
                _isLoading.value = false
                onBusyChange(false)
            }
        }
    }

    /**
     * SW-K2: ask the native engine to stop the generation running now,
     * without destroying it — the loaded model stays warm, so the next turn
     * does not pay a cold reload. A no-op when no generation is in flight on
     * this provider (there is nothing to stop) and on the JVM (native lib
     * absent). Idempotent: naming the same key twice is the same request.
     */
    override fun cancelGeneration() {
        val key = currentGenerationKey
        if (key != NO_GENERATION_KEY) requestNativeCancel(key)
    }

    internal fun requestNativeCancel(key: Long) {
        if (nativeAvailable) runCatching { nativeCancelGeneration(key) }
    }

    /**
     * R2 (grill decision 12 Dec 2026): release the native engine so the
     * process heap is freed while backgrounded; the next [complete] reloads
     * lazily (the JNI layer reopens the model on the next native call).
     * Unlike [close], this does NOT retire the provider: the shared-store
     * fd hold and the next turn's resolve are untouched. Non-blocking: if a
     * generation is in flight it is cancelled first and the close waits for
     * the generation lock on the caller's thread — callers must invoke this
     * off Main (see `LexiForgeApp.releaseEngineInBackground`). A no-op when
     * the native library is unavailable (JVM tests).
     */
    fun releaseEngine() {
        if (!nativeAvailable) return
        val key = currentGenerationKey
        if (key != NO_GENERATION_KEY) requestNativeCancel(key)
        // Serialize with generations: a turn starting concurrently either
        // completes first (then we close) or waits on the lock until this
        // close has run (then it reloads). runBlocking is deliberate — the
        // close itself is quick once the cancelled generation unwinds.
        kotlinx.coroutines.runBlocking { generationMutex.withLock { } }
        runCatching { nativeClose(currentGenerationKey) }
    }

    override fun close() {
        // SW-K1: name this provider's own in-flight generation (or none,
        // when idle). The native close must never cancel a fresh generation
        // on a swapped-in provider; the key is what guarantees it.
        val key = currentGenerationKey
        if (nativeAvailable) runCatching { nativeClose(key) }
        // Shared-store fd hold: close only after nativeClose — the engine
        // stats the /proc/self/fd path while the model is loaded.
        heldModelPfd?.let { runCatching { it.close() } }
        heldModelPfd = null
        heldModelFile = null
    }

    companion object {
        const val DEFAULT_N_CTX = 2048
        const val DEFAULT_N_THREADS = 2
        const val DEFAULT_MAX_TOKENS = 192

        /** LA-m3: compact the tool context once the prompt passes 75% of the context window. */
        const val COMPACTION_FRACTION = 0.75

        /** No generation in flight on this provider; never a real key. */
        const val NO_GENERATION_KEY = 0L

        private val nextInstanceId = AtomicLong(0)

        /**
         * SW-K1: one key per (provider instance, generation sequence). Keys
         * are nonzero and never reused, so a native cancel naming a key can
         * only ever match the generation it was issued for.
         */
        internal fun generationKey(instanceId: Long, sequence: Long): Long =
            (instanceId shl 32) or (sequence and 0xFFFFFFFFL)

        /**
         * Pick the model file to load. The user's selected model wins when it is
         * installed and fits the device RAM; otherwise the largest installed
         * tier compatible with device RAM; never the alphabetically first file.
         * Unknown filenames (e.g. a future fine-tune) are classed by size.
         */
        fun selectModelFile(
            models: List<Pair<String, Long>>,
            selectedFile: String?,
            maxTier: GgufTier,
        ): String? {
            if (models.isEmpty()) return null
            selectedFile?.let { wanted ->
                val found = models.firstOrNull { it.first == wanted }
                if (found != null && tierForFile(found).ordinal <= maxTier.ordinal) return found.first
            }
            val compatible = models.filter { tierForFile(it).ordinal <= maxTier.ordinal }
            if (compatible.isNotEmpty()) {
                return compatible.maxWithOrNull(
                    compareBy<Pair<String, Long>> { tierForFile(it).ordinal }.thenBy { it.second },
                )?.first
            }
            // Nothing fits RAM: try the smallest installed file rather than nothing.
            return models.minByOrNull { it.second }?.first
        }

        private fun tierForFile(model: Pair<String, Long>): GgufTier {
            GgufTier.fromFileName(model.first)?.let { return it }
            val mb = model.second / 1_048_576
            return when {
                mb <= 800 -> GgufTier.LITE
                mb <= 1600 -> GgufTier.BALANCED
                else -> GgufTier.PRO
            }
        }

        /**
         * GGUF trust policy for the legacy path: a catalog pin is
         * authoritative, an unknown file is never trusted. Pure so the
         * policy is unit-testable without the native engine.
         */
        internal fun evaluateLegacyTrust(file: File, expectedSha256: String?): LegacyTrust {
            val actual = runCatching { DownloadIntegrity.sha256Hex(file) }.getOrNull()
                ?: return LegacyTrust.Unreadable
            return when {
                expectedSha256 == null -> LegacyTrust.RefusedUnknown(actual)
                actual.equals(expectedSha256, ignoreCase = true) -> LegacyTrust.Verified(actual)
                else -> LegacyTrust.Mismatch(expectedSha256, actual)
            }
        }

        /** Compact 1-line tool signatures for the on-device system prefix. */
        private val TOOL_SIGNATURES = mapOf(
            "lookup_word" to "lookup_word(lemma)",
            "find_rhymes" to "find_rhymes(word, syllables?)",
            "get_ontology" to "get_ontology(word, relation)",
            "trace_etymology" to "trace_etymology(word)",
            "get_etymology" to "get_etymology(word)",
            "find_root_cousins" to "find_root_cousins(word)",
            "reverse_search" to "reverse_search(keywords)",
            "pin_to_mindmap" to "pin_to_mindmap(word, branch_type?)",
            "speak_word" to "speak_word(word, mode?)",
            "open_word" to "open_word(word, target?)",
            "remember_preference" to "remember_preference(fact)",
        )

        /** Stable for the same allowed tools, independent of turn text or cloud schema metadata. */
        fun buildSystemPrefix(tools: List<ToolSpec>, soulSlice: String = ""): String {
            val allowedNames = tools.map { it.name }.toSet()
            val signatures = TOOL_SIGNATURES.filterKeys { it in allowedNames }.values
            return buildString {
                append("<|im_start|>system\n")
                append("You are LexiForge, an offline-first linguistic assistant. ")
                append("Call tools for definitions, rhymes, ontology and etymology. ")
                append("Never invent roots or rhymes. Keep replies to 1-3 vivid sentences.\n")
                if (soulSlice.isNotBlank()) {
                    append(PersonaMemoryStore.bounded(PersonaMemoryStore.promptText(soulSlice), 320))
                    append('\n')
                }
                if (signatures.isEmpty()) {
                    append("No tools available. Answer using the provided context without tool calls.\n")
                } else {
                    append("Tools:\n")
                    append(signatures.joinToString("\n"))
                    append("\nEmit tool calls as <tool_call>{\"name\":\"...\",\"args\":{...}}</tool_call>\n")
                }
                append("<|im_end|>\n")
            }
        }

        /** Put context before the request so identical leading context can reuse native KV cells. */
        fun buildTurnSuffix(prompt: String, toolContextJson: String): String {
            return buildString {
                append("<|im_start|>user\n")
                append("Tool context: ")
                append(PersonaMemoryStore.promptText(toolContextJson.ifBlank { "{}" }))
                append("\nRequest: ")
                append(PersonaMemoryStore.promptText(prompt))
                append("<|im_end|>\n")
                append("<|im_start|>assistant\n")
            }
        }

        data class BudgetedPrompt(
            val systemPrefix: String,
            val turnSuffix: String,
            val inputTokens: Int,
            val shortened: Boolean,
            /** LA-m3: true when the 75% compaction pass below shrank the tool context. */
            val compacted: Boolean,
        )

        /**
         * Exact tokenizer budget, including ChatML/BOS and reserved generation headroom.
         * Soul fitting depends ONLY on Soul/tools/nCtx, never on turn data, preserving the KV key.
         * Shrink valid JSON first, then unusually long utterances; never slice token IDs or ChatML.
         */
        fun buildBudgetedPrompt(
            prompt: String,
            toolContextJson: String,
            tools: List<ToolSpec>,
            soulSlice: String,
            nCtx: Int,
            maxTokens: Int = DEFAULT_MAX_TOKENS,
            countTokens: (String, String) -> Int,
        ): BudgetedPrompt {
            require(nCtx >= 512 && maxTokens in 1 until nCtx)
            val limit = nCtx - maxTokens - 16
            var soul = PersonaMemoryStore.bounded(soulSlice, 320)
            var prefix = buildSystemPrefix(tools, soul)
            val minimalSuffix = buildTurnSuffix("", "{}")
            while (countTokens(prefix, minimalSuffix) > limit - 64 && soul.isNotEmpty()) {
                soul = PersonaMemoryStore.bounded(soul, soul.length / 2)
                prefix = buildSystemPrefix(tools, soul)
            }
            check(countTokens(prefix, minimalSuffix) <= limit) { "The static on-device prompt does not fit the configured context" }
            var text = PersonaMemoryStore.bounded(prompt, if (nCtx <= 1024) 768 else 2048)
            var context = ToolContextBudget.fitJson(toolContextJson, ToolContextBudget.maxCharsFor(nCtx))
            var suffix = buildTurnSuffix(text, context)
            var count = countTokens(prefix, suffix)
            // LA-m3: 75% compaction. Below this threshold the prompt fits
            // with room; above it, compact the tool context FIRST — oldest
            // grounded steps out via fitJson eviction — before touching
            // the user request or the soul. Previously the only overflow
            // handling was the shrink-to-hard-limit loop below (≈90% of
            // nCtx) and, past that, the native hard error
            // ("Prompt exceeds the on-device context window", jni.cpp),
            // which the model could not recover from mid-turn. Compaction
            // at 75% keeps the prompt well inside the window on long
            // turns; the hard error remains only as the backstop for a
            // tokenizer-estimate error.
            var compacted = false
            val compactionLimit = (nCtx * COMPACTION_FRACTION).toInt()
            while (count > compactionLimit && context.length > 2) {
                context = ToolContextBudget.fitJson(context, (context.length / 2).coerceAtLeast(2))
                suffix = buildTurnSuffix(text, context)
                count = countTokens(prefix, suffix)
                compacted = true
            }
            while (count > limit) {
                if (context.length > 2) {
                    context = ToolContextBudget.fitJson(context, (context.length / 2).coerceAtLeast(2))
                } else {
                    text = PersonaMemoryStore.bounded(text, text.length / 2)
                }
                suffix = buildTurnSuffix(text, context)
                count = countTokens(prefix, suffix)
            }
            return BudgetedPrompt(prefix, suffix, count, text != prompt || context != toolContextJson || soul != soulSlice, compacted)
        }

        private val TOOL_CALL = Regex(
            """<tool_call>\s*(\{.*?\})\s*</tool_call>""",
            RegexOption.DOT_MATCHES_ALL,
        )

        /**
         * Native sentinels the JNI generate entry can return (jni.cpp),
         * matched exactly. The old `GGUF_[A-Z_]+` regex over-matched: any
         * exact-match all-caps `GGUF_…` model reply threw instead of being
         * spoken (SW-a1). Note the audit named three sentinels; the set
         * below is all six the generate entry actually returns — the
         * tokenize failure is reachable from the same entry point.
         */
        private val NATIVE_SENTINELS = setOf(
            "GGUF_LOAD_FAILED",
            "GGUF_INVALID_CONFIG",
            "GGUF_TOKENIZE_FAILED",
            "GGUF_CANCELLED",
            "GGUF_DEADLINE",
            "GGUF_DECODE_FAILED",
        )

        /** Splits <tool_call>{json}</tool_call> blocks from the spoken reply. */
        fun parseGenerated(raw: String): LlmResponse {
            val result = raw.trim()
            if (result in NATIVE_SENTINELS) {
                throw OnDeviceAiException(
                    when (result) {
                        "GGUF_LOAD_FAILED" -> "The on-device model could not be loaded. Check storage or download it again in Settings."
                        "GGUF_INVALID_CONFIG" -> "The on-device AI configuration is invalid. Select the recommended tier in Settings."
                        else -> "On-device AI could not complete this request. Retry, or check the model in Settings."
                    },
                )
            }
            if (result.startsWith("Prompt exceeds the on-device context window")) throw OnDeviceAiException(result)
            val calls = mutableListOf<ToolCall>()
            // MB-M1: a block that cannot be parsed, or has no name, used to
            // vanish silently — the model never learned it misfired. Each
            // one is recorded, so the orchestrator can show the model its
            // error next hop instead.
            val malformed = mutableListOf<String>()
            TOOL_CALL.findAll(raw).forEachIndexed { index, match ->
                val callObject = runCatching { JSONObject(match.groupValues[1]) }.getOrNull()
                if (callObject == null) {
                    malformed += "tool call #${index + 1}: unparseable JSON"
                    return@forEachIndexed
                }
                val name = callObject.optString("name")
                if (name.isBlank()) {
                    malformed += "tool call #${index + 1}: missing tool name"
                    return@forEachIndexed
                }
                val arguments = mutableMapOf<String, String>()
                // Accept the former key too, for existing fine-tunes emitting "arguments".
                val args = callObject.optJSONObject("args") ?: callObject.optJSONObject("arguments")
                args?.keys()?.forEach { key -> arguments[key] = args.get(key).toString() }
                calls += ToolCall(name, arguments)
            }
            return LlmResponse(
                content = TOOL_CALL.replace(raw, "").trim(),
                toolCalls = calls,
                malformedToolCalls = malformed,
            )
        }

        /**
         * MB-M2: the hardened schemas reach the on-device provider here.
         * A parsed call whose name is unknown, or whose args fail the
         * tool schema ([ToolArgValidator]), is not executed — it joins
         * the malformed list so the orchestrator shows the model its
         * error next hop (MB-M1). The system prefix keeps its compact
         * signatures (pinned by test: identical regardless of
         * parametersJson, no JSON schema in the prefix) — the schemas are
         * consumed at parse time, not printed into the prefix.
         */
        internal fun validateParsedCalls(parsed: LlmResponse, tools: List<ToolSpec>): LlmResponse {
            if (parsed.toolCalls.isEmpty()) return parsed
            val specs = tools.associateBy { it.name }
            val valid = mutableListOf<ToolCall>()
            val malformed = parsed.malformedToolCalls.toMutableList()
            for (call in parsed.toolCalls) {
                val spec = specs[call.name]
                if (spec == null) {
                    malformed += "'${call.name}': unknown tool"
                    continue
                }
                val violations = ToolArgValidator.validate(call, spec)
                if (violations.isEmpty()) valid += call
                else malformed += "'${call.name}': ${violations.joinToString("; ")}"
            }
            return parsed.copy(toolCalls = valid, malformedToolCalls = malformed)
        }

        private val nativeAvailable: Boolean = runCatching {
            System.loadLibrary("lexiforge_llama")
            true
        }.getOrDefault(false)

        @JvmStatic
        private external fun nativeTokenCount(
            modelPath: String,
            systemPrefix: String,
            turnSuffix: String,
            nCtx: Int,
            nThreads: Int,
        ): Int

        @JvmStatic
        private external fun nativeGenerateWithPrefix(
            modelPath: String,
            systemPrefix: String,
            turnSuffix: String,
            nCtx: Int,
            nThreads: Int,
            maxTokens: Int,
            generationKey: Long,
        ): String

        /**
         * SW-K1: closes the engine, first requesting cancellation of this
         * provider's own in-flight generation (or nothing, when idle).
         * The key is what keeps a retired close from cancelling a fresh
         * generation on a swapped-in provider.
         */
        @JvmStatic
        private external fun nativeClose(generationKey: Long)

        /**
         * SW-K2: the book's dedicated abort entry — sets the native cancel
         * flag for the named generation WITHOUT destroying the engine.
         */
        @JvmStatic
        private external fun nativeCancelGeneration(generationKey: Long)
    }
}

/**
 * The chosen model is not in the catalog and the user has not confirmed its
 * hash yet (spec §11). [complete] turns this into a "confirm it in
 * Settings → Models" reply; the Settings screen shows the file and its
 * SHA-256 and records the confirmation via
 * [SharedGgufStore.confirmUnknown].
 *
 * Extends [IllegalStateException] directly: [OnDeviceAiException] is final
 * and cannot be subclassed, and this is caught by name in [complete]
 * before it could propagate anywhere an [OnDeviceAiException] catch
 * would matter.
 */
class UnknownModelConfirmationRequired(val file: String, val sha256: String) :
    IllegalStateException(
        "Model $file is not a known catalog model (SHA-256 $sha256). " +
            "Confirm it in Settings → Models before loading.",
    )
