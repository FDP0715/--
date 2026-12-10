#include "translation_engine.h"

#include <exception>
#include <iostream>
#include <string_view>

int main(int argc, char **argv) {
    const bool assistant = argc > 1 && std::string_view(argv[1]) == "--assistant";
    const int model = assistant ? 2 : 1;
    if (argc < model + 2) {
        std::cerr << "Usage: translation_smoke [--assistant] MODEL.gguf 'instruction' [more instructions...]\n";
        return 2;
    }
    try {
        linglink::TranslationEngine engine(argv[model], 4, assistant);
        for (int i = model + 1; i < argc; ++i) {
            std::cout << engine.translate(argv[i]) << '\n';
        }
    } catch (const std::exception &error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
