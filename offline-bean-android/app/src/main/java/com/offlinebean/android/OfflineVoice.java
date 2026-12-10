package com.offlinebean.android;

import android.icu.text.Transliterator;
import android.os.Build;
import android.text.TextUtils;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.GenerationConfig;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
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

    final String key;
    private final File modelRoot, directory;
    private final String mode;

    private OfflineVoice(String key, File modelRoot, File directory, String mode) {
        this.key = key;
        this.modelRoot = modelRoot;
        this.directory = directory;
        this.mode = mode;
    }

    static OfflineVoice select(File modelRoot, String language) throws IOException {
        if (!TranslationEngine.supportedLanguages().contains(language)) {
            throw new IllegalArgumentException("未知朗读语言：" + language);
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

    static boolean installed(File modelRoot, String language) {
        try {
            select(modelRoot, language).configuration();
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
                File data = new File(modelRoot, "tts/espeak-ng-data");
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

    GeneratedAudio generate(OfflineTts tts, String text, String language) {
        String normalized = normalize(text, language);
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
