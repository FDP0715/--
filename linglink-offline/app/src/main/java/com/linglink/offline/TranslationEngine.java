package com.linglink.offline;

import android.content.Context;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Offline text translation; call translate/provision on a worker thread. */
public final class TranslationEngine implements AutoCloseable {
    public static final String MODEL_FILE_NAME = "hy-mt1.5-1.8b.gguf";

    public enum Backend {
        HY_MT15_Q4_K_M("Hy-MT1.5 · Q4_K_M", MODEL_FILE_NAME, false, false),
        // The Sherry Stride16 model needs the Assistant suffix, unlike the default GGUF.
        HY_MT15_1_25BIT("Hy-MT1.5 · 1.25-bit", "hy-mt1.5-1.25bit.gguf", false, true),
        HY_MT2_Q4_K_M("Hy-MT2 · Q4_K_M", "hy-mt2-q4_k_m.gguf", true, true),
        HY_MT2_1_25BIT("Hy-MT2 · 1.25-bit", "hy-mt2-1.25bit.gguf", true, true);

        public final String label;
        public final String relativePath;
        private final boolean hyMt2;
        private final boolean addGenerationPrompt;

        Backend(String label, String filename, boolean hyMt2, boolean addGenerationPrompt) {
            this.label = label;
            relativePath = "translation/" + filename;
            this.hyMt2 = hyMt2;
            this.addGenerationPrompt = addGenerationPrompt;
        }

        /** Whether a readable model file is present under the imported models directory. */
        public boolean installed(File modelsRoot) {
            return available(modelIn(modelsRoot));
        }

        private File modelIn(File modelsRoot) {
            return new File(Objects.requireNonNull(modelsRoot, "modelsRoot"), relativePath);
        }

        private static boolean available(File file) {
            return file.isFile() && file.canRead() && file.length() > 0;
        }
    }

    public static final Backend DEFAULT_BACKEND = Backend.HY_MT15_Q4_K_M;

    private static final Map<String, Language> LANGUAGES;

    static {
        Map<String, Language> languages = new LinkedHashMap<>();
        add(languages, "zh", "Chinese", "中文");
        add(languages, "en", "English", "英语");
        add(languages, "fr", "French", "法语");
        add(languages, "pt", "Portuguese", "葡萄牙语");
        add(languages, "es", "Spanish", "西班牙语");
        add(languages, "ja", "Japanese", "日语");
        add(languages, "tr", "Turkish", "土耳其语");
        add(languages, "ru", "Russian", "俄语");
        add(languages, "ar", "Arabic", "阿拉伯语");
        add(languages, "ko", "Korean", "韩语");
        add(languages, "th", "Thai", "泰语");
        add(languages, "it", "Italian", "意大利语");
        add(languages, "de", "German", "德语");
        add(languages, "vi", "Vietnamese", "越南语");
        add(languages, "ms", "Malay", "马来语");
        add(languages, "id", "Indonesian", "印尼语");
        add(languages, "tl", "Filipino", "菲律宾语");
        add(languages, "hi", "Hindi", "印地语");
        add(languages, "zh-Hant", "Traditional Chinese", "繁体中文");
        add(languages, "pl", "Polish", "波兰语");
        add(languages, "cs", "Czech", "捷克语");
        add(languages, "nl", "Dutch", "荷兰语");
        add(languages, "km", "Khmer", "高棉语");
        add(languages, "my", "Burmese", "缅甸语");
        add(languages, "fa", "Persian", "波斯语");
        add(languages, "gu", "Gujarati", "古吉拉特语");
        add(languages, "ur", "Urdu", "乌尔都语");
        add(languages, "te", "Telugu", "泰卢固语");
        add(languages, "mr", "Marathi", "马拉地语");
        add(languages, "he", "Hebrew", "希伯来语");
        add(languages, "bn", "Bengali", "孟加拉语");
        add(languages, "ta", "Tamil", "泰米尔语");
        add(languages, "uk", "Ukrainian", "乌克兰语");
        add(languages, "bo", "Tibetan", "藏语");
        add(languages, "kk", "Kazakh", "哈萨克语");
        add(languages, "mn", "Mongolian", "蒙古语");
        add(languages, "ug", "Uyghur", "维吾尔语");
        add(languages, "yue", "Cantonese", "粤语");
        LANGUAGES = Collections.unmodifiableMap(languages);
    }

    private final Backend backend;
    private final File model;
    private final boolean useMlKit;
    private long handle;
    private boolean closed;

    public TranslationEngine(Context context) {
        this(context, DEFAULT_BACKEND);
    }

    public TranslationEngine(Context context, Backend backend) {
        this(context, backend, false);
    }

    private TranslationEngine(Context context, Backend backend, boolean useMlKit) {
        this.backend = Objects.requireNonNull(backend, "backend");
        model = backend.modelIn(new File(context.getFilesDir(), "models"));
        this.useMlKit = useMlKit;
    }

    /** Explicitly select Google ML Kit when the Tencent weights cannot be provisioned. */
    public static TranslationEngine mlKitFallback(Context context) {
        return new TranslationEngine(context, DEFAULT_BACKEND, true);
    }

    public static Set<String> supportedLanguages() {
        return LANGUAGES.keySet();
    }

    public synchronized String translate(String text, String sourceLanguage, String targetLanguage)
            throws Exception {
        if (closed) {
            throw new IllegalStateException("Translation engine is closed");
        }
        Objects.requireNonNull(text, "text");
        String source = languageCode(sourceLanguage);
        String target = languageCode(targetLanguage);
        if (text.trim().isEmpty() || source.equals(target)) {
            return text;
        }
        if (useMlKit) {
            return MlKit.run(text, source, target, false);
        }

        String prompt = prompt(text, source, target, backend);
        if (prompt.length() > 32768) {
            throw new IllegalArgumentException("Text exceeds the Hy-MT input limit");
        }
        byte[] instruction = prompt.getBytes(StandardCharsets.UTF_8);
        if (instruction.length > 32768) {
            throw new IllegalArgumentException("Text exceeds the Hy-MT UTF-8 input limit");
        }
        if (handle == 0) {
            if (!Backend.available(model)) {
                throw new FileNotFoundException("Missing " + backend.label + " model: " + model);
            }
            try {
                System.loadLibrary("linglink_offline_translation");
                byte[] path = model.getAbsolutePath().getBytes(StandardCharsets.UTF_8);
                int threads = Runtime.getRuntime().availableProcessors();
                handle = backend.addGenerationPrompt
                        ? nativeOpenWithAssistantPrompt(path, threads) : nativeOpen(path, threads);
            } catch (UnsatisfiedLinkError error) {
                throw new IOException("The Android ARM64 Hy-MT native library is unavailable or out of date",
                        error);
            }
            if (handle == 0) {
                throw new IOException("Hy-MT did not initialize");
            }
        }

        byte[] bytes = nativeTranslate(handle, instruction);
        if (bytes == null) {
            throw new IOException("Hy-MT did not return a translation");
        }
        String result = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
                .toString().trim();
        if (result.isEmpty()) {
            throw new IOException("Hy-MT returned an empty translation");
        }
        return result;
    }

    /** Download ML Kit's required models over Wi-Fi; normal translate never requests a download. */
    public synchronized void provisionMlKit(String sourceLanguage, String targetLanguage)
            throws Exception {
        if (closed) throw new IllegalStateException("Translation engine is closed");
        if (!useMlKit) throw new IllegalStateException("ML Kit fallback was not selected");
        String source = languageCode(sourceLanguage);
        String target = languageCode(targetLanguage);
        if (!source.equals(target)) {
            MlKit.run(null, source, target, true);
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (handle != 0) {
            nativeClose(handle);
            handle = 0;
        }
    }

    static String prompt(String text, String source, String target) {
        return prompt(text, source, target, DEFAULT_BACKEND);
    }

    static String prompt(String text, String source, String target, Backend backend) {
        Language language = LANGUAGES.get(target);
        if (isChinese(source) || isChinese(target)) {
            return "将以下文本翻译为" + language.chinese + "，注意只需要输出翻译后的结果，不要额外解释：\n\n"
                    + text;
        }
        if (backend.hyMt2) {
            return "Translate the following text into " + language.english
                    + ". Note that you should only output the translated result without any "
                    + "additional explanation:\n\n" + text;
        }
        return "Translate the following segment into " + language.english
                + ", without additional explanation.\n\n" + text;
    }

    private static boolean isChinese(String code) {
        return code.equals("zh") || code.equals("zh-Hant") || code.equals("yue");
    }

    private static String languageCode(String code) {
        String normalized = Objects.requireNonNull(code, "language").trim()
                .replace('_', '-').toLowerCase(Locale.ROOT);
        if (normalized.equals("zh-hant") || normalized.startsWith("zh-hant-")
                || normalized.equals("zh-tw") || normalized.equals("zh-hk")
                || normalized.equals("zh-mo")) {
            return "zh-Hant";
        }
        int separator = normalized.indexOf('-');
        if (separator != -1) {
            normalized = normalized.substring(0, separator);
        }
        if (normalized.equals("fil")) normalized = "tl";
        if (normalized.equals("iw")) normalized = "he";
        if (normalized.equals("in")) normalized = "id";
        if (!LANGUAGES.containsKey(normalized)) {
            throw new IllegalArgumentException("Hy-MT does not support language: " + code);
        }
        return normalized;
    }

    private static void add(Map<String, Language> map, String code, String en, String zh) {
        map.put(code, new Language(en, zh));
    }

    private static final class Language {
        final String english;
        final String chinese;

        Language(String english, String chinese) {
            this.english = english;
            this.chinese = chinese;
        }
    }

    // The dependency is optional so a Hy-MT-only app can compile without ML Kit Translate.
    private static final class MlKit {
        private static final String PREFIX = "com.google.mlkit.nl.translate.";

        static String run(String text, String source, String target, boolean provision)
                throws Exception {
            try {
                Class<?> languages = Class.forName(PREFIX + "TranslateLanguage");
                var fromTag = languages.getMethod("fromLanguageTag", String.class);
                // ML Kit may collapse a BCP 47 variant to its base language; don't silently
                // translate zh-Hant or Cantonese using the Simplified Chinese model.
                if (!source.equals(fromTag.invoke(null, source))
                        || !target.equals(fromTag.invoke(null, target))) {
                    throw new IllegalArgumentException(
                            "ML Kit does not support this exact language pair: " + source + " → " + target);
                }
                Class<?> options = Class.forName(PREFIX + "TranslatorOptions");
                Class<?> builder = Class.forName(PREFIX + "TranslatorOptions$Builder");
                Object arguments = builder.getConstructor().newInstance();
                builder.getMethod("setSourceLanguage", String.class).invoke(arguments, source);
                builder.getMethod("setTargetLanguage", String.class).invoke(arguments, target);
                Object client = Class.forName(PREFIX + "Translation").getMethod("getClient", options)
                        .invoke(null, builder.getMethod("build").invoke(arguments));
                Class<?> translator = Class.forName(PREFIX + "Translator");
                try {
                    Object task;
                    if (provision) {
                        String name = "com.google.mlkit.common.model.DownloadConditions";
                        Class<?> conditions = Class.forName(name);
                        Class<?> conditionsBuilder = Class.forName(name + "$Builder");
                        Object criteria = conditionsBuilder.getConstructor().newInstance();
                        conditionsBuilder.getMethod("requireWifi").invoke(criteria);
                        task = translator.getMethod("downloadModelIfNeeded", conditions)
                                .invoke(client, conditionsBuilder.getMethod("build").invoke(criteria));
                    } else {
                        task = translator.getMethod("translate", String.class).invoke(client, text);
                    }
                    Class<?> tasks = Class.forName("com.google.android.gms.tasks.Tasks");
                    Class<?> taskClass = Class.forName("com.google.android.gms.tasks.Task");
                    return (String) tasks.getMethod("await", taskClass, long.class, TimeUnit.class)
                            .invoke(null, task, provision ? 600L : 60L, TimeUnit.SECONDS);
                } finally {
                    translator.getMethod("close").invoke(client);
                }
            } catch (ClassNotFoundException error) {
                throw new IOException("ML Kit fallback requires com.google.mlkit:translate:17.0.3", error);
            } catch (InvocationTargetException error) {
                Throwable cause = error.getCause();
                if (cause instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException(provision ? "ML Kit model provisioning failed"
                        : "ML Kit translation failed; check that the language models are installed", cause);
            }
        }
    }

    private static native long nativeOpen(byte[] path, int threads) throws IOException;
    private static native long nativeOpenWithAssistantPrompt(byte[] path, int threads) throws IOException;
    private static native byte[] nativeTranslate(long handle, byte[] prompt);
    private static native void nativeClose(long handle);
}
