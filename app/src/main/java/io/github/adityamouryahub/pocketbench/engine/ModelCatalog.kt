package io.github.adityamouryahub.pocketbench.engine

import io.github.adityamouryahub.pocketbench.core.ModelSpec

/** A model the app can download. Sizes are approximate and only shown to help choose. */
data class CatalogModel(
    val id: String,
    val name: String,
    val url: String,
    val approxMegabytes: Int?,
) {
    val fileName: String get() = url.substringAfterLast('/').substringBefore('?')

    val spec: ModelSpec get() = ModelSpec(id, name, fileName, quantizationOf(fileName))

    companion object {
        private val QUANTIZATION = Regex("""(?i)(?:^|[-._])((?:UD-)?(?:I?Q\d+(?:_[A-Z0-9]+)*|BF16|F16|F32))(?=[-._]|$)""")

        /** Read from the file name, which is only a label. The file's hash is what identifies it. */
        fun quantizationOf(fileName: String): String =
            QUANTIZATION.findAll(fileName.removeSuffix(".gguf")).lastOrNull()?.groupValues?.get(1)?.uppercase() ?: "unknown"

        /** Null with a reason-free result when the text is not a direct https link to a GGUF file. */
        fun fromUrl(text: String): CatalogModel? {
            val url = text.trim()
            if (!url.startsWith("https://") || url.any { it.isWhitespace() }) return null
            val file = url.substringAfterLast('/').substringBefore('?')
            if (!file.endsWith(".gguf", ignoreCase = true)) return null
            val base = file.dropLast(".gguf".length)
            val id = base.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-', '.', '_')
            if (id.isEmpty()) return null
            return CatalogModel(id, base.replace('_', ' '), url, approxMegabytes = null)
        }

        val BUILT_IN =
            listOf(
                CatalogModel(
                    "lfm2.5-230m-q4_k_m",
                    "LFM2.5 230M",
                    "https://huggingface.co/LiquidAI/LFM2.5-230M-GGUF/resolve/main/LFM2.5-230M-Q4_K_M.gguf",
                    153,
                ),
                CatalogModel(
                    "qwen3.5-0.8b-q4_k_m",
                    "Qwen3.5 0.8B",
                    "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/Qwen3.5-0.8B-Q4_K_M.gguf",
                    533,
                ),
                CatalogModel(
                    "lfm2.5-1.2b-instruct-q4_k_m",
                    "LFM2.5 1.2B Instruct",
                    "https://huggingface.co/LiquidAI/LFM2.5-1.2B-Instruct-GGUF/resolve/main/LFM2.5-1.2B-Instruct-Q4_K_M.gguf",
                    null,
                ),
                CatalogModel(
                    "qwen3.5-2b-q4_k_m",
                    "Qwen3.5 2B",
                    "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_K_M.gguf",
                    1281,
                ),
            )
    }
}
