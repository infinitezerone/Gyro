#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "llama.h"

namespace {

constexpr const char* kTag = "Gyro/Llama";
constexpr int32_t kContextSize = 1536;
constexpr int32_t kBatchSize = 512;

std::mutex g_mutex;
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
std::string g_model_path;
std::vector<llama_token> g_cached_tokens;
std::string g_rolling_system;
int32_t g_sink_len = 0;
int32_t g_kv_pos = 0;
std::vector<int32_t> g_turn_starts;
constexpr int32_t kMaxRollingTurns = 20;
bool g_backend_initialized = false;
std::atomic<bool> g_cancel{false};
std::atomic<bool> g_reset_pending{false};

void log_i(const char* message) {
    __android_log_print(ANDROID_LOG_INFO, kTag, "%s", message);
}

void llama_log_callback(ggml_log_level level, const char* text, void* /* user_data */) {
    if (text == nullptr) return;
    // Keep failure diagnostics in logcat without dumping the verbose per-layer/per-tensor trace.
    if (level == GGML_LOG_LEVEL_ERROR) {
        __android_log_write(ANDROID_LOG_ERROR, kTag, text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        __android_log_write(ANDROID_LOG_WARN, kTag, text);
    }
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

void reset_rolling_locked() {
    g_rolling_system.clear();
    g_sink_len = 0;
    g_kv_pos = 0;
    g_turn_starts.clear();
    if (g_ctx != nullptr) {
        llama_memory_clear(llama_get_memory(g_ctx), true);
    }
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
    g_cached_tokens.clear();
    g_rolling_system.clear();
    g_sink_len = 0;
    g_kv_pos = 0;
    g_turn_starts.clear();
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
    const int32_t hw_threads = static_cast<int32_t>(std::thread::hardware_concurrency());
    const int32_t target_threads = hw_threads > 2 ? (hw_threads - 2) : std::max(2, hw_threads);
    const int32_t decode_threads = std::clamp(target_threads, 2, 5);
    const int32_t batch_threads = std::clamp(target_threads, 2, 5);
    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = kContextSize;
    ctx_params.n_batch = kBatchSize;
    ctx_params.n_threads = decode_threads;
    ctx_params.n_threads_batch = batch_threads;
    ctx_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
    ctx_params.type_k = GGML_TYPE_Q8_0;
    ctx_params.type_v = GGML_TYPE_Q8_0;
    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (g_ctx == nullptr) {
        log_i("failed to create context");
        llama_model_free(g_model);
        g_model = nullptr;
        return false;
    }
    g_model_path = path;
#ifdef GYRO_LLAMA_KLEIDIAI
    const char* kleidiai_state = "on";
#else
    const char* kleidiai_state = "off";
#endif
    __android_log_print(
        ANDROID_LOG_INFO,
        kTag,
        "init hw_threads=%d decode_threads=%d batch_threads=%d kleidiai=%s",
        hw_threads,
        decode_threads,
        batch_threads,
        kleidiai_state
    );
    return true;
}

std::vector<llama_token> tokenize_text(
    const llama_vocab* vocab,
    const std::string& text,
    bool add_special
) {
    int32_t needed = llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()),
        nullptr, 0, add_special, true
    );
    if (needed == 0) return {};
    if (needed < 0) needed = -needed;
    std::vector<llama_token> tokens(static_cast<size_t>(needed));
    int32_t token_count = llama_tokenize(
        vocab, text.c_str(), static_cast<int32_t>(text.size()),
        tokens.data(), static_cast<int32_t>(tokens.size()), add_special, true
    );
    if (token_count < 0) {
        tokens.resize(static_cast<size_t>(-token_count));
        token_count = llama_tokenize(
            vocab, text.c_str(), static_cast<int32_t>(text.size()),
            tokens.data(), static_cast<int32_t>(tokens.size()), add_special, true
        );
    }
    if (token_count <= 0) return {};
    tokens.resize(static_cast<size_t>(token_count));
    return tokens;
}

bool decode_tokens_at(
    llama_context* ctx,
    const llama_token* toks,
    size_t count,
    int32_t& pos
) {
    for (size_t offset = 0; offset < count; offset += kBatchSize) {
        const int32_t chunk = static_cast<int32_t>(
            std::min<size_t>(kBatchSize, count - offset)
        );
        llama_batch batch = llama_batch_init(chunk, 0, 1);
        for (int32_t j = 0; j < chunk; ++j) {
            batch.token[j] = toks[offset + static_cast<size_t>(j)];
            batch.pos[j] = pos + j;
            batch.n_seq_id[j] = 1;
            batch.seq_id[j][0] = 0;
            batch.logits[j] = (offset + static_cast<size_t>(j) == count - 1) ? 1 : 0;
        }
        batch.n_tokens = chunk;
        const int rc = llama_decode(ctx, batch);
        llama_batch_free(batch);
        if (rc != 0) {
            return false;
        }
        pos += chunk;
    }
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
    g_reset_pending.store(false);
    reset_rolling_locked();
    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    if (vocab == nullptr) return {};

    std::vector<llama_token> tokens = tokenize_text(vocab, prompt, true);
    if (tokens.empty()) return {};

    const int32_t max_prompt_tokens = std::max(64, kContextSize - max_tokens - 8);
    if (static_cast<int32_t>(tokens.size()) > max_prompt_tokens) {
        tokens.erase(tokens.begin(), tokens.end() - max_prompt_tokens);
    }

    const auto prefill_start = std::chrono::steady_clock::now();
    size_t lcp = 0;
    while (lcp < g_cached_tokens.size() &&
           lcp + 1 < tokens.size() &&
           g_cached_tokens[lcp] == tokens[lcp]) {
        ++lcp;
    }

    llama_memory_t mem = llama_get_memory(g_ctx);
    if (lcp > 0) {
        if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(lcp), -1)) {
            llama_memory_clear(mem, true);
            lcp = 0;
        }
    } else {
        llama_memory_clear(mem, true);
    }

    for (size_t i = lcp; i < tokens.size(); i += kBatchSize) {
        const int32_t chunk = static_cast<int32_t>(
            std::min<size_t>(kBatchSize, tokens.size() - i)
        );
        llama_batch batch = llama_batch_get_one(tokens.data() + i, chunk);
        if (llama_decode(g_ctx, batch) != 0) {
            log_i("prompt decode failed");
            g_cached_tokens.clear();
            return {};
        }
    }
    g_cached_tokens = tokens;
    const auto prefill_end = std::chrono::steady_clock::now();

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (repeat_penalty > 1.0f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(64, repeat_penalty, 0.0f, 0.0f));
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    std::string output;
    output.reserve(256);
    int32_t generated_tokens = 0;
    for (int32_t i = 0; i < max_tokens; ++i) {
        if (g_cancel.load()) break;
        llama_token id = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) break;
        llama_sampler_accept(sampler, id);
        ++generated_tokens;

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
        g_cached_tokens.push_back(id);
    }

    const auto decode_end = std::chrono::steady_clock::now();
    const auto prefill_ms = std::chrono::duration_cast<std::chrono::milliseconds>(prefill_end - prefill_start).count();
    const auto decode_ms = std::chrono::duration_cast<std::chrono::milliseconds>(decode_end - prefill_end).count();
    __android_log_print(
        ANDROID_LOG_INFO,
        kTag,
        "gen prompt=%zu cached=%zu eval=%zu gen=%d prefill_ms=%lld decode_ms=%lld",
        tokens.size(),
        lcp,
        tokens.size() - lcp,
        generated_tokens,
        static_cast<long long>(prefill_ms),
        static_cast<long long>(decode_ms)
    );

    llama_sampler_free(sampler);
    return output;
}

std::string generate_turn_locked(
    const std::string& system_prompt,
    const std::string& user_turn,
    int32_t max_tokens,
    float repeat_penalty
) {
    g_cached_tokens.clear();
    if (g_reset_pending.exchange(false)) {
        reset_rolling_locked();
    }
    const llama_vocab* vocab = llama_model_get_vocab(g_model);
    if (vocab == nullptr) return {};

    const std::vector<llama_token> user_tokens = tokenize_text(vocab, user_turn, false);
    if (user_tokens.empty()) return {};

    auto init_sink = [&]() -> bool {
        g_reset_pending.store(false);
        reset_rolling_locked();
        const std::vector<llama_token> sys_tokens = tokenize_text(vocab, system_prompt, true);
        if (sys_tokens.empty()) return false;
        if (!decode_tokens_at(g_ctx, sys_tokens.data(), sys_tokens.size(), g_kv_pos)) {
            g_reset_pending.store(false);
            reset_rolling_locked();
            return false;
        }
        g_sink_len = g_kv_pos;
        g_rolling_system = system_prompt;
        return true;
    };

    if (g_rolling_system != system_prompt || g_sink_len <= 0 || g_kv_pos < g_sink_len) {
        if (!init_sink()) return {};
    }

    int32_t shifted_tokens = 0;
    const int32_t needed_kv = g_kv_pos + static_cast<int32_t>(user_tokens.size()) + max_tokens;
    if ((needed_kv >= kContextSize - 32 ||
         static_cast<int32_t>(g_turn_starts.size()) >= kMaxRollingTurns) &&
        g_turn_starts.size() >= 2) {
        llama_memory_t mem = llama_get_memory(g_ctx);
        const size_t drop_idx = g_turn_starts.size() / 2;
        const int32_t drop_end = g_turn_starts[drop_idx];
        const int32_t shift = drop_end - g_sink_len;
        if (shift > 0 && llama_memory_can_shift(mem) &&
            llama_memory_seq_rm(mem, 0, g_sink_len, drop_end)) {
            llama_memory_seq_add(mem, 0, drop_end, -1, -shift);
            g_kv_pos -= shift;
            g_turn_starts.erase(g_turn_starts.begin(), g_turn_starts.begin() + static_cast<ptrdiff_t>(drop_idx));
            for (int32_t& ts : g_turn_starts) {
                ts -= shift;
            }
            shifted_tokens = shift;
        } else if (!init_sink()) {
            return {};
        }
    }

    const int32_t turn_start = g_kv_pos;
    const auto prefill_start = std::chrono::steady_clock::now();
    if (!decode_tokens_at(g_ctx, user_tokens.data(), user_tokens.size(), g_kv_pos)) {
        g_reset_pending.store(false);
    reset_rolling_locked();
        return {};
    }
    const auto prefill_end = std::chrono::steady_clock::now();

    llama_sampler* sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (repeat_penalty > 1.0f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(64, repeat_penalty, 0.0f, 0.0f));
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    std::string output;
    output.reserve(256);
    int32_t generated_tokens = 0;
    bool hit_eog = false;
    bool decode_failed = false;

    for (int32_t i = 0; i < max_tokens; ++i) {
        if (g_cancel.load()) break;
        const llama_token id = llama_sampler_sample(sampler, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, id)) {
            hit_eog = true;
            if (!decode_tokens_at(g_ctx, &id, 1, g_kv_pos)) {
                decode_failed = true;
            }
            break;
        }
        llama_sampler_accept(sampler, id);
        ++generated_tokens;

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

        if (!decode_tokens_at(g_ctx, &id, 1, g_kv_pos)) {
            decode_failed = true;
            break;
        }
    }
    llama_sampler_free(sampler);

    const int32_t max_healthy_gen = std::max<int32_t>(
        14, (static_cast<int32_t>(user_tokens.size()) * 7) / 4);
    const bool abnormal_length = generated_tokens > max_healthy_gen;
    const char* kv_rollback = "none";

    if (decode_failed || g_cancel.load() || output.empty() || !hit_eog || abnormal_length) {
        if (abnormal_length) {
            kv_rollback = "length";
        } else if (!hit_eog) {
            kv_rollback = "no_eog";
        } else if (decode_failed) {
            kv_rollback = "decode_failed";
        } else if (g_cancel.load()) {
            kv_rollback = "cancelled";
        } else {
            kv_rollback = "empty";
        }
        llama_memory_t mem = llama_get_memory(g_ctx);
        if (llama_memory_seq_rm(mem, 0, turn_start, -1)) {
            g_kv_pos = turn_start;
        } else {
            g_reset_pending.store(false);
            reset_rolling_locked();
        }
        if (decode_failed || g_cancel.load()) return {};
    } else {
        g_turn_starts.push_back(turn_start);
    }

    const auto decode_end = std::chrono::steady_clock::now();
    const auto prefill_ms = std::chrono::duration_cast<std::chrono::milliseconds>(prefill_end - prefill_start).count();
    const auto decode_ms = std::chrono::duration_cast<std::chrono::milliseconds>(decode_end - prefill_end).count();
    __android_log_print(
        ANDROID_LOG_INFO,
        kTag,
        "turn kv_pos=%d sink=%d turns=%zu eval=%zu gen=%d shifted=%d prefill_ms=%lld decode_ms=%lld kv_rollback=%s",
        g_kv_pos,
        g_sink_len,
        g_turn_starts.size(),
        user_tokens.size(),
        generated_tokens,
        shifted_tokens,
        static_cast<long long>(prefill_ms),
        static_cast<long long>(decode_ms),
        kv_rollback
    );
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

extern "C" JNIEXPORT jstring JNICALL
Java_dev_gyro_engine_GyroLlamaNative_nativeGenerateTurn(
    JNIEnv* env,
    jobject /* thiz */,
    jstring model_path,
    jstring system_prompt,
    jstring user_turn,
    jint max_tokens,
    jfloat repeat_penalty
) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_cancel.store(false);
    const std::string path = jstring_to_utf8(env, model_path);
    const std::string sys = jstring_to_utf8(env, system_prompt);
    const std::string turn = jstring_to_utf8(env, user_turn);
    if (path.empty() || sys.empty() || turn.empty() || max_tokens <= 0) {
        return utf8_to_jstring(env, "");
    }
    if (!ensure_model_locked(path)) {
        return utf8_to_jstring(env, "");
    }
    const std::string output = generate_turn_locked(sys, turn, max_tokens, repeat_penalty);
    return utf8_to_jstring(env, output);
}

extern "C" JNIEXPORT void JNICALL
Java_dev_gyro_engine_GyroLlamaNative_nativeResetSession(JNIEnv* /* env */, jobject /* thiz */) {
    g_reset_pending.store(true);
    g_cancel.store(true);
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
