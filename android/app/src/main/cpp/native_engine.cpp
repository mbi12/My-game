#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstddef>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

namespace {
using Clock = std::chrono::steady_clock;

llama_model * model = nullptr;
llama_context * inferenceContext = nullptr;
std::atomic<bool> stopped(false);
std::mutex engineMutex;
bool backendReady = false;
std::string loadedModelPath;
int contextThreads = 0;
uint32_t contextSize = 0;
int contextBatchSize = 0;
bool cachedScopeValid = false;
jlong cachedScope = 0;
std::vector<llama_token> cachedTokens;

struct NativeMetrics {
    int status = 0;
    int promptTokens = 0;
    int generatedTokens = 0;
    int reusedPrefixTokens = 0;
    int64_t contextCreationMs = 0;
    int64_t promptFormattingMs = 0;
    int64_t promptTokenizationMs = 0;
    int64_t promptProcessingMs = 0;
    int64_t timeToFirstTokenMs = 0;
    int64_t generationMs = 0;
    int64_t totalMs = 0;
};
NativeMetrics lastMetrics;

int64_t elapsedMs(Clock::time_point started) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - started).count();
}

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

    const char * chatTemplate = model == nullptr ? nullptr : llama_model_chat_template(model, nullptr);
    if (chatTemplate == nullptr || messages.empty()) return chatmlFallback(roles, contents);

    std::vector<char> formatted(4096);
    int32_t length = llama_chat_apply_template(
        chatTemplate, messages.data(), static_cast<int32_t>(messages.size()), true,
        formatted.data(), static_cast<int32_t>(formatted.size())
    );
    if (length > static_cast<int32_t>(formatted.size())) {
        formatted.resize(static_cast<size_t>(length) + 1);
        length = llama_chat_apply_template(
            chatTemplate, messages.data(), static_cast<int32_t>(messages.size()), true,
            formatted.data(), static_cast<int32_t>(formatted.size())
        );
    }
    if (length < 0 || length > static_cast<int32_t>(formatted.size())) {
        return chatmlFallback(roles, contents);
    }
    return std::string(formatted.data(), static_cast<size_t>(length));
}

void clearContextAndCache() {
    if (inferenceContext != nullptr) {
        llama_free(inferenceContext);
        inferenceContext = nullptr;
    }
    contextThreads = 0;
    contextSize = 0;
    contextBatchSize = 0;
    cachedScopeValid = false;
    cachedTokens.clear();
}

int tokenizePrompt(const llama_vocab * vocab, const std::string & prompt,
                   std::vector<llama_token> & tokens) {
    int32_t count = llama_tokenize(vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()), nullptr, 0, true, true);
    if (count < 0) count = -count;
    if (count <= 0) return -4;
    tokens.resize(static_cast<size_t>(count));
    int32_t actual = llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        tokens.data(), count, true, true
    );
    if (actual < 0) {
        tokens.resize(static_cast<size_t>(-actual));
        actual = llama_tokenize(
            vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            tokens.data(), static_cast<int32_t>(tokens.size()), true, true
        );
    }
    if (actual <= 0) return -4;
    tokens.resize(static_cast<size_t>(actual));
    return actual;
}

jlongArray makeMetrics(JNIEnv * env, const NativeMetrics & metrics) {
    const jlong values[] = {
        static_cast<jlong>(metrics.status),
        static_cast<jlong>(metrics.promptTokens),
        static_cast<jlong>(metrics.contextCreationMs),
        static_cast<jlong>(metrics.promptFormattingMs),
        static_cast<jlong>(metrics.promptTokenizationMs),
        static_cast<jlong>(metrics.promptProcessingMs),
        static_cast<jlong>(metrics.timeToFirstTokenMs),
        static_cast<jlong>(metrics.generatedTokens),
        static_cast<jlong>(metrics.generationMs),
        static_cast<jlong>(metrics.totalMs),
        static_cast<jlong>(metrics.reusedPrefixTokens),
    };
    jlongArray result = env->NewLongArray(static_cast<jsize>(sizeof(values) / sizeof(values[0])));
    if (result != nullptr) env->SetLongArrayRegion(result, 0, static_cast<jsize>(sizeof(values) / sizeof(values[0])), values);
    return result;
}

std::string modelMetadataName() {
    if (model == nullptr) return {};
    std::vector<char> buffer(512, '\0');
    int32_t length = llama_model_meta_val_str(model, "general.name", buffer.data(), buffer.size());
    if (length > 0) {
        if (static_cast<size_t>(length) >= buffer.size()) {
            buffer.resize(static_cast<size_t>(length) + 1, '\0');
            length = llama_model_meta_val_str(model, "general.name", buffer.data(), buffer.size());
        }
        if (length > 0) return std::string(buffer.data(), static_cast<size_t>(length));
    }
    buffer.assign(512, '\0');
    length = llama_model_desc(model, buffer.data(), buffer.size());
    if (length > 0) return std::string(buffer.data(), std::min(static_cast<size_t>(length), buffer.size() - 1));
    return {};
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
        const std::string file = getString(env, path);
        if (file.empty()) return JNI_FALSE;
        if (model != nullptr && loadedModelPath == file) return JNI_TRUE;

        clearContextAndCache();
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
        loadedModelPath.clear();

        llama_model_params params = llama_model_default_params();
        params.n_gpu_layers = 0;
        params.use_mmap = true;
        params.use_mlock = false;
        model = llama_model_load_from_file(file.c_str(), params);
        if (model == nullptr) return JNI_FALSE;
        loadedModelPath = file;
        return JNI_TRUE;
    } catch (...) {
        clearContextAndCache();
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
        loadedModelPath.clear();
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(engineMutex);
    clearContextAndCache();
    if (model != nullptr) {
        llama_model_free(model);
        model = nullptr;
    }
    loadedModelPath.clear();
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeStop(JNIEnv *, jobject) {
    stopped.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeResetStop(JNIEnv *, jobject) {
    stopped.store(false);
}

extern "C" JNIEXPORT void JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeClearCache(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(engineMutex);
    if (inferenceContext != nullptr) llama_kv_self_clear(inferenceContext);
    cachedTokens.clear();
    cachedScopeValid = false;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeReadModelName(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(engineMutex);
    try {
        const std::string name = modelMetadataName();
        return env->NewStringUTF(name.c_str());
    } catch (...) {
        return env->NewStringUTF("");
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeCountPromptTokens(
    JNIEnv * env, jobject, jobjectArray roleArray, jobjectArray contentArray) {
    std::lock_guard<std::mutex> lock(engineMutex);
    try {
        if (model == nullptr) return -1;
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
        std::vector<llama_token> tokens;
        const int count = tokenizePrompt(vocab, prompt, tokens);
        return count;
    } catch (...) {
        return -10;
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeGenerate(
    JNIEnv * env,
    jobject self,
    jobjectArray roleArray,
    jobjectArray contentArray,
    jlong requestedCacheScope,
    jint threads,
    jint contextTokens,
    jint maxTokens,
    jint requestedBatchSize,
    jfloat temperature,
    jint topK,
    jfloat topP,
    jfloat repetitionPenalty
) {
    std::lock_guard<std::mutex> lock(engineMutex);
    const Clock::time_point started = Clock::now();
    NativeMetrics metrics;
    const auto finish = [&](int status) -> jint {
        metrics.status = status;
        metrics.totalMs = std::max<int64_t>(1, elapsedMs(started));
        lastMetrics = metrics;
        return status;
    };

    try {
        if (model == nullptr) return finish(-1);
        if (stopped.load()) return finish(1);
        const llama_vocab * vocab = llama_model_get_vocab(model);
        if (vocab == nullptr) return finish(-2);

        const jsize roleCount = roleArray == nullptr ? 0 : env->GetArrayLength(roleArray);
        const jsize contentCount = contentArray == nullptr ? 0 : env->GetArrayLength(contentArray);
        if (roleCount == 0 || roleCount != contentCount) return finish(-11);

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
            if (env->ExceptionCheck()) return finish(-11);
        }

        const Clock::time_point formatStarted = Clock::now();
        const std::string prompt = formatChat(roles, contents);
        metrics.promptFormattingMs = elapsedMs(formatStarted);
        if (prompt.empty()) return finish(-4);

        const uint32_t requestedContext = static_cast<uint32_t>(std::clamp(static_cast<int>(contextTokens), 512, 2048));
        const int requestedThreads = std::clamp(static_cast<int>(threads), 1, 4);
        const int batchSize = std::clamp(static_cast<int>(requestedBatchSize), 32, 512);
        const int limit = std::clamp(static_cast<int>(maxTokens), 8, 256);

        std::vector<llama_token> promptTokens;
        const Clock::time_point tokenizeStarted = Clock::now();
        const int tokenCount = tokenizePrompt(vocab, prompt, promptTokens);
        metrics.promptTokenizationMs = elapsedMs(tokenizeStarted);
        if (tokenCount <= 0) return finish(tokenCount);
        metrics.promptTokens = tokenCount;
        if (static_cast<uint32_t>(tokenCount) + static_cast<uint32_t>(limit) > requestedContext) {
            if (inferenceContext != nullptr) llama_kv_self_clear(inferenceContext);
            cachedTokens.clear();
            cachedScopeValid = false;
            return finish(-5);
        }
        if (stopped.load()) return finish(1);

        if (inferenceContext != nullptr &&
            (contextSize != requestedContext || contextThreads != requestedThreads || contextBatchSize != batchSize)) {
            clearContextAndCache();
        }
        if (inferenceContext == nullptr) {
            llama_context_params params = llama_context_default_params();
            params.n_ctx = requestedContext;
            params.n_batch = std::min<uint32_t>(static_cast<uint32_t>(batchSize), requestedContext);
            params.n_ubatch = std::min<uint32_t>(128, params.n_batch);
            params.n_threads = requestedThreads;
            params.n_threads_batch = requestedThreads;
            const Clock::time_point contextStarted = Clock::now();
            inferenceContext = llama_init_from_model(model, params);
            metrics.contextCreationMs = elapsedMs(contextStarted);
            if (inferenceContext == nullptr) return finish(-3);
            contextSize = requestedContext;
            contextThreads = requestedThreads;
            contextBatchSize = batchSize;
            cachedTokens.clear();
            cachedScopeValid = false;
        }

        if (!cachedScopeValid || cachedScope != requestedCacheScope) {
            llama_kv_self_clear(inferenceContext);
            cachedTokens.clear();
            cachedScope = requestedCacheScope;
            cachedScopeValid = true;
        }

        size_t commonPrefix = 0;
        const size_t commonLimit = std::min(cachedTokens.size(), promptTokens.size());
        while (commonPrefix < commonLimit && cachedTokens[commonPrefix] == promptTokens[commonPrefix]) {
            ++commonPrefix;
        }
        // Re-evaluate the final prompt token so llama.cpp's current logits match this exact prefix.
        if (commonPrefix == promptTokens.size() && commonPrefix > 0) --commonPrefix;
        if (!cachedTokens.empty()) {
            if (!llama_kv_self_seq_rm(inferenceContext, 0, static_cast<llama_pos>(commonPrefix), -1)) {
                llama_kv_self_clear(inferenceContext);
                cachedTokens.clear();
                commonPrefix = 0;
            } else {
                cachedTokens.resize(commonPrefix);
            }
        }
        metrics.reusedPrefixTokens = static_cast<int>(commonPrefix);

        const Clock::time_point promptProcessStarted = Clock::now();
        size_t offset = commonPrefix;
        const size_t processBatch = static_cast<size_t>(std::min(batchSize, static_cast<int>(requestedContext)));
        while (offset < promptTokens.size()) {
            if (stopped.load()) {
                metrics.promptProcessingMs = elapsedMs(promptProcessStarted);
                return finish(1);
            }
            const size_t amount = std::min(processBatch, promptTokens.size() - offset);
            llama_batch batch = llama_batch_get_one(promptTokens.data() + offset, static_cast<int32_t>(amount));
            if (llama_decode(inferenceContext, batch) != 0) {
                metrics.promptProcessingMs = elapsedMs(promptProcessStarted);
                return finish(-6);
            }
            cachedTokens.insert(cachedTokens.end(), promptTokens.begin() + static_cast<std::ptrdiff_t>(offset),
                                promptTokens.begin() + static_cast<std::ptrdiff_t>(offset + amount));
            offset += amount;
        }
        metrics.promptProcessingMs = elapsedMs(promptProcessStarted);

        llama_sampler_chain_params samplerParams = llama_sampler_chain_default_params();
        using SamplerPtr = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        SamplerPtr sampler(llama_sampler_chain_init(samplerParams), llama_sampler_free);
        if (!sampler) return finish(-7);
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_penalties(64, std::clamp(static_cast<float>(repetitionPenalty), 0.8f, 1.5f), 0.0f, 0.0f));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(std::clamp(static_cast<int>(topK), 1, 100)));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(std::clamp(static_cast<float>(topP), 0.05f, 1.0f), 1));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(std::clamp(static_cast<float>(temperature), 0.05f, 2.0f)));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

        jclass cls = env->GetObjectClass(self);
        if (cls == nullptr) return finish(-8);
        jmethodID callback = env->GetMethodID(cls, "onToken", "([BI)V");
        env->DeleteLocalRef(cls);
        if (callback == nullptr) return finish(-8);

        std::string pendingPiece;
        int pendingTokens = 0;
        Clock::time_point lastFlush = Clock::now();
        const auto flushPending = [&]() -> bool {
            if (pendingPiece.empty()) {
                pendingTokens = 0;
                return true;
            }
            if (pendingPiece.size() > static_cast<size_t>(std::numeric_limits<jsize>::max())) return false;
            jbyteArray bytes = env->NewByteArray(static_cast<jsize>(pendingPiece.size()));
            if (bytes == nullptr) return false;
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(pendingPiece.size()), reinterpret_cast<const jbyte *>(pendingPiece.data()));
            env->CallVoidMethod(self, callback, bytes, static_cast<jint>(pendingTokens));
            env->DeleteLocalRef(bytes);
            pendingPiece.clear();
            pendingTokens = 0;
            lastFlush = Clock::now();
            return !env->ExceptionCheck();
        };

        int status = 0;
        std::vector<char> piece(256);
        const Clock::time_point generationStarted = Clock::now();
        for (int i = 0; i < limit; ++i) {
            if (stopped.load()) {
                status = 1;
                break;
            }
            llama_token token = llama_sampler_sample(sampler.get(), inferenceContext, -1);
            if (llama_vocab_is_eog(vocab, token)) break;
            ++metrics.generatedTokens;
            if (metrics.timeToFirstTokenMs == 0) metrics.timeToFirstTokenMs = std::max<int64_t>(1, elapsedMs(started));

            int length = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()), 0, false);
            if (length < 0) {
                piece.resize(static_cast<size_t>(-length));
                length = llama_token_to_piece(vocab, token, piece.data(), static_cast<int32_t>(piece.size()), 0, false);
            }
            if (length < 0) {
                status = -9;
                break;
            }
            if (length > 0) {
                pendingPiece.append(piece.data(), static_cast<size_t>(length));
                ++pendingTokens;
            }
            const auto now = Clock::now();
            const bool flush = metrics.generatedTokens == 1 ||
                std::chrono::duration_cast<std::chrono::milliseconds>(now - lastFlush).count() >= 40 ||
                pendingPiece.size() >= 512 ||
                pendingPiece.find('\n') != std::string::npos;
            if (flush && !flushPending()) {
                status = -8;
                break;
            }
            if (stopped.load()) {
                status = 1;
                break;
            }
            llama_batch batch = llama_batch_get_one(&token, 1);
            if (llama_decode(inferenceContext, batch) != 0) {
                status = -6;
                break;
            }
            cachedTokens.push_back(token);
        }
        if (!flushPending() && status == 0) status = -8;
        metrics.generationMs = elapsedMs(generationStarted);
        return finish(status);
    } catch (...) {
        metrics.totalMs = std::max<int64_t>(1, elapsedMs(started));
        metrics.status = -10;
        lastMetrics = metrics;
        return -10;
    }
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_seedzero_ai_ai_LlamaEngine_nativeReadMetrics(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(engineMutex);
    return makeMetrics(env, lastMetrics);
}
