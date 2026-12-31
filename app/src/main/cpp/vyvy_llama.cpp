#include <jni.h>
#include <string>
#include <vector>
#include <thread>
#include <algorithm>
#include <android/log.h>
#include "llama.h"

#define LOG_TAG "VyVyLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static llama_model* g_model = nullptr;
static llama_context* g_ctx = nullptr;

static void free_llama() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_vyvyairi_LlamaBridge_nativeLoad(JNIEnv* env, jobject /*thiz*/, jstring jpath) {
    const char* path = env->GetStringUTFChars(jpath, nullptr);
    if (!path) return JNI_FALSE;

    free_llama();
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jpath, path);

    if (!g_model) {
        LOGE("Khong the load model tu file");
        return JNI_FALSE;
    }

    unsigned int hw = std::thread::hardware_concurrency();
    int threads = (hw > 0) ? std::min(6, std::max(2, (int)hw / 2)) : 4;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = 512;
    cparams.n_batch = 256;
    cparams.n_ubatch = 256;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Khong the tao llama context");
        free_llama();
        return JNI_FALSE;
    }

    LOGI("Da load model thanh cong (threads=%d)", threads);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_vyvyairi_LlamaBridge_nativeGenerate(
    JNIEnv* env, jobject /*thiz*/, jstring jprompt, jint max_tokens
) {
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("[buồn] Lõi suy luận chưa được nạp model .gguf.");
    }

    const char* cprompt = env->GetStringUTFChars(jprompt, nullptr);
    std::string prompt(cprompt ? cprompt : "");
    env->ReleaseStringUTFChars(jprompt, cprompt);

    if (prompt.empty()) {
        return env->NewStringUTF("[suy_nghĩ] Anh chưa nhập nội dung.");
    }

    const llama_vocab* vocab = llama_model_get_vocab(g_model);

    int cap = (int)prompt.size() + 64;
    std::vector<llama_token> tokens(cap);
    int n_tokens = llama_tokenize(vocab, prompt.c_str(), (int)prompt.size(), tokens.data(), (int)tokens.size(), true, true);
    if (n_tokens < 0) {
        tokens.resize(-n_tokens + 8);
        n_tokens = llama_tokenize(vocab, prompt.c_str(), (int)prompt.size(), tokens.data(), (int)tokens.size(), true, true);
    }
    if (n_tokens <= 0) {
        return env->NewStringUTF("[buồn] Không tách được token cho câu hỏi này.");
    }

    const int max_prompt_tokens = 384;
    if (n_tokens > max_prompt_tokens) {
        tokens.erase(tokens.begin(), tokens.begin() + (n_tokens - max_prompt_tokens));
        n_tokens = max_prompt_tokens;
    }

    llama_memory_clear(llama_get_memory(g_ctx), true);

    const int chunk_size = 256;
    for (int i = 0; i < n_tokens; i += chunk_size) {
        int cur_len = std::min(chunk_size, n_tokens - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, cur_len);
        if (llama_decode(g_ctx, batch) != 0) {
            return env->NewStringUTF("[buồn] Lỗi giải mã prompt trên lõi llama.cpp.");
        }
    }

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    int limit = (max_tokens > 0 && max_tokens <= 96) ? max_tokens : 64;

    for (int i = 0; i < limit; ++i) {
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        char buf[256];
        int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
        if (n > 0) output.append(buf, n);

        size_t end_pos = output.find("<|im_end|>");
        if (end_pos != std::string::npos) {
            output.erase(end_pos);
            break;
        }
        size_t start_pos = output.find("<|im_start|>");
        if (start_pos != std::string::npos) {
            output.erase(start_pos);
            break;
        }

        llama_batch next_batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, next_batch) != 0) break;
    }

    llama_sampler_free(smpl);

    while (!output.empty() && (output.front() == ' ' || output.front() == '\n' || output.front() == '\r')) {
        output.erase(output.begin());
    }
    while (!output.empty() && (output.back() == ' ' || output.back() == '\n' || output.back() == '\r')) {
        output.pop_back();
    }

    if (output.empty()) {
        output = "[suy_nghĩ] Em chưa xuất được chữ, anh thử hỏi lại ngắn hơn nha.";
    }
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_vyvyairi_LlamaBridge_nativeRelease(JNIEnv* /*env*/, jobject /*thiz*/) {
    free_llama();
}
extern "C" JNIEXPORT void JNICALL
Java_com_example_vyvyairi_LlamaBridge_nativeRelease(JNIEnv* /*env*/, jobject /*thiz*/) {
    free_llama();
}
