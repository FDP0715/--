package com.offlinebean.android;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTts;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/** CPU-only speech inference from the locally installed Sherpa model packs. */
public final class SpeechEngine implements AutoCloseable {
    public static final String MODELS_PATH = "models/speech";
    public static final int INPUT_SAMPLE_RATE = 16_000;

    private static final String ASR_PACK = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17";
    private static final long PLAYBACK_STALL_MS = 10_000;

    private final File modelRoot;
    private final Object recognizerLock = new Object();
    private final Object ttsLock = new Object();
    private final AtomicLong cancellation = new AtomicLong();

    private volatile boolean closed;
    private OfflineRecognizer recognizer;
    private OfflineTts tts;
    private String ttsKey;

    public SpeechEngine(Context context) {
        modelRoot = new File(Objects.requireNonNull(context, "context").getFilesDir(), MODELS_PATH);
    }

    /** Decodes a complete utterance: normalized mono float PCM at 16 kHz. Call off the UI thread. */
    public String transcribe(float[] samples) throws Exception {
        Objects.requireNonNull(samples, "samples");
        synchronized (recognizerLock) {
            requireOpen();
            if (samples.length < INPUT_SAMPLE_RATE / 40) {
                return "";
            }
            if (recognizer == null) {
                recognizer = createRecognizer();
            }
            OfflineStream stream = recognizer.createStream();
            try {
                stream.acceptWaveform(samples, INPUT_SAMPLE_RATE);
                recognizer.decode(stream);
                return recognizer.getResult(stream).getText().trim();
            } finally {
                stream.release();
            }
        }
    }

    /**
     * Generates and plays text on the current audio route. Blocks through playback, or returns
     * when {@link #stop()} cancels the utterance. Call off the UI thread.
     */
    public void speak(String text) throws Exception {
        speak(text, "zh");
    }

    public void speak(String text, String language) throws Exception {
        String utterance = Objects.requireNonNull(text, "text").trim();
        long ticket = cancellation.get();
        synchronized (ttsLock) {
            requireOpen();
            if (utterance.isEmpty() || isCancelled(ticket)) {
                return;
            }
            OfflineVoice voice = OfflineVoice.select(modelRoot, language);
            loadVoice(voice);
            if (!isCancelled(ticket)) {
                GeneratedAudio audio = generate(voice, utterance, language);
                if (!isCancelled(ticket)) {
                    play(audio, ticket);
                }
            }
        }
    }

    GeneratedAudio synthesize(String text, String language) throws IOException {
        synchronized (ttsLock) {
            requireOpen();
            OfflineVoice voice = OfflineVoice.select(modelRoot, language);
            loadVoice(voice);
            return generate(voice, text, language);
        }
    }

    private GeneratedAudio generate(OfflineVoice voice, String text, String language) throws IOException {
        GeneratedAudio result = voice.generate(tts, text, language);
        if (result.getSampleRate() <= 0 || result.getSamples().length == 0) {
            throw new IOException("模型没有生成可播放的语音：" + language);
        }
        return result;
    }

    private void loadVoice(OfflineVoice voice) throws IOException {
        if (!voice.key.equals(ttsKey)) {
            releaseVoice();
            tts = voice.load();
            ttsKey = voice.key;
        }
    }

    private void releaseVoice() {
        if (tts != null) {
            tts.release();
            tts = null;
        }
        ttsKey = null;
    }

    /** Cancels pending or active speech. An ONNX call already in progress may finish silently. */
    public void stop() {
        cancellation.incrementAndGet();
    }

    /** Stops playback and releases native models after any in-flight inference finishes. */
    @Override
    public void close() {
        closed = true;
        stop();
        try {
            synchronized (ttsLock) {
                releaseVoice();
            }
        } finally {
            synchronized (recognizerLock) {
                if (recognizer != null) {
                    recognizer.release();
                    recognizer = null;
                }
            }
        }
    }

    private OfflineRecognizer createRecognizer() throws IOException {
        File pack = new File(modelRoot, ASR_PACK);
        OfflineSenseVoiceModelConfig senseVoice = new OfflineSenseVoiceModelConfig();
        senseVoice.setModel(requireFile(pack, "model.int8.onnx"));
        senseVoice.setLanguage("auto");
        senseVoice.setUseInverseTextNormalization(true);

        OfflineModelConfig model = new OfflineModelConfig();
        model.setSenseVoice(senseVoice);
        model.setTokens(requireFile(pack, "tokens.txt"));
        model.setModelType("sense_voice");
        model.setNumThreads(cpuThreads());

        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(model);
        return new OfflineRecognizer(null, config);
    }

    private void play(GeneratedAudio audio, long ticket) throws IOException, InterruptedException {
        float[] samples = audio.getSamples();
        int sampleRate = audio.getSampleRate();
        if (sampleRate <= 0 || samples.length == 0) {
            throw new IOException("Sherpa did not synthesize any playable audio");
        }
        int minBuffer = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT);
        if (minBuffer <= 0) {
            throw new IOException("AudioTrack does not support mono float PCM at " + sampleRate + " Hz");
        }

        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build())
                .setBufferSizeInBytes(Math.max(minBuffer, sampleRate * Float.BYTES / 10))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        try {
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                throw new IOException("AudioTrack failed to initialize");
            }
            if (isCancelled(ticket)) {
                return;
            }
            // Some devices wait for the full initial buffer even for a shorter utterance.
            float[] padding = new float[Math.max(0, track.getBufferSizeInFrames() - samples.length)];
            int written = write(track, samples, 0);
            int padded = 0;
            track.play();
            long played = 0;
            long lastProgress = SystemClock.elapsedRealtime();
            while (!isCancelled(ticket)) {
                long head = track.getPlaybackHeadPosition() & 0xffff_ffffL;
                if (head >= samples.length) {
                    return;
                }
                int count = 0;
                if (written < samples.length) {
                    count = write(track, samples, written);
                    written += count;
                } else if (padded < padding.length) {
                    count = write(track, padding, padded);
                    padded += count;
                }
                if (head > played || count > 0) {
                    played = head;
                    lastProgress = SystemClock.elapsedRealtime();
                } else if (SystemClock.elapsedRealtime() - lastProgress > PLAYBACK_STALL_MS) {
                    throw new IOException("AudioTrack playback stalled");
                }
                if (count == 0) {
                    Thread.sleep(10);
                }
            }
        } finally {
            try {
                if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause();
                    track.flush();
                }
            } finally {
                track.release();
            }
        }
    }

    private static int write(AudioTrack track, float[] samples, int offset) throws IOException {
        int count = track.write(samples, offset, samples.length - offset, AudioTrack.WRITE_NON_BLOCKING);
        if (count < 0) {
            throw new IOException("AudioTrack write failed: " + count);
        }
        return count;
    }

    private boolean isCancelled(long ticket) {
        return closed || cancellation.get() != ticket || Thread.currentThread().isInterrupted();
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("SpeechEngine is closed");
        }
    }

    private static int cpuThreads() {
        return Math.max(1, Math.min(2, Runtime.getRuntime().availableProcessors()));
    }

    private static String requireFile(File directory, String name) throws IOException {
        File file = new File(directory, name);
        if (!file.isFile() || !file.canRead() || file.length() == 0) {
            throw new FileNotFoundException("Missing offline speech model file: " + file);
        }
        return file.getAbsolutePath();
    }
}
