#pragma once

#include <memory>
#include <string>

namespace linglink {

class TranslationEngine {
public:
    TranslationEngine(const std::string &path, int threads, bool add_generation_prompt = false);
    ~TranslationEngine();
    // A single user message, already formatted per Tencent's translation instructions.
    std::string translate(const std::string &instruction);

private:
    struct State;
    std::unique_ptr<State> state_;
};

} // namespace linglink
