#include <jni.h>
#include <string>

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_vyvyairi_NativeLlamaBridge_nativeLoadModel(
        JNIEnv* env,
        jobject /* thiz */,
        jstring modelPath,
        jint contextSize,
        jint threads) {
    const char* path = env->GetStringUTFChars(modelPath, nullptr);
    env->ReleaseStringUTFChars(modelPath, path);
    return (contextSize > 0 && threads > 0) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_vyvyairi_NativeLlamaBridge_nativeGenerate(
        JNIEnv* env,
        jobject /* thiz */,
        jstring prompt,
        jint maxTokens) {
    const char* promptChars = env->GetStringUTFChars(prompt, nullptr);
    std::string input(promptChars ? promptChars : "");
    if (promptChars) {
        env->ReleaseStringUTFChars(prompt, promptChars);
    }

    std::string result = "[vui] Em đã nhận ngữ cảnh (" +
                         std::to_string(input.size()) +
                         " ký tự, giới hạn " + std::to_string(maxTokens) +
                         " token). Chờ nối lõi llama.cpp thật để suy luận.";
    return env->NewStringUTF(result.c_str());
}
