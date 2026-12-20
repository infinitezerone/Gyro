#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "llama.h"

namespace {

constexpr const char* kTag = "Gyro/Llama";
constexpr int32_t kContextSize = 4096;
constexpr int32_t kBatchSize = 512;

std::mutex g_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
std::string g_model_path;
bool g_backend_initialized = false;
std::atomic<bool> g_cancel{false};

void log_i(const char* message) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "%s", message);
}

void llama_log_callback(ggml_log_level level, const char* text, void* /* user_data */) {
    if (text == nullptr) return;
    int priority = ANDROID_LOG_DEBUG;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: priority = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN:  priority = ANDROID_LOG_WARN;  break;
        case GGML_LOG_LEVEL_INFO:  priority = ANDROID_LOG_DEBUG; break;
        default:                   priority = ANDROID_LOG_VERBOSE; break;
    }
    __android_log_write(priority, kTag, text);
}

std::string jstring_to_utf8(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out;
    out.reserve(static_cast<size_t>(length) * 3);
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xDC00 && low <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                ++i;
            }
        }
        if (cp < 0x80) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    env->ReleaseStringChars(value, chars);
    return out;
}

jstring utf8_to_jstring(JNIEnv* env, const std::string& input) {
    std::vector<jchar> out;
    out.reserve(input.size());
    size_t i = 0;
    while (i < input.size()) {
        const auto c = static_cast<unsigned char>(input[i]);
        uint32_t cp = 0xFFFD;
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c >> 5) == 0x6 && i + 1 < input.size()) {
            cp = ((c & 0x1F) << 6) | (static_cast<unsigned char>(input[i + 1]) & 0x3F);
            i += 2;
        } else if ((c >> 4) == 0xE && i + 2 < input.size()) {
            cp = ((c & 0x0F) << 12) |
                ((static_cast<unsigned char>(input[i + 1]) & 0x3F) << 6) |
                (static_cast<unsigned char>(input[i + 2]) & 0x3F);
            i += 3;
        } else if ((c >> 3) == 0x1E && i + 3 < input.size()) {
            cp = ((c & 0x07) << 18) |
                ((static_cast<unsigned char>(input[i + 1]) & 0x3F) << 12) |
                ((static_cast<unsigned char>(input[i + 2]) & 0x3F) << 6) |
                (static_cast<unsigned char>(input[i + 3]) & 0x3F);
            i += 4;
        } else {
            i += 1;
        }
        if (cp <= 0xFFFF) {
            out.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000;
            out.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(out.data(), static_cast<jsize>(out.size()));
}

void free_model_locked() {
    if (g_ctx != nullptr) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_model_path.clear();
}

bool ensure_model_locked(const std::string& path) {
    if (g_model != nullptr && g_ctx != nullptr && g_model_path == path) return true;
    free_model_locked();
    if (!g_backend_initialized) {
        llama_log_set(llama_log_callback, nullptr);
        llama_backend_init();
        g_backend_initialized = true;
    }
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    model_params.use_mmap = true;
    model_params.use_mlock = false;
    g_model = llama_model_load_from_file(path.c_str(), model_params);
    if (g_model == nullptr) {
        log_i("failed to load model");
        return false;
    }
    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = kContextSize;
    ctx_params.n_batch = kBatchSize;
    ctx_params.n_threads = 4;
    ctx_params.n_threads_batch = 4;
    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (g_ctx == nullptr) {
        log_i("failed to create context");
        llama_model_free(g_model);
        g_model = nullptr;
        return false;
    }
    g_model_path = path;
    return true;
}

std::string generate_locked(
    const std::string& prompt,
    int32_t max_tokens,
    float temperature,
    float top_p,
    int32_t top_k,
    float repeat_penalty
) {
    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    if (vocab == nullptr) return {};

    int32_t needed = llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        nullptr, 0, true, true
    );
    if (needed == 0) return {};
    if (needed < 0) needed = -needed;
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    int32_t token_count = llama_tokenize(
        vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
        tokens.data(), static_cast<int32_t>(tokens.size()), true, true
    );
    if (token_count < 0) {
        tokens.resize(static_cast<size_t>(-token_count));
        token_count = llama_tokenize(
            vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
            tokens.data(), static_cast<int32_t>(tokens.size()), true, true
        );
    }
    if (token_count <= 0) return {};
    tokens.resize(static_cast<size_t>(token_count));

    const int32_t max_prompt_tokens = std::max(64, kContextSize - max_tokens - 8);
    if (static_cast<int32_t>(tokens.size()) > max_prompt_tokens) {
        tokens.erase(tokens.begin(), tokens.end() - max_prompt_tokens);
    }

    llama_memory_clear(llama_get_memory(g_ctx), true);
    for (size_t i = 0; i < tokens.size(); i += kBatchSize) {
        const int32_t chunk = static_cast<int32_t>(
            std::min<size_t>(kBatchSize, tokens.size() - i)
        );
        llama_batch batch = llama_batch_get_one(tokens.data() + i, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            log_i("prompt decode failed");
            return {};
        }
    }

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(
        sampler,
        llama_sampler_init_penalties(64, repeat_penalty > 0.0f ? repeat_penalty : 1.05f, 0.0f, 0.0f)
    );
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(top_k > 0 ? top_k : 20));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(top_p > 0.0f ? top_p : 0.6f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature > 0.0f ? temperature : 0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    output.reserve(256);
    for (int32_t i = 0; i < max_tokens; ++i) {
        if (g_cancel.load()) break;
        llama_token id = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;
        llama_sampler_accept(sampler, id);

        char piece[256];
        int32_t piece_len = llama_token_to_piece(
            vocab, id, piece, static_cast<int32_t>(sizeof(piece)), 0, false
        );
        if (piece_len < 0) {
            std::vector<char> large(static_cast<size_t>(-piece_len));
            piece_len = llama_token_to_piece(
                vocab, id, large.data(), static_cast<int32_t>(large.size()), 0, false
            );
            if (piece_len > 0) output.append(large.data(), static_cast<size_t>(piece_len));
        } else if (piece_len > 0) {
            output.append(piece, static_cast<size_t>(piece_len));
        }

        llama_batch next = llama_batch_get_one(&id, 1);
        if (llama_decode(g_ctx, next) != 0) break;
    }

    llama_sampler_free(sampler);
    return output;
}

}  // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_dev_gyro_engine_GyroLlamaNative_nativeGenerate(
    JNIEnv* env,
    jobject /* thiz */,
    jstring model_path,
    jstring prompt,
    jint max_tokens,
    jfloat temperature,
    jfloat top_p,
    jint top_k,
    jfloat repeat_penalty
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_cancel.store(false);
    const std::string path = jstring_to_utf8(env, model_path);
    const std::string text = jstring_to_utf8(env, prompt);
    if (path.empty() || text.empty() || max_tokens <= 0) {
        return utf8_to_jstring(env, "");
    }
    if (!ensure_model_locked(path)) {
        return utf8_to_jstring(env, "");
    }
    const std::string output = generate_locked(
        text,
        max_tokens,
        temperature,
        top_p,
        top_k,
        repeat_penalty
    );
    return utf8_to_jstring(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_gyro_engine_GyroLlamaNative_nativeCancel(JNIEnv* /* env */, jobject /* thiz */) {
    g_cancel.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_gyro_engine_GyroLlamaNative_nativeRelease(JNIEnv* /* env */, jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(g_mutex);
    free_model_locked();
    if (g_backend_initialized) {
        llama_backend_free();
        g_backend_initialized = false;
    }
}
