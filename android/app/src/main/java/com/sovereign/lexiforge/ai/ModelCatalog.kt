package com.sovereign.lexiforge.ai

/** Verified Hugging Face direct-download Q4_K_M GGUFs. */
enum class GgufTier(
    val label: String,
    val fileName: String,
    val url: String,
    val sizeMb: Long,
    val expectedBytes: Long,
    val nCtx: Int,
    val description: String,
) {
    LITE(
        label = "LITE",
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        sizeMb = 491,
        expectedBytes = 491_400_032L,
        nCtx = 1024,
        description = "0.5B · ~0.5 GB · fastest on 4 GB devices",
    ),
    BALANCED(
        label = "BALANCED",
        fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
        url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
        sizeMb = 1117,
        expectedBytes = 1_117_320_736L,
        nCtx = 2048,
        description = "1.5B · ~1.1 GB · best quality/size balance",
    ),
    PRO(
        label = "PRO",
        fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
        url = "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
        sizeMb = 2105,
        expectedBytes = 2_104_932_768L,
        nCtx = 2048,
        description = "3B · ~2.1 GB · highest quality, 8 GB+ devices",
    ),
    ;

    companion object {
        fun fromFileName(name: String): GgufTier? =
            values().firstOrNull { it.fileName.equals(name, ignoreCase = true) }
    }
}
