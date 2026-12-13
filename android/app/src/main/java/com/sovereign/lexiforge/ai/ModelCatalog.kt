// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai

/** Verified Hugging Face direct-download Q4_K_M GGUFs. */
enum class GgufTier(
    val label: String,
    val fileName: String,
    val url: String,
    val sizeMb: Long,
    val expectedBytes: Long,
    val expectedSha256: String,
    val nCtx: Int,
    val description: String,
    /**
     * License of the model weights (LC-M1). LITE/BALANCED are Apache-2.0;
     * PRO is the Qwen Research License (non-commercial only).
     */
    val license: String,
    /**
     * LC-D1 decision (12 Dec 2026): PRO stays in the catalog with verified
     * pins but is shelved — never offered for download in-app while its
     * license is non-commercial. UI tier lists and the suggester filter on
     * this flag; lifting the shelve is a one-line change after qualified
     * license review. See docs/decisions/grill-decisions-2026-12-12.md.
     */
    val offered: Boolean = true,
    /** Parameter count in billions — the suggester's fit input (0.5 / 1.5 / 3.0). */
    val paramsB: Double,
) {
    LITE(
        label = "LITE",
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        sizeMb = 491,
        expectedBytes = 491_400_032L,
        expectedSha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
        nCtx = 1024,
        description = "0.5B · ~0.5 GB · fastest on 4 GB devices",
        license = "Apache-2.0",
        paramsB = 0.5,
    ),
    BALANCED(
        label = "BALANCED",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        sizeMb = 1117,
        expectedBytes = 1_117_320_736L,
        expectedSha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
        nCtx = 2048,
        description = "1.5B · ~1.1 GB · best quality/size balance",
        license = "Apache-2.0",
        paramsB = 1.5,
    ),
    PRO(
        label = "PRO",
        fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
        url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
        sizeMb = 2105,
        expectedBytes = 2_104_932_768L,
        expectedSha256 = "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d",
        nCtx = 2048,
        description = "3B · ~2.1 GB · highest quality, 8 GB+ devices",
        license = "Qwen Research License (non-commercial)",
        offered = false,
        paramsB = 3.0,
    ),
    ;

    companion object {
        fun fromFileName(name: String): GgufTier? =
            values().firstOrNull { it.fileName.equals(name, ignoreCase = true) }

        /**
         * Whether [sha256] is any catalog tier's pinned hash. Used to keep the
         * "not a catalog model" warning honest: a file is catalog-known by its
         * content hash, not by its file name.
         */
        fun isCatalogSha256(sha256: String): Boolean =
            values().any { it.expectedSha256.equals(sha256, ignoreCase = true) }

        /**
         * Shared-store scan/suggest (spec §6, §12): the catalog's tiers as
         * download candidates — present files come from the shared-folder
         * scan ([SharedGgufStore.scan]) and are passed in as [present].
         * Never suggests a 3B+ model on a device with 8 GB RAM or less.
         */
        /** Offered tiers only: shelved tiers ([offered] = false, LC-D1) are never download candidates or suggestions. */
        fun catalogCandidates(): List<ModelCandidate> = values().filter { it.offered }.map { tier ->
            ModelCandidate(
                file = tier.fileName,
                name = tier.label,
                paramsB = tier.paramsB,
                bytes = tier.expectedBytes,
                quant = "Q4_K_M",
                fileType = 15, // GGUF MOSTLY_Q4_K_M
                verified = false,
                present = false,
                tier = tier,
            )
        }

        /** Suggest the best-fitting model for [profile] from [present] scanned files plus the catalog. */
        fun suggest(profile: DeviceProfile, present: List<ModelCandidate>): Suggestion =
            ModelSuggester.suggest(catalogCandidates() + present, profile)
    }
}
