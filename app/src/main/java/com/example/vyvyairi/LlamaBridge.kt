package com.example.vyvyairi

object LlamaBridge {
    init {
        System.loadLibrary("vyvy_llama")
    }

    external fun nativeLoad(modelPath: String): Boolean
    external fun nativeGenerate(prompt: String, maxTokens: Int = 160): String
    external fun nativeRelease()
}
