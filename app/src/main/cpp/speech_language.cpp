#include <jni.h>
#include <vector>
#include <new>
#include <memory>
#include "whisper.h"

static jstring detect(JNIEnv *env, whisper_context *ctx, jfloatArray samples, jfloatArray confidence);

extern "C" JNIEXPORT jstring JNICALL
Java_com_aiplayer_android_SpeechLanguage_identify(JNIEnv *env, jclass, jstring file,
                                                 jfloatArray samples, jfloatArray confidence) {
    const char *path = env->GetStringUTFChars(file, nullptr);
    if (!path) return nullptr;
    auto params = whisper_context_default_params();
    params.use_gpu = false;
    std::unique_ptr<whisper_context, decltype(&whisper_free)> ctx(
        whisper_init_from_file_with_params(path, params), whisper_free);
    env->ReleaseStringUTFChars(file, path);
    if (!ctx || !whisper_is_multilingual(ctx.get())) return nullptr;

    return detect(env, ctx.get(), samples, confidence);
}

static jstring detect(JNIEnv *env, whisper_context *ctx, jfloatArray samples, jfloatArray confidence) {
    std::vector<float> pcm(env->GetArrayLength(samples));
    env->GetFloatArrayRegion(samples, 0, pcm.size(), pcm.data());
    if (whisper_pcm_to_mel(ctx, pcm.data(), pcm.size(), 3) != 0) return nullptr;
    std::vector<float> probabilities(whisper_lang_max_id() + 1);
    int id = whisper_lang_auto_detect(ctx, 0, 3, probabilities.data());
    if (id < 0 || id > whisper_lang_max_id()) return nullptr;
    env->SetFloatArrayRegion(confidence, 0, 1, &probabilities[id]);
    return env->NewStringUTF(whisper_lang_str(id));
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_aiplayer_android_TelegramRecognition_openWhisper(JNIEnv *env, jclass, jstring file) {
    const char *path = env->GetStringUTFChars(file, nullptr);
    if (!path) return 0;
    auto params = whisper_context_default_params();
    params.use_gpu = false;
    whisper_context *ctx = nullptr;
    try {
        ctx = whisper_init_from_file_with_params(path, params);
    } catch (const std::bad_alloc &) {
        env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"), "Whisper");
    } catch (...) {}
    env->ReleaseStringUTFChars(file, path);
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT void JNICALL
Java_com_aiplayer_android_TelegramRecognition_freeWhisper(JNIEnv *, jclass, jlong handle) {
    whisper_free(reinterpret_cast<whisper_context *>(handle));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_aiplayer_android_TelegramRecognition_detectWhisper(JNIEnv *env, jclass, jlong handle,
                                                           jfloatArray samples, jfloatArray confidence) {
    try {
        return detect(env, reinterpret_cast<whisper_context *>(handle), samples, confidence);
    } catch (...) { return nullptr; }
}
