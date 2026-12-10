#include "translation_engine.h"

#include <exception>
#include <iostream>

int main(int argc, char **argv) {
    if (argc < 3) {
        std::cerr << "Usage: translation_smoke MODEL.gguf 'instruction' [more instructions...]\n";
        return 2;
    }
    try {
        offlinebean::TranslationEngine engine(argv[1], 4);
        for (int i = 2; i < argc; ++i) {
            std::cout << engine.translate(argv[i]) << '\n';
        }
    } catch (const std::exception &error) {
        std::cerr << error.what() << '\n';
        return 1;
    }
}
