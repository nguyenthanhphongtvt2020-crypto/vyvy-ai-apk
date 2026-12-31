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

static void clear_kv_cache(llama_context* ctx) {
    if (!ctx) return;
#if defined(LLAMA_API_VERSION) || 1
    llama_memory_t mem = llama_get_memory(ctx);
    if (mem) {
        llama_memory_clear(mem, true);
    }
#endif
}

static std::string trim_copy(const std::string& s) {
    size_t start = 0;
    while (start < s.size() && (s[start] == ' ' || s[start] == '\n' || s[start] == '\r' || s[start] == '\t')) {
        ++start;
    }
    size_t end = s.size();
    while (end > start && (s[end - 1] == ' ' || s[end - 1] == '\n' || s[end - 1] == '\r' || s[end - 1] == '\t')) {
        --end;
    }
    return s.substr(start, end - start);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_vyvyairi_LlamaBridge_nativeLoad(JNIEnv* env, jobject /*thiz*/, jstring jpath) {
    if (!jpath) return JNI_FALSE;
    const char* path = env->GetStringUTFChars(jpath, nullptr);
    if (!path) return JNI_FALSE;

    std::string model_path(path);
    env->ReleaseStringUTFChars(jpath, path);

    free_llama();
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    g_model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (!g_model) {
        LOGE("Khong the load model tu file: %s", model_path.c_str());
        return JNI_FALSE;
    }

    unsigned int hw = std::thread::hardware_concurrency();
    int threads = (hw > 0) ? std::min(6, std::max(2, static_cast<int>(hw) / 2)) : 4;

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = 512;
    cparams.n_batch = 256;
    cparams.n_ubatch = 256;
    cparams.n_threads = threads;
    cparams.n_threads_batch = threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        LOGE("Khong th tao llama_context cho: %s", model_path.c_str());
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

    std::string prompt;
    if (jprompt) {
        const char* cprompt = env->GetStringUTFChars(jprompt, nullptr);
        if (cprompt) {
            prompt.assign(cprompt);
            env->ReleaseStringUTFChars(jprompt, cprompt);
        }
    }

    if (prompt.empty()) {
        return env->NewStringUTF("[suy_nghĩ] Anh chưa nhập nội dung.");
    }

    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    if (!vocab) {
        return env->NewStringUTF("[buồn] Không lấy được vocab từ model.");
    }

    int cap = static_cast<int>(prompt.size()) + 64;
    std::vector<llama_token> tokens(cap);
    int n_tokens = llama_tokenize(
        vocab, prompt.c_str(), static_cast<int>(prompt.size()),
        tokens.data(), static_cast<int>(tokens.size()), true, true
    );
    if (n_tokens < 0) {
        tokens.resize(static_cast<size_t>(-n_tokens) + 8);
        n_tokens = llama_tokenize(
            vocab, prompt.c_str(), static_cast<int>(prompt.size()),
            tokens.data(), static_cast<int>(tokens.size()), true, true
        );
    }
    if (n_tokens <= 0) {
        LOGE("llama_tokenize tra ve %d", n_tokens);
        return env->NewStringUTF("[buồn] Không tách được token cho câu hỏi này.");
    }

    const int max_prompt_tokens = 384;
    if (n_tokens > max_prompt_tokens) {
        tokens.erase(tokens.begin(), tokens.begin() + (n_tokens - max_prompt_tokens));
        n_tokens = max_prompt_tokens;
    }

    clear_kv_cache(g_ctx);

    const int chunk_size = 256;
    for (int i = 0; i < n_tokens; i += chunk_size) {
        int cur_len = std::min(chunk_size, n_tokens - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, cur_len);
        if (llama_decode(g_ctx, batch) != 0) {
            LOGE("llama_decode that bai khi prefill chunk %d", i);
            return env->NewStringUTF("[buồn] Lỗi giải mã prompt trên lõi llama.cpp.");
        }
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    if (!smpl) {
        return env->NewStringUTF("[buồn] Không khởi tạo được bộ lấy mẫu.");
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    int limit = (max_tokens > 0 && max_tokens <= 96) ? max_tokens : 64;

    for (int i = 0; i < limit; ++i) {
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;

        char buf[256];
        int n = llama_token_to_piece(vocab, tok, buf, static_cast<int>(sizeof(buf)), 0, true);
        if (n > 0) {
            output.append(buf, static_cast<size_t>(n));
        }

        const char* stop_markers[] = {"<|im_end|>", "<|im_start|>", "<|endoftext|>"};
        bool hit_stop = false;
        for (const char* marker : stop_markers) {
            size_t pos = output.find(marker);
            if (pos != std::string::npos) {
                output.erase(pos);
                hit_stop = true;
                break;
            }
        }
        if (hit_stop) break;

        llama_batch next_batch = llama_batch_get_one(&tok, 1);
        if (llama_decode(g_ctx, next_batch) != 0) {
            LOGE("llama_decode that bai tai buoc sinh %d", i);
            break;
        }
    }

    llama_sampler_free(smpl);

    output = trim_copy(output);
    if (output.empty()) {
        output = "[suy_nghĩ] Em chưa xuất được chữ, anh thử hỏi lại ngắn hơn nha.";
    }
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_vyvyairi_LlamaBridge_nativeRelease(JNIEnv* /*env*/, jobject /*thiz*/) {
    free_llama();
}
