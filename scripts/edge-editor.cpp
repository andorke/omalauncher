#include "llama.h"
#include <jni.h>
#include <algorithm>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {
using Tokens = std::vector<llama_token>;
using Clock = std::chrono::steady_clock;

std::string bytes(JNIEnv * env, jbyteArray array) {
    std::string result(env->GetArrayLength(array), '\0');
    env->GetByteArrayRegion(array, 0, result.size(), reinterpret_cast<jbyte *>(result.data()));
    if (env->ExceptionCheck()) return {};
    return result;
}

struct Editor {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};
    const llama_vocab * vocab = nullptr;
    int prefixLength = 0;
    llama_token separator = LLAMA_TOKEN_NULL;
    Tokens suffix;
    Clock::time_point deadline = Clock::time_point::max();

    Tokens encode(const std::string & text, bool special) const {
        Tokens tokens(text.size() + 8);
        const int n = llama_tokenize(vocab, text.data(), text.size(), tokens.data(), tokens.size(), false, special);
        if (n <= 0) return {};
        tokens.resize(n);
        return tokens;
    }

    bool decode(Tokens & tokens) {
        for (size_t i = 0; i < tokens.size(); i += 256) {
            if (Clock::now() >= deadline) return false;
            const int count = std::min<size_t>(256, tokens.size() - i);
            if (llama_decode(ctx.get(), llama_batch_get_one(tokens.data() + i, count))) return false;
        }
        return true;
    }

    bool open(const std::string & path, const std::string & prompt) {
        static std::once_flag init;
        std::call_once(init, [] { llama_backend_init(); });
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        model.reset(llama_model_load_from_file(path.c_str(), mp));
        if (!model) return false;
        vocab = llama_model_get_vocab(model.get());
        auto cp = llama_context_default_params();
        cp.n_ctx = 1024;
        cp.n_batch = 256;
        cp.n_ubatch = 256;
        cp.n_threads = 2;
        cp.n_threads_batch = 3;
        cp.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_ENABLED;
        ctx.reset(llama_init_from_model(model.get(), cp));
        if (!ctx) return false;
        llama_set_abort_callback(ctx.get(), [](void * data) {
            return Clock::now() >= static_cast<Editor *>(data)->deadline;
        }, this);
        auto prefix = encode("system<|role_sep|>\n" + prompt + "<|message_sep|>\n\nuser<|role_sep|>\n", true);
        auto sep = encode("<|message_sep|>\n\n", true);
        suffix = encode("<|message_sep|>\n\nassistant<|role_sep|>\n", true);
        const auto bos = llama_vocab_bos(vocab);
        if (sep.size() != 1 || prefix.empty() || suffix.empty() || bos == LLAMA_TOKEN_NULL) return false;
        prefix.insert(prefix.begin(), bos);
        prefixLength = prefix.size();
        separator = sep.front();
        return prefixLength < llama_n_ctx(ctx.get()) && decode(prefix);
    }

    std::string edit(const std::string & text, int budgetMs) {
        deadline = Clock::now() + std::chrono::milliseconds(budgetMs);
        auto tokens = encode(text, false);
        if (tokens.empty()) return {};
        const int limit = tokens.size() * 2 + 24;
        tokens.insert(tokens.end(), suffix.begin(), suffix.end());
        if (prefixLength + tokens.size() + limit > llama_n_ctx(ctx.get())) return {};
        if (!decode(tokens)) return {};
        Tokens output;
        const int size = llama_vocab_n_tokens(vocab);
        while (output.size() < limit && Clock::now() < deadline) {
            const float * logits = llama_get_logits_ith(ctx.get(), -1);
            if (!logits) return {};
            llama_token token = std::max_element(logits, logits + size) - logits;
            if (token == separator || llama_vocab_is_eog(vocab, token)) {
                if (output.empty()) return {};
                std::string result(text.size() * 3 + 256, '\0');
                const int n = llama_detokenize(vocab, output.data(), output.size(), result.data(), result.size(), true, false);
                if (n <= 0) return {};
                result.resize(n);
                return result;
            }
            if (llama_vocab_is_control(vocab, token)) return {};
            output.push_back(token);
            if (llama_decode(ctx.get(), llama_batch_get_one(&token, 1))) return {};
        }
        return {};
    }
};
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_omalauncher_voice_EditorNative_open(JNIEnv * env, jobject, jbyteArray path, jbyteArray prompt) {
    try {
        auto file = bytes(env, path);
        if (file.empty()) return 0;
        auto instruction = bytes(env, prompt);
        if (instruction.empty()) return 0;
        auto editor = std::make_unique<Editor>();
        if (editor->open(file, instruction)) return reinterpret_cast<jlong>(editor.release());
    } catch (...) {}
    return 0;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_omalauncher_voice_EditorNative_edit(JNIEnv * env, jobject, jlong handle, jbyteArray input, jint budget) {
    auto * editor = reinterpret_cast<Editor *>(handle);
    if (!editor || budget <= 0) return nullptr;
    try {
        auto text = bytes(env, input);
        if (text.empty()) return nullptr;
        auto output = editor->edit(text, budget);
        if (!llama_memory_seq_rm(llama_get_memory(editor->ctx.get()), 0, editor->prefixLength, -1) || output.empty()) return nullptr;
        auto result = env->NewByteArray(output.size());
        if (result) env->SetByteArrayRegion(result, 0, output.size(), reinterpret_cast<const jbyte *>(output.data()));
        return result;
    } catch (...) {
        return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_omalauncher_voice_EditorNative_close(JNIEnv *, jobject, jlong handle) {
    delete reinterpret_cast<Editor *>(handle);
}
