package com.linglink.offline;

import android.icu.text.Transliterator;
import android.os.Build;
import android.text.TextUtils;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Collections;
import java.util.Locale;

/** Resolves the selected offline voice, independently of translation and recognition. */
final class OfflineVoice {
    private static final String MELO = "vits-melo-tts-zh_en";
    private static final String[] MELO_RULES = {"phone.fst", "date.fst", "number.fst", "new_heteronym.fst"};
    private static final String ALTERNATIVES = "tts-alternatives/";
    private static final String ESPEAK = "tts/espeak-ng-data";

    enum Backend {
        DEFAULT("默认", ""),
        KOKORO("Kokoro v1.1", "kokoro"),
        PIPER_LESSAC("Piper Lessac", "piper-lessac"),
        KOKORO_V1_0("Kokoro v1.0", "kokoro-v1.0");

        public final String label;
        private final String subdirectory;

        Backend(String label, String subdirectory) {
            this.label = label;
            this.subdirectory = subdirectory;
        }
    }

    // ID order is from the exact Sherpa ONNX export, not the original voice file names.
    // eSpeak voice spelling is also runtime-specific (e.g. "en" and "fr", not "en-gb"/"fr-fr").
    private record KokoroVoice(int sid, String espeakVoice, String voiceFile, String dictionary,
                               boolean mandarin) {}

    private static final KokoroVoice V11_ENGLISH =
            new KokoroVoice(2, "en", "gmw/en", "en_dict", false); // bf_vale
    private static final KokoroVoice V11_MANDARIN =
            new KokoroVoice(3, "en-us", "gmw/en-US", "en_dict", true); // zf_001
    private static final KokoroVoice V10_ENGLISH =
            new KokoroVoice(3, "en-us", "gmw/en-US", "en_dict", false); // af_heart
    private static final KokoroVoice V10_MANDARIN =
            new KokoroVoice(45, "en-us", "gmw/en-US", "en_dict", true); // zf_xiaobei

    final String key;
    private final File modelRoot, directory;
    private final String mode;
    private final Backend backend;
    private final KokoroVoice kokoroVoice;

    private OfflineVoice(String key, File modelRoot, File directory, String mode) {
        this(key, modelRoot, directory, mode, Backend.DEFAULT, null);
    }

    private OfflineVoice(String key, File modelRoot, File directory, String mode,
                         Backend backend, KokoroVoice kokoroVoice) {
        this.key = key;
        this.modelRoot = modelRoot;
        this.directory = directory;
        this.mode = mode;
        this.backend = backend;
        this.kokoroVoice = kokoroVoice;
    }

    static OfflineVoice select(File modelRoot, String language) throws IOException {
        return select(modelRoot, language, Backend.DEFAULT);
    }

    static OfflineVoice select(File modelRoot, String language, Backend backend) throws IOException {
        if (!TranslationEngine.supportedLanguages().contains(language)) {
            throw new IllegalArgumentException("未知朗读语言：" + language);
        }
        if (backend == null) throw new IllegalArgumentException("未选择朗读引擎");
        if (backend != Backend.DEFAULT) {
            return selectAlternative(modelRoot, language, backend);
        }
        if (language.equals("zh") || language.equals("zh-Hant") || language.equals("en")) {
            return new OfflineVoice(MELO, modelRoot, new File(modelRoot, MELO), "melo");
        }
        File directory = new File(modelRoot, "tts/" + language);
        File marker = new File(directory, "frontend.txt");
        if (!marker.isFile()) throw new FileNotFoundException("未导入 " + language + " 朗读模型");
        if (marker.length() > 64) throw new IOException("无效的朗读模型配置：" + language);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(marker), StandardCharsets.UTF_8))) {
            String mode = reader.readLine();
            if (mode == null) throw new IOException("无效的朗读模型配置：" + language);
            return new OfflineVoice(language, modelRoot, directory, mode.trim());
        }
    }

    private static OfflineVoice selectAlternative(File modelRoot, String language, Backend backend) {
        String path = ALTERNATIVES + backend.subdirectory;
        File directory = new File(modelRoot, path);
        if (backend == Backend.PIPER_LESSAC && "en".equals(language)) {
            return new OfflineVoice(path, modelRoot, directory, "espeak", backend, null);
        }
        KokoroVoice voice = switch (backend) {
            case KOKORO -> switch (language) {
                case "en" -> V11_ENGLISH;
                case "zh", "zh-Hant" -> V11_MANDARIN;
                default -> null;
            };
            case KOKORO_V1_0 -> switch (language) {
                case "en" -> V10_ENGLISH;
                case "zh", "zh-Hant" -> V10_MANDARIN;
                case "es" -> new KokoroVoice(28, "es", "roa/es", "es_dict", false); // ef_dora
                case "fr" -> new KokoroVoice(30, "fr", "roa/fr", "fr_dict", false); // ff_siwis
                case "hi" -> new KokoroVoice(31, "hi", "inc/hi", "hi_dict", false); // hf_alpha
                case "it" -> new KokoroVoice(35, "it", "roa/it", "it_dict", false); // if_sara
                case "pt" -> new KokoroVoice(42, "pt-br", "roa/pt-BR", "pt_dict", false); // pf_dora
                default -> null;
            };
            default -> null;
        };
        if (voice == null) throw new IllegalArgumentException(backend.label + " 不支持朗读语言：" + language);
        // Mandarin config includes Chinese text normalization; only the two Chinese UI codes can share it.
        String key = path + "/" + (voice.mandarin() ? "zh" : language);
        return new OfflineVoice(key, modelRoot, directory, "kokoro", backend, voice);
    }

    static boolean installed(File modelRoot, String language) {
        return installed(modelRoot, language, Backend.DEFAULT);
    }

    static boolean installed(File modelRoot, String language, Backend backend) {
        try {
            select(modelRoot, language, backend).configuration();
            return true;
        } catch (IOException | IllegalArgumentException ignored) {
            return false;
        }
    }

    OfflineTts load() throws IOException {
        return new OfflineTts(null, configuration());
    }

    private OfflineTtsConfig configuration() throws IOException {
        OfflineTtsModelConfig model = new OfflineTtsModelConfig();
        model.setNumThreads(Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors())));
        OfflineTtsConfig config = new OfflineTtsConfig();
        config.setModel(model);
        if (kokoroVoice != null) {
            configureKokoro(model, config);
            return config;
        }
        if (backend == Backend.PIPER_LESSAC) {
            OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
            vits.setModel(require(directory, "en_US-lessac-low.onnx"));
            vits.setTokens(require(directory, "tokens.txt"));
            vits.setDataDir(requireEspeak("gmw/en-US", "en_dict"));
            model.setVits(vits);
            return config;
        }
        if ("supertonic".equals(mode)) {
            if (!"ja".equals(key)) throw new IOException("不支持此朗读语言的 Supertonic 配置：" + key);
            model.setSupertonic(new OfflineTtsSupertonicModelConfig(
                require(directory, "duration_predictor.int8.onnx"),
                require(directory, "text_encoder.int8.onnx"),
                require(directory, "vector_estimator.int8.onnx"),
                require(directory, "vocoder.int8.onnx"),
                require(directory, "tts.json"),
                require(directory, "unicode_indexer.bin"),
                require(directory, "voice.bin")));
            return config;
        }

        OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig();
        vits.setModel(require(directory, "model.onnx"));
        vits.setTokens(require(directory, "tokens.txt"));
        String rules = "";
        switch (mode) {
            case "melo" -> {
                vits.setLexicon(require(directory, "lexicon.txt"));
                String[] paths = new String[MELO_RULES.length];
                for (int i = 0; i < paths.length; i++) paths[i] = require(directory, MELO_RULES[i]);
                rules = TextUtils.join(",", paths);
            }
            case "lexicon" -> {
                vits.setLexicon(require(directory, "lexicon.txt"));
                rules = require(directory, "rule.fst");
            }
            case "espeak" -> {
                File data = new File(modelRoot, ESPEAK);
                require(data, "phondata");
                vits.setDataDir(data.getAbsolutePath());
            }
            case "characters" -> { /* The model tokenizes its own native alphabet. */ }
            default -> throw new IOException("不支持此朗读模型前端：" + mode);
        }
        model.setVits(vits);
        config.setRuleFsts(rules);
        return config;
    }

    private void configureKokoro(OfflineTtsModelConfig model, OfflineTtsConfig config) throws IOException {
        OfflineTtsKokoroModelConfig kokoro = new OfflineTtsKokoroModelConfig();
        kokoro.setModel(require(directory, "model.int8.onnx"));
        kokoro.setTokens(require(directory, "tokens.txt"));
        String voices = require(directory, "voices.bin");
        // 510 frames × 256 float32 values for each of the 103 (v1.1) or 54 (v1.0) speakers.
        long expectedBytes = (backend == Backend.KOKORO ? 103L : 54L) * 510 * 256 * Float.BYTES;
        if (new File(voices).length() != expectedBytes) {
            throw new IOException("无效的朗读音色文件：" + directory.getName() + "/voices.bin");
        }
        kokoro.setVoices(voices);
        kokoro.setDataDir(requireEspeak(kokoroVoice.voiceFile(), kokoroVoice.dictionary()));
        kokoro.setLang(kokoroVoice.espeakVoice());
        if (kokoroVoice.mandarin()) {
            kokoro.setLexicon(TextUtils.join(",", new String[]{
                    require(directory, "lexicon-us-en.txt"), require(directory, "lexicon-zh.txt")}));
            config.setRuleFsts(TextUtils.join(",", new String[]{
                    require(directory, "date-zh.fst"), require(directory, "phone-zh.fst"),
                    require(directory, "number-zh.fst")}));
        }
        model.setKokoro(kokoro);
        config.setMaxNumSentences(1);
    }

    private String requireEspeak(String voiceFile, String dictionary) throws IOException {
        // Sherpa initializes eSpeak once per process; all frontends must use the same tree.
        File data = new File(modelRoot, ESPEAK);
        require(data, "phondata");
        require(data, "phonindex");
        require(data, "phontab");
        require(data, dictionary);
        require(data, "lang/" + voiceFile);
        return data.getAbsolutePath();
    }

    GeneratedAudio generate(OfflineTts tts, String text, String language) {
        String normalized = normalize(text, language);
        if (kokoroVoice != null) {
            GenerationConfig generation = new GenerationConfig();
            generation.setSid(kokoroVoice.sid());
            return tts.generateWithConfig(normalized, generation);
        }
        if ("supertonic".equals(mode)) {
            GenerationConfig generation = new GenerationConfig();
            generation.setSid(0);
            generation.setNumSteps(8);
            generation.setExtra(Collections.singletonMap("lang", language));
            return tts.generateWithConfig(normalized, generation);
        }
        return tts.generate(normalized, 0, 1.0f);
    }

    private String normalize(String text, String language) {
        String nfc = Normalizer.normalize(text, Normalizer.Form.NFC);
        if ("zh-Hant".equals(language) && Build.VERSION.SDK_INT >= 29) {
            return Api29.simplify(nfc);
        }
        if ("mn".equals(language) && "characters".equals(mode)) {
            // This MMS voice's published vocabulary uses these legacy Cyrillic symbols.
            return nfc.toLowerCase(Locale.ROOT).replace('ө', 'ѳ').replace('ш', 'щ');
        }
        return nfc;
    }

    private static class Api29 {
        static String simplify(String text) {
            return Transliterator.getInstance("Traditional-Simplified").transliterate(text);
        }
    }

    private static String require(File dir, String name) throws IOException {
        File file = new File(dir, name);
        if (!file.isFile() || !file.canRead() || file.length() == 0) {
            throw new FileNotFoundException("缺少朗读模型文件：" + dir.getName() + "/" + name);
        }
        return file.getAbsolutePath();
    }
}
