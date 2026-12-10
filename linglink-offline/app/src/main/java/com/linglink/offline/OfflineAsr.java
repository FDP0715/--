package com.linglink.offline;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig;
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;
import com.k2fsa.sherpa.onnx.OfflineZipformerCtcModelConfig;

import java.io.File;
import java.io.FileNotFoundException;

/** Installed offline recognizer packs. Configuration is created without loading a native model. */
enum OfflineAsr {
    SENSE_VOICE("sense-voice", "SenseVoice（默认）"),
    PARAFORMER("paraformer", "Paraformer"),
    ZIPFORMER_CTC("zipformer", "Zipformer CTC"),
    WHISPER_TINY_EN("whisper", "Whisper tiny.en"),
    QWEN3_ASR("qwen3", "Qwen3 ASR");

    final String id;
    final String label;

    OfflineAsr(String id, String label) {
        this.id = id;
        this.label = label;
    }

    @Override
    public String toString() {
        return label;
    }

    boolean installed(File speechRoot) {
        try {
            configuration(speechRoot, 1);
            return true;
        } catch (FileNotFoundException ignored) {
            return false;
        }
    }

    int maxChunkSamples() {
        return switch (this) {
            // Sherpa's Whisper implementation discards frames at its 30-second limit.
            case WHISPER_TINY_EN -> 29 * SpeechEngine.INPUT_SAMPLE_RATE;
            // Leave room for generated text in the 512-token Qwen3 context.
            case QWEN3_ASR -> 20 * SpeechEngine.INPUT_SAMPLE_RATE;
            default -> Integer.MAX_VALUE;
        };
    }

    OfflineRecognizerConfig configuration(File speechRoot, int numThreads)
            throws FileNotFoundException {
        File pack = new File(speechRoot, this == SENSE_VOICE
                ? "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17" : "asr/" + id);
        OfflineModelConfig model = new OfflineModelConfig();
        model.setNumThreads(numThreads);
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(model);
        switch (this) {
            case SENSE_VOICE -> {
                OfflineSenseVoiceModelConfig senseVoice = new OfflineSenseVoiceModelConfig();
                senseVoice.setModel(requireFile(pack, "model.int8.onnx"));
                senseVoice.setLanguage("auto");
                senseVoice.setUseInverseTextNormalization(true);
                model.setSenseVoice(senseVoice);
                model.setTokens(requireFile(pack, "tokens.txt"));
                model.setModelType("sense_voice");
            }
            case PARAFORMER -> {
                OfflineParaformerModelConfig paraformer = new OfflineParaformerModelConfig();
                paraformer.setModel(requireFile(pack, "model.int8.onnx"));
                model.setParaformer(paraformer);
                model.setTokens(requireFile(pack, "tokens.txt"));
                model.setModelType("paraformer");
            }
            case ZIPFORMER_CTC -> {
                OfflineZipformerCtcModelConfig zipformer = new OfflineZipformerCtcModelConfig();
                zipformer.setModel(requireFile(pack, "model.int8.onnx"));
                model.setZipformerCtc(zipformer);
                model.setTokens(requireFile(pack, "tokens.txt"));
            }
            case WHISPER_TINY_EN -> {
                OfflineWhisperModelConfig whisper = new OfflineWhisperModelConfig();
                whisper.setEncoder(requireFile(pack, "tiny.en-encoder.int8.onnx"));
                whisper.setDecoder(requireFile(pack, "tiny.en-decoder.int8.onnx"));
                whisper.setLanguage("en");
                whisper.setTask("transcribe");
                model.setWhisper(whisper);
                model.setTokens(requireFile(pack, "tiny.en-tokens.txt"));
                model.setModelType("whisper");
            }
            case QWEN3_ASR -> {
                OfflineQwen3AsrModelConfig qwen = new OfflineQwen3AsrModelConfig();
                qwen.setConvFrontend(requireFile(pack, "conv_frontend.onnx"));
                qwen.setEncoder(requireFile(pack, "encoder.int8.onnx"));
                qwen.setDecoder(requireFile(pack, "decoder.int8.onnx"));
                File tokenizer = new File(pack, "tokenizer");
                requireFile(tokenizer, "vocab.json");
                requireFile(tokenizer, "merges.txt");
                requireFile(tokenizer, "tokenizer_config.json");
                qwen.setTokenizer(tokenizer.getAbsolutePath());
                model.setQwen3Asr(qwen);
                config.getFeatConfig().setFeatureDim(128);
            }
        }
        return config;
    }

    private static String requireFile(File directory, String name) throws FileNotFoundException {
        File file = new File(directory, name);
        if (!file.isFile() || !file.canRead() || file.length() == 0) {
            throw new FileNotFoundException("Missing offline speech model file: " + file);
        }
        return file.getAbsolutePath();
    }
}
