#include "translation_engine.h"

#include "chat.h"
#include "llama.h"

#include <algorithm>
#include <cstdint>
#include <mutex>
#include <stdexcept>
#include <type_traits>
#include <utility>
#include <vector>

namespace linglink {
namespace {

constexpr int32_t kContext = 4096;
constexpr int32_t kBatch = 256;
constexpr int32_t kMaxGenerated = 2048;
constexpr size_t kMaxInputBytes = 32 * 1024;
// Tencent's templates end an assistant turn with this token. Its ID varies by tokenizer.
constexpr char kAssistantEnd[] = "<｜hy_place▁holder▁no▁2｜>";

using Model = std::unique_ptr<llama_model, decltype(&llama_model_free)>;
using Context = std::unique_ptr<llama_context, decltype(&llama_free)>;
using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
std::once_flag backend_initialized;

void decode(llama_context *context, llama_token *tokens, int32_t count) {
    if (llama_decode(context, llama_batch_get_one(tokens, count)) != 0) {
        throw std::runtime_error("Hy-MT could not evaluate tokens");
    }
}

template <typename Init>
llama_sampler * make_penalties(Init init, const llama_vocab *vocab) {
    // The STQ-capable upstream revision also takes the vocabulary size.
    if constexpr (std::is_invocable_v<Init, int32_t, int32_t, float, float, float>) {
        return init(llama_vocab_n_tokens(vocab), kContext, 1.05f, 0.0f, 0.0f);
    } else {
        return init(kContext, 1.05f, 0.0f, 0.0f);
    }
}

} // namespace

struct TranslationEngine::State {
    Model model{nullptr, llama_model_free};
    Context context{nullptr, llama_free};
    common_chat_templates_ptr templates;
    llama_token assistant_end = LLAMA_TOKEN_NULL;
    bool add_generation_prompt = false;
};

TranslationEngine::TranslationEngine(const std::string &path, int threads, bool add_generation_prompt)
    : state_(std::make_unique<State>()) {
    std::call_once(backend_initialized, [] { llama_backend_init(); });
    state_->add_generation_prompt = add_generation_prompt;

    auto model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    state_->model.reset(llama_model_load_from_file(path.c_str(), model_params));
    if (!state_->model) {
        throw std::runtime_error("Could not load the Hy-MT GGUF model");
    }
    if (!llama_model_chat_template(state_->model.get(), nullptr)) {
        throw std::runtime_error("Hy-MT GGUF is missing its tokenizer chat template");
    }
    state_->templates = common_chat_templates_init(state_->model.get(), "");
    const auto *vocab = llama_model_get_vocab(state_->model.get());
    llama_token assistant_end;
    if (llama_tokenize(vocab, kAssistantEnd, sizeof(kAssistantEnd) - 1,
            &assistant_end, 1, false, true) == 1) {
        state_->assistant_end = assistant_end;
    }

    auto ctx_params = llama_context_default_params();
    ctx_params.n_ctx = kContext;
    ctx_params.n_batch = kBatch;
    ctx_params.n_ubatch = kBatch;
    ctx_params.n_threads = std::clamp(threads, 1, 6);
    ctx_params.n_threads_batch = ctx_params.n_threads;
    ctx_params.no_perf = true;
    state_->context.reset(llama_init_from_model(state_->model.get(), ctx_params));
    if (!state_->context) {
        throw std::runtime_error("Could not allocate the Hy-MT inference context");
    }
}

TranslationEngine::~TranslationEngine() = default;

std::string TranslationEngine::translate(const std::string &instruction) {
    if (instruction.empty() || instruction.size() > kMaxInputBytes) {
        throw std::invalid_argument("Hy-MT instruction must be between 1 and 32768 UTF-8 bytes");
    }
    auto *ctx = state_->context.get();
    const auto *vocab = llama_model_get_vocab(state_->model.get());

    common_chat_templates_inputs chat;
    chat.add_generation_prompt = state_->add_generation_prompt;
    common_chat_msg message;
    message.role = "user";
    message.content = instruction;
    chat.messages.push_back(std::move(message));
    const auto prompt = common_chat_templates_apply(state_->templates.get(), chat).prompt;

    // Reserve room for the full app generation budget; don't truncate source text.
    const int32_t max_prompt = static_cast<int32_t>(llama_n_ctx(ctx)) - kMaxGenerated;
    std::vector<llama_token> prompt_tokens(max_prompt);
    const int32_t prompt_size = llama_tokenize(vocab, prompt.data(),
        static_cast<int32_t>(prompt.size()), prompt_tokens.data(), max_prompt, true, true);
    if (prompt_size < 0) {
        throw std::invalid_argument("Text exceeds the Hy-MT prompt budget; translate smaller segments");
    }
    if (prompt_size == 0) {
        throw std::runtime_error("The Hy-MT tokenizer returned an empty prompt");
    }
    prompt_tokens.resize(prompt_size);

    // Each invocation is independent, including retries after failed inference.
    llama_memory_clear(llama_get_memory(ctx), false);
    for (int32_t offset = 0; offset < prompt_size; offset += kBatch) {
        decode(ctx, prompt_tokens.data() + offset, std::min(kBatch, prompt_size - offset));
    }

    auto sampler_params = llama_sampler_chain_default_params();
    sampler_params.no_perf = true;
    Sampler chain(llama_sampler_chain_init(sampler_params), llama_sampler_free);
    llama_sampler_chain_add(chain.get(), make_penalties(llama_sampler_init_penalties, vocab));
    for (const auto token : prompt_tokens) {
        llama_sampler_accept(chain.get(), token);
    }
    llama_sampler_chain_add(chain.get(), llama_sampler_init_top_k(20));
    llama_sampler_chain_add(chain.get(), llama_sampler_init_top_p(0.6f, 1));
    llama_sampler_chain_add(chain.get(), llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(chain.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::vector<llama_token> output;
    output.reserve(kMaxGenerated);
    const auto eos = llama_vocab_eos(vocab);
    bool stopped = false;
    for (int i = 0; i < kMaxGenerated; ++i) {
        auto token = llama_sampler_sample(chain.get(), ctx, -1);
        if (llama_vocab_is_eog(vocab, token) || token == eos || token == state_->assistant_end) {
            stopped = true;
            break;
        }
        output.push_back(token);
        if (i + 1 < kMaxGenerated) {
            decode(ctx, &token, 1);
        }
    }
    if (!stopped) {
        throw std::runtime_error("Hy-MT reached the output limit; translate smaller segments");
    }
    if (output.empty()) {
        throw std::runtime_error("Hy-MT returned no translation");
    }

    std::string result(1024, '\0');
    auto detokenize = [&] {
        return llama_detokenize(vocab, output.data(), static_cast<int32_t>(output.size()),
            result.data(), static_cast<int32_t>(result.size()), true, false);
    };
    auto length = detokenize();
    if (length < 0) {
        result.resize(static_cast<size_t>(-length));
        length = detokenize();
    }
    if (length <= 0) {
        throw std::runtime_error("Could not decode the Hy-MT translation");
    }
    result.resize(static_cast<size_t>(length));
    return result;
}

} // namespace linglink
