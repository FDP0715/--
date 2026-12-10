package com.linglink.offline;

import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.function.Consumer;

/** Splits 16 kHz microphone audio into utterances for offline decoding. */
final class VoiceActivity implements AutoCloseable {
    private final Vad vad;

    static boolean installed(File speechRoot) {
        File model = model(speechRoot);
        return model.isFile() && model.canRead() && model.length() > 0;
    }

    private static File model(File speechRoot) {
        return new File(speechRoot, "vad/silero_vad.onnx");
    }

    VoiceActivity(File speechRoot) throws FileNotFoundException {
        if (!installed(speechRoot)) throw new FileNotFoundException("未导入 Silero 语音分段模型");
        SileroVadModelConfig silero = new SileroVadModelConfig();
        silero.setModel(model(speechRoot).getAbsolutePath());
        silero.setWindowSize(512);
        silero.setMinSpeechDuration(0.25f);
        silero.setMinSilenceDuration(0.45f);
        silero.setMaxSpeechDuration(12f);
        VadModelConfig config = new VadModelConfig();
        config.setSampleRate(SpeechEngine.INPUT_SAMPLE_RATE);
        config.setNumThreads(1);
        config.setSileroVadModelConfig(silero);
        vad = new Vad(null, config);
    }

    void accept(float[] frame, Consumer<float[]> onSegment) {
        vad.acceptWaveform(frame);
        drain(onSegment);
    }

    void finish(Consumer<float[]> onSegment) {
        // A final microphone read need not fill a 512-sample Silero window.
        vad.acceptWaveform(new float[512]);
        vad.flush();
        drain(onSegment);
    }

    private void drain(Consumer<float[]> onSegment) {
        while (!vad.empty()) {
            float[] samples = vad.front().getSamples();
            vad.pop();
            if (samples.length >= SpeechEngine.INPUT_SAMPLE_RATE / 5) onSegment.accept(samples);
        }
    }

    @Override public void close() {
        vad.release();
    }
}
