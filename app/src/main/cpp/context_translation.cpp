#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <chrono>
#include <memory>
#include <string>
#include <vector>
#include "llama.h"

namespace {
struct Engine {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::atomic<bool> cancelled{false};
};

jbyteArray failure(JNIEnv *env, const char *message) {
    env->ThrowNew(env->FindClass("java/io/IOException"), message);
    return nullptr;
}

void initializeBackend() {
    static const bool initialized = [] {
        __android_log_print(ANDROID_LOG_INFO, "ContextTranslation", "Initializing Qwen CPU runtime");
        llama_backend_init();
        return true;
    }();
    (void) initialized;
}

ggml_backend_dev_t vulkanDevice() {
    initializeBackend();
    auto *registry = ggml_backend_reg_by_name("Vulkan");
    if (!registry) return nullptr;
    for (size_t i = 0; i < ggml_backend_reg_dev_count(registry); ++i) {
        auto *device = ggml_backend_reg_dev_get(registry, i);
        const auto type = ggml_backend_dev_type(device);
        if (type == GGML_BACKEND_DEVICE_TYPE_GPU || type == GGML_BACKEND_DEVICE_TYPE_IGPU) return device;
    }
    return nullptr;
}

struct InferenceControl {
    Engine *engine;
    std::chrono::steady_clock::time_point deadline;

    bool expired() const { return std::chrono::steady_clock::now() >= deadline; }
    bool stopped() const { return engine->cancelled.load() || expired(); }

    jbyteArray fail(JNIEnv *env, const char *message) const {
        if (!engine->cancelled.load() && expired()) {
            env->ThrowNew(env->FindClass("java/net/SocketTimeoutException"), "Context analysis timed out.");
            return nullptr;
        }
        return failure(env, message);
    }
};

bool aborted(void *control) {
    return static_cast<InferenceControl *>(control)->stopped();
}

constexpr int context_tokens = 8192;
// Keep individual prompt-evaluation calls short enough for the abort callback to
// observe the Java deadline on slower CPU-only devices.  A 256-token batch can run
// past the entire analysis budget before control returns to us.
constexpr int prompt_batch_size = 128;

bool decodeTokens(llama_context *context, llama_batch_ext *batch, const llama_token *tokens,
                  int count, llama_pos start) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < count; ++i) {
        const int index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        const llama_pos position = start + i;
        if (index < 0 || !llama_batch_ext_set_pos(batch, index, &position) ||
            !llama_batch_ext_set_output_logits(batch, index, i == count - 1)) {
            return false;
        }
    }
    return llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch) == 0;
}

llama_context_params contextParams(InferenceControl *control, int threads) {
    auto params = llama_context_default_params();
    params.n_ctx = context_tokens;
    params.n_batch = prompt_batch_size;
    params.n_threads = threads;
    params.n_threads_batch = threads;
    params.abort_callback = aborted;
    params.abort_callback_data = control;
    return params;
}

std::string readPrompt(JNIEnv *env, jbyteArray prompt) {
    std::string input(env->GetArrayLength(prompt), '\0');
    env->GetByteArrayRegion(prompt, 0, static_cast<jsize>(input.size()),
                            reinterpret_cast<jbyte *>(input.data()));
    return input;
}

llama_token sampleConstrainedGreedy(llama_context *context, llama_sampler *sampler,
                                    llama_sampler *grammar, int vocab_size) {
    const auto *logits = llama_get_logits_ith(context, -1);
    if (!logits) return LLAMA_TOKEN_NULL;
    const auto *best = std::max_element(logits, logits + vocab_size);
    llama_token_data candidate{static_cast<llama_token>(best - logits), *best, 0.0f};
    llama_token_data_array candidates{&candidate, 1, -1, false};

    // Only scan the whole vocabulary when the highest-scoring token is invalid.
    llama_sampler_apply(grammar, &candidates);
    if (!std::isfinite(candidate.logit)) return llama_sampler_sample(sampler, context, -1);
    llama_sampler_accept(sampler, candidate.id);
    return candidate.id;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_aiplayer_android_ContextTranslationClient_hasVulkanDevice(JNIEnv *, jclass) {
    try {
        return vulkanDevice() != nullptr;
    } catch (const std::exception &error) {
        __android_log_print(ANDROID_LOG_WARN, "ContextTranslation", "Vulkan probe: %s", error.what());
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_aiplayer_android_ContextTranslationClient_openModel(JNIEnv *env, jclass, jstring path, jboolean gpu) {
    const char *file = env->GetStringUTFChars(path, nullptr);
    if (!file) return 0;
    std::string model_path(file);
    env->ReleaseStringUTFChars(path, file);
    try {
        initializeBackend();
        __android_log_print(ANDROID_LOG_INFO, "ContextTranslation", "Opening Qwen model with %s backend",
                            gpu ? "Vulkan" : "CPU");
        auto *device = gpu ? vulkanDevice() : nullptr;
        if (gpu && !device) {
            __android_log_print(ANDROID_LOG_INFO, "ContextTranslation", "backend=Vulkan unavailable; CPU remains available");
            return 0;
        }
        ggml_backend_dev_t devices[] = {device, nullptr};
        auto engine = std::make_unique<Engine>();
        auto params = llama_model_default_params();
        params.devices = devices;
        params.n_gpu_layers = gpu ? 999 : 0;
        engine->model.reset(llama_model_load_from_file(model_path.c_str(), params));
        if (!engine->model) {
            __android_log_print(ANDROID_LOG_WARN, "ContextTranslation", "model_open_failed backend=%s", gpu ? "Vulkan" : "CPU");
            return 0;
        }
        if (gpu) {
            // Check that the full context fits before reporting GPU or translating any cues.
            InferenceControl control{engine.get(), std::chrono::steady_clock::time_point::max()};
            std::unique_ptr<llama_context, decltype(&llama_free)> probe(
                llama_init_from_model(engine->model.get(), contextParams(&control, 1)), llama_free);
            if (!probe) return 0;
        }
        __android_log_print(ANDROID_LOG_INFO, "ContextTranslation", "backend=%s", gpu ? "Vulkan" : "CPU");
        return reinterpret_cast<jlong>(engine.release());
    } catch (const std::exception &error) {
        __android_log_print(ANDROID_LOG_WARN, "ContextTranslation", "Qwen initialization: %s", error.what());
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_aiplayer_android_ContextTranslationClient_cancelModel(JNIEnv *, jclass, jlong handle) {
    reinterpret_cast<Engine *>(handle)->cancelled.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_aiplayer_android_ContextTranslationClient_freeModel(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Engine *>(handle);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_aiplayer_android_ContextTranslationClient_countTokens(JNIEnv *env, jclass, jlong handle,
                                                               jbyteArray prompt) {
    auto *engine = reinterpret_cast<Engine *>(handle);
    const auto *vocab = llama_model_get_vocab(engine->model.get());
    const auto input = readPrompt(env, prompt);
    if (env->ExceptionCheck()) return 0;
    // With zero capacity llama_tokenize returns the negative required token count.
    return -llama_tokenize(vocab, input.data(), static_cast<int>(input.size()), nullptr, 0, false, true);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_aiplayer_android_ContextTranslationClient_generateStreaming(JNIEnv *env, jclass, jlong handle,
                                                            jbyteArray prompt, jstring grammar, jint threads, jint output_tokens,
                                                            jlong timeout_ms, jobject progress) {
    auto *engine = reinterpret_cast<Engine *>(handle);
    const auto *vocab = llama_model_get_vocab(engine->model.get());
    const auto input = readPrompt(env, prompt);
    if (env->ExceptionCheck()) return nullptr;
    using Clock = std::chrono::steady_clock;
    InferenceControl control{engine, timeout_ms > 0
            ? Clock::now() + std::chrono::milliseconds(timeout_ms)
            : Clock::time_point::max()};
    const int inference_context_tokens = env->GetStringLength(grammar) == 0 ? 4096 : context_tokens;
    const int prompt_limit = inference_context_tokens - output_tokens;
    std::vector<llama_token> tokens(prompt_limit);
    const int count = llama_tokenize(vocab, input.data(), static_cast<int>(input.size()),
                                    tokens.data(), prompt_limit, false, true);
    if (count < 0) return nullptr; // Java retries with a smaller group.
    if (count == 0) return failure(env, "Empty offline translation prompt.");
    if (timeout_ms > 0) {
        __android_log_print(ANDROID_LOG_INFO, "ContextTranslation",
                           "analysis_inference prompt_tokens=%d output_limit=%d timeout_ms=%lld",
                           count, output_tokens, static_cast<long long>(timeout_ms));
    }
    auto params = contextParams(&control, threads);
    params.n_ctx = inference_context_tokens;
    std::unique_ptr<llama_context, decltype(&llama_free)> context(
        llama_init_from_model(engine->model.get(), params), llama_free);
    if (!context) return failure(env, "Could not allocate offline translation memory.");
    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(
        llama_batch_ext_init(context.get()), llama_batch_ext_free);
    if (!batch) return failure(env, "Could not allocate the offline translation batch.");
    for (int i = 0; i < count; i += prompt_batch_size) {
        if (control.stopped() ||
            !decodeTokens(context.get(), batch.get(), tokens.data() + i,
                          std::min(prompt_batch_size, count - i), i)) {
            return control.fail(env, "Could not evaluate the offline translation prompt.");
        }
    }
    if (control.stopped()) return control.fail(env, "Offline subtitle generation was interrupted.");
    const auto progress_class = env->GetObjectClass(progress);
    if (!progress_class) return nullptr;
    const auto update = env->GetMethodID(progress_class, "update", "([BI)V");
    env->DeleteLocalRef(progress_class);
    if (!update) return nullptr;
    auto publish = [&](const std::string &output, int tokens) {
        const auto size = static_cast<jsize>(output.size());
        jbyteArray bytes = env->NewByteArray(size);
        if (!bytes) return false;
        if (size > 0) env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte *>(output.data()));
        if (!env->ExceptionCheck()) env->CallVoidMethod(progress, update, bytes, tokens);
        env->DeleteLocalRef(bytes);
        return !env->ExceptionCheck();
    };
    if (!publish("", 0)) return nullptr;
    auto last_publish = Clock::now();
    int published_tokens = 0;
    const char *rules = env->GetStringUTFChars(grammar, nullptr);
    if (!rules) return nullptr;
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
    auto *constraint = rules[0] ? llama_sampler_init_grammar(vocab, rules, "root") : nullptr;
    env->ReleaseStringUTFChars(grammar, rules);
    if (!constraint && env->GetStringLength(grammar) > 0) return failure(env, "Could not initialize subtitle output constraints.");
    if (constraint) llama_sampler_chain_add(sampler.get(), constraint);
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
    const int vocab_size = llama_vocab_n_tokens(vocab);
    std::string result;
    int generated = 0;
    for (; generated < output_tokens && !control.stopped(); ++generated) {
        auto token = constraint ? sampleConstrainedGreedy(context.get(), sampler.get(), constraint, vocab_size)
                                : llama_sampler_sample(sampler.get(), context.get(), -1);
        if (token == LLAMA_TOKEN_NULL) return failure(env, "Missing offline subtitle token.");
        if (llama_vocab_is_eog(vocab, token)) break;
        char piece[256];
        int length = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (length < 0) return failure(env, "Invalid offline subtitle token.");
        result.append(piece, length);
        const auto now = Clock::now();
        if (now - last_publish >= std::chrono::milliseconds(500)) {
            if (!publish(result, generated + 1)) return nullptr;
            published_tokens = generated + 1;
            last_publish = now;
        }
        if (!decodeTokens(context.get(), batch.get(), &token, 1, count + generated)) {
            if (published_tokens != generated + 1 && !publish(result, generated + 1)) return nullptr;
            return control.fail(env, "Offline subtitle generation was interrupted.");
        }
    }
    if (published_tokens != generated && !publish(result, generated)) return nullptr;
    if (control.stopped()) return control.fail(env, "Offline subtitle generation was interrupted.");
    __android_log_print(ANDROID_LOG_INFO, "ContextTranslation",
                       "inference prompt_tokens=%d output_tokens=%d output_limit=%d",
                       count, generated, output_tokens);
    if (!constraint && generated == output_tokens) return failure(env, "Translation output exceeded token limit.");
    auto bytes = env->NewByteArray(static_cast<jsize>(result.size()));
    if (bytes) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(result.size()),
                                     reinterpret_cast<const jbyte *>(result.data()));
    return bytes;
}
