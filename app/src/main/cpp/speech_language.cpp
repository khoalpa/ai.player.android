#include <jni.h>
#include <vector>
#include <memory>
#include "whisper.h"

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

    std::vector<float> pcm(env->GetArrayLength(samples));
    env->GetFloatArrayRegion(samples, 0, pcm.size(), pcm.data());
    if (whisper_pcm_to_mel(ctx.get(), pcm.data(), pcm.size(), 3) != 0) return nullptr;
    std::vector<float> probabilities(whisper_lang_max_id() + 1);
    int id = whisper_lang_auto_detect(ctx.get(), 0, 3, probabilities.data());
    if (id < 0 || id > whisper_lang_max_id()) return nullptr;
    env->SetFloatArrayRegion(confidence, 0, 1, &probabilities[id]);
    return env->NewStringUTF(whisper_lang_str(id));
}
