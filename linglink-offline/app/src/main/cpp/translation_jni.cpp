#include "translation_engine.h"

#include <jni.h>

#include <cstdint>
#include <exception>
#include <string>

namespace {

using linglink::TranslationEngine;

std::string bytes(JNIEnv *env, jbyteArray input) {
    const auto length = env->GetArrayLength(input);
    std::string result(length, '\0');
    env->GetByteArrayRegion(input, 0, length, reinterpret_cast<jbyte *>(result.data()));
    return result;
}

void report(JNIEnv *env, const char *type, const char *message) {
    if (!env->ExceptionCheck()) {
        if (jclass exception = env->FindClass(type)) {
            env->ThrowNew(exception, message);
        }
    }
}

jlong open(JNIEnv *env, jbyteArray path, jint threads, bool add_generation_prompt) {
    try {
        const auto model_path = bytes(env, path);
        if (env->ExceptionCheck()) {
            return 0;
        }
        return reinterpret_cast<jlong>(new TranslationEngine(model_path, threads, add_generation_prompt));
    } catch (const std::exception &error) {
        report(env, "java/io/IOException", error.what());
    } catch (...) {
        report(env, "java/io/IOException", "Unknown error loading Hy-MT");
    }
    return 0;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_linglink_offline_TranslationEngine_nativeOpen(
    JNIEnv *env, jclass, jbyteArray path, jint threads) {
    return open(env, path, threads, false);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_linglink_offline_TranslationEngine_nativeOpenWithAssistantPrompt(
    JNIEnv *env, jclass, jbyteArray path, jint threads) {
    return open(env, path, threads, true);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_linglink_offline_TranslationEngine_nativeTranslate(
    JNIEnv *env, jclass, jlong handle, jbyteArray input) {
    try {
        const auto instruction = bytes(env, input);
        if (env->ExceptionCheck()) {
            return nullptr;
        }
        auto *engine = reinterpret_cast<TranslationEngine *>(handle);
        const auto result = engine->translate(instruction);
        const auto size = static_cast<jsize>(result.size());
        jbyteArray output = env->NewByteArray(size);
        if (output != nullptr) {
            env->SetByteArrayRegion(output, 0, size, reinterpret_cast<const jbyte *>(result.data()));
        }
        return output;
    } catch (const std::exception &error) {
        report(env, "java/lang/IllegalStateException", error.what());
    } catch (...) {
        report(env, "java/lang/IllegalStateException", "Unknown error running Hy-MT");
    }
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_com_linglink_offline_TranslationEngine_nativeClose(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<TranslationEngine *>(handle);
}
