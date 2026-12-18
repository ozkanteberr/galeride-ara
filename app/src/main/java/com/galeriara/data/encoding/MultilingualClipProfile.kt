package com.galeriara.data.encoding

import com.galeriara.core.ModelIdentity

/** Pinned runtime manifest. Update all components and the revision together. */
object MultilingualClipProfile {
    /**
     * The revision names the model pair and preprocessing contract. The shipped visual file stores the same
     * weights as FP16 initializers that ONNX Runtime casts back to FP32 at load; its vectors match the FP32
     * export (cosine 1.0 on the A14 set), so both files share this identity and existing indexes stay valid.
     */
    val identity = ModelIdentity(
        id = "clip-vit-b32-multilingual-v1",
        revision = "b01d72b7de9160a38730f6a8102bbbcbc799bb5a153caf9df6e21eec302a310d",
        dimensions = 512,
    )

    /** Shipped visual graph: FP16-stored weights, FP32 compute (tools/prepare_app_models.py). */
    const val VISUAL_SHA256 = "b264d691b73f80de44544cb71f8cc7513e806bc7c828344b71298473c951bba2"
    /** Original FP32 export used by the numerical validation tests and older developer installs. */
    const val VISUAL_FP32_SHA256 = "4bd22c1cab0e6b2a725a3d9e729c3a3c0338f5a2ecf34349cbed4c6aeaeb17bd"
    val VISUAL_ACCEPTED_SHA256 = setOf(VISUAL_SHA256, VISUAL_FP32_SHA256)
    const val TEXT_SHA256 = "fbc8fbeaa5237d96bd1bf430057c70d34de8334a463e933a5faa305f6caeed9c"
    const val DENSE_SHA256 = "e5f6548cbcef6c62631b3946d89042ab4c8451762c7bb0a3be11eb6c480b686d"
    const val VOCAB_SHA256 = "fe0fda7c425b48c516fc8f160d594c8022a0808447475c1a7c6d6479763f310c"
    const val OUTPUT_NAME = "last_hidden_state"

    /**
     * ONNX Runtime CPU threads = performance cores (max frequency >= 80% of the fastest core), 2..4.
     * On big.LITTLE phones extra threads on efficiency cores make every operator wait for the slowest core.
     */
    val inferenceThreads: Int by lazy {
        val cores = Runtime.getRuntime().availableProcessors()
        val frequencies = (0 until cores).mapNotNull { cpu ->
            runCatching {
                java.io.File("/sys/devices/system/cpu/cpu$cpu/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
            }.getOrNull()
        }
        val performance = if (frequencies.size == cores && frequencies.max() > 0) {
            frequencies.count { it >= frequencies.max() * 0.8 }
        } else cores / 2
        performance.coerceIn(minOf(2, cores), 4)
    }
}
