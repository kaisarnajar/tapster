package com.kaisarnajar.tapster.llm.local

/** One file a model needs, as published on Hugging Face. */
data class ModelFile(
    val fileName: String,
    val url: String,
    val sizeBytes: Long,
    val sha256: String
)

/** An on-device model Tapster can run with LiteRT-LM. */
data class ModelInfo(
    val id: String,
    val name: String,
    val description: String,
    val files: List<ModelFile>,
    /** Smallest phone (total RAM) it runs well on. */
    val minRamGb: Int,
    /** Takes a screenshot as well as text. */
    val vision: Boolean,
    val licenseUrl: String,
    val pageUrl: String
) {
    val sizeBytes: Long get() = files.sumOf { it.sizeBytes }
}

/** The same open Gemma 4 builds Second Brain uses: Apache 2.0, no Hugging Face login needed. */
object ModelCatalog {

    private const val HF = "https://huggingface.co"
    private fun hfFile(repo: String, file: String) = "$HF/$repo/resolve/main/$file"

    val GEMMA_4_E2B = ModelInfo(
        id = "gemma-4-e2b",
        name = "Gemma 4 E2B",
        description = "Recommended. Runs on phones with 6 GB of RAM or more; reads screenshots too.",
        files = listOf(
            ModelFile(
                fileName = "gemma-4-E2B-it.litertlm",
                url = hfFile("litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm"),
                sizeBytes = 2_481_831_936,
                sha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
            )
        ),
        minRamGb = 6,
        vision = true,
        licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
        pageUrl = "$HF/litert-community/gemma-4-E2B-it-litert-lm"
    )

    val GEMMA_4_E4B = ModelInfo(
        id = "gemma-4-e4b",
        name = "Gemma 4 E4B",
        description = "Better decisions, slower. For phones with 12 GB of RAM.",
        files = listOf(
            ModelFile(
                fileName = "gemma-4-E4B-it.litertlm",
                url = hfFile("litert-community/gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it.litertlm"),
                sizeBytes = 3_486_040_064,
                sha256 = "5fe10535721076d52470ace26f54952b1648fbbaf5e56f707e5432a74dc5bd1d"
            )
        ),
        minRamGb = 12,
        vision = true,
        licenseUrl = "https://www.apache.org/licenses/LICENSE-2.0",
        pageUrl = "$HF/litert-community/gemma-4-E4B-it-litert-lm"
    )

    val all: List<ModelInfo> = listOf(GEMMA_4_E2B, GEMMA_4_E4B)

    fun byId(id: String): ModelInfo? = all.firstOrNull { it.id == id }

    /** E2B unless the phone has room for E4B. */
    fun defaultModel(totalRamGb: Double): ModelInfo =
        if (totalRamGb + 0.5 >= GEMMA_4_E4B.minRamGb) GEMMA_4_E4B else GEMMA_4_E2B
}
