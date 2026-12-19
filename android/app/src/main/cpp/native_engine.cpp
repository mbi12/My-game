#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

namespace {
llama_model * model = nullptr;
std::atomic<bool> stopped(false);
std::mutex engineMutex;
bool backendReady = false;

void appendUtf8(std::string & output, uint32_t codePoint) {
    if (codePoint <= 0x7f) {
        output.push_back(static_cast<char>(codePoint));
    } else if (codePoint <= 0x7ff) {
        output.push_back(static_cast<char>(0xc0 | (codePoint >> 6)));
        output.push_back(static_cast<char>(0x80 | (codePoint & 0x3f)));
    } else if (codePoint <= 0xffff) {
        output.push_back(static_cast<char>(0xe0 | (codePoint >> 12)));
        output.push_back(static_cast<char>(0x80 | ((codePoint >> 6) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | (codePoint & 0x3f)));
    } else {
        output.push_back(static_cast<char>(0xf0 | (codePoint >> 18)));
        output.push_back(static_cast<char>(0x80 | ((codePoint >> 12) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | ((codePoint >> 6) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | (codePoint & 0x3f)));
    }
}

std::string getString(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar * chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return {};

    std::string result;
    result.reserve(static_cast<size_t>(length) * 3);
    for (jsize i = 0; i < length; ++i) {
        uint32_t codePoint = chars[i];
        if (codePoint >= 0xd800 && codePoint <= 0xdbff && i + 1 < length) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xdc00 && low <= 0xdfff) {
                codePoint = 0x10000 + ((codePoint - 0xd800) << 10) + (low - 0xdc00);
                ++i;
            } else {
                codePoint = 0xfffd;
            }
        } else if (codePoint >= 0xdc00 && codePoint <= 0xdfff) {
            codePoint = 0xfffd;
        }
        appendUtf8(result, codePoint);
    }
    env->ReleaseStringChars(value, chars);
    return result;
}

std::string chatmlFallback(const std::vector<std::string> & roles,
                           const std::vector<std::string> & contents) {
    std::string result;
    for (size_t i = 0; i < roles.size(); ++i) {
        result += "<|im_start|>" + roles[i] + "\n" + contents[i] + "<|im_end|>\n";
    }
    result += "<|im_start|>assistant\n";
    return result;
}

std::string formatChat(const std::vector<std::string> & roles,
                       const std::vector<std::string> & contents) {
    std::vector<llama_chat_message> messages;
    messages.reserve(roles.size());
    for (size_t i = 0; i < roles.size(); ++i) {
        messages.push_back({roles[i].c_str(), contents[i].c_str()});
    }

    // Qwen2.5 GGUF files provide their ChatML/Jinja template in model metadata.
    const char * chatTemplate = model == nullptr ? nullptr : llama_model_chat_template(model, nullptr);
    if (chatTemplate == nullptr || messages.empty()) return chatmlFallback(roles, contents);

    std::vector<char> formatted(4096);
    int32_t length = llama_chat_apply_template(
        chatTemplate, messages.data(), messages.size(), true,
        formatted.data(), static_cast<int32_t>(formatted.size())
    );
    if (length > static_cast<int32_t>(formatted.size())) {
        formatted.resize(static_cast<size_t>(length) + 1);
        length = llama_chat_apply_template(
            chatTemplate, messages.data(), messages.size(), true,
            formatted.data(), static_cast<int32_t>(formatted.size())
        );
    }
    if (length < 0 || length > static_cast<int32_t>(formatted.size())) {
        return chatmlFallback(roles, contents);
    }
    return std::string(formatted.data(), static_cast<size_t>(length));
}
} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeLoad(JNIEnv * env, jobject, jstring path) {
    std::lock_guard<std::mutex> lock(engineMutex);
    try {
        if (!backendReady) {
            llama_backend_init();
            backendReady = true;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }

        const std::string file = getString(env, path);
        if (file.empty()) return JNI_FALSE;
        llama_model_params params = llama_model_default_params();
        params.n_gpu_layers = 0;
        params.use_mmap = true;
        params.use_mlock = false;
        model = llama_model_load_from_file(file.c_str(), params);
        return model != nullptr ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(engineMutex);
    if (model != nullptr) {
        llama_model_free(model);
        model = nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeStop(JNIEnv *, jobject) {
    stopped.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeResetStop(JNIEnv *, jobject) {
    stopped.store(false);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeGenerate(
    JNIEnv * env,
    jobject self,
    jobjectArray roleArray,
    jobjectArray contentArray,
    jint threads,
    jint contextTokens,
    jint maxTokens,
    jfloat temperature,
    jint topK,
    jfloat topP,
    jfloat repetitionPenalty
) {
    std::lock_guard<std::mutex> lock(engineMutex);
    try {
        if (model == nullptr) return -1;
        if (stopped.load()) return 1;
        const llama_vocab * vocab = llama_model_get_vocab(model);
        if (vocab == nullptr) return -2;

        const jsize roleCount = roleArray == nullptr ? 0 : env->GetArrayLength(roleArray);
        const jsize contentCount = contentArray == nullptr ? 0 : env->GetArrayLength(contentArray);
        if (roleCount == 0 || roleCount != contentCount) return -11;

        std::vector<std::string> roles;
        std::vector<std::string> contents;
        roles.reserve(static_cast<size_t>(roleCount));
        contents.reserve(static_cast<size_t>(contentCount));
        for (jsize i = 0; i < roleCount; ++i) {
            auto role = static_cast<jstring>(env->GetObjectArrayElement(roleArray, i));
            auto content = static_cast<jstring>(env->GetObjectArrayElement(contentArray, i));
            roles.push_back(getString(env, role));
            contents.push_back(getString(env, content));
            if (role != nullptr) env->DeleteLocalRef(role);
            if (content != nullptr) env->DeleteLocalRef(content);
            if (env->ExceptionCheck()) return -11;
        }

        const std::string prompt = formatChat(roles, contents);
        if (prompt.empty()) return -4;
        const uint32_t contextSize = static_cast<uint32_t>(std::clamp(static_cast<int>(contextTokens), 512, 2048));
        const int limit = std::clamp(static_cast<int>(maxTokens), 8, 256);

        llama_context_params contextParams = llama_context_default_params();
        contextParams.n_ctx = contextSize;
        contextParams.n_batch = std::min<uint32_t>(256, contextSize);
        contextParams.n_ubatch = std::min<uint32_t>(128, contextParams.n_batch);
        contextParams.n_threads = std::clamp(static_cast<int>(threads), 1, 4);
        contextParams.n_threads_batch = contextParams.n_threads;

        using ContextPtr = std::unique_ptr<llama_context, decltype(&llama_free)>;
        ContextPtr context(llama_init_from_model(model, contextParams), llama_free);
        if (!context) return -3;

        int tokenCount = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
        if (tokenCount < 0) tokenCount = -tokenCount;
        if (tokenCount <= 0) return -4;
        if (static_cast<uint32_t>(tokenCount) + static_cast<uint32_t>(limit) >= contextSize) return -5;

        std::vector<llama_token> tokens(static_cast<size_t>(tokenCount));
        int actualTokenCount = llama_tokenize(
            vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            tokens.data(), tokenCount, true, true
        );
        if (actualTokenCount < 0) {
            tokens.resize(static_cast<size_t>(-actualTokenCount));
            actualTokenCount = llama_tokenize(
                vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                tokens.data(), static_cast<int32_t>(tokens.size()), true, true
            );
        }
        if (actualTokenCount <= 0) return -4;

        int offset = 0;
        while (offset < actualTokenCount) {
            if (stopped.load()) return 1;
            const int amount = std::min(128, actualTokenCount - offset);
            llama_batch batch = llama_batch_get_one(tokens.data() + offset, amount);
            if (llama_decode(context.get(), batch) != 0) return -6;
            offset += amount;
        }

        llama_sampler_chain_params samplerParams = llama_sampler_chain_default_params();
        using SamplerPtr = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        SamplerPtr sampler(llama_sampler_chain_init(samplerParams), llama_sampler_free);
        if (!sampler) return -7;
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(std::clamp(static_cast<int>(topK), 1, 100)));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(std::clamp(static_cast<float>(topP), 0.05f, 1.0f), 1));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(std::clamp(static_cast<float>(temperature), 0.05f, 2.0f)));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(64, std::clamp(static_cast<float>(repetitionPenalty), 0.8f, 1.5f), 0.0f, 0.0f));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

        jclass cls = env->GetObjectClass(self);
        if (cls == nullptr) return -8;
        jmethodID callback = env->GetMethodID(cls, "onToken", "([B)V");
        env->DeleteLocalRef(cls);
        if (callback == nullptr) return -8;

        for (int i = 0; i < limit; ++i) {
            if (stopped.load()) return 1;
            const llama_token token = llama_sampler_sample(sampler.get(), context.get(), -1);
            if (llama_vocab_is_eog(vocab, token)) break;

            std::vector<char> piece(256);
            int length = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()), 0, false);
            if (length < 0) {
                piece.resize(static_cast<size_t>(-length));
                length = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()), 0, false);
            }
            if (length > 0) {
                jbyteArray bytes = env->NewByteArray(length);
                if (bytes == nullptr) return -9;
                env->SetByteArrayRegion(bytes, 0, length, reinterpret_cast<const jbyte *>(piece.data()));
                env->CallVoidMethod(self, callback, bytes);
                env->DeleteLocalRef(bytes);
                if (env->ExceptionCheck()) return -8;
            }
            llama_batch batch = llama_batch_get_one(&token, 1);
            if (llama_decode(context.get(), batch) != 0) return -6;
        }
        return 0;
    } catch (...) {
        return -10;
    }
}
