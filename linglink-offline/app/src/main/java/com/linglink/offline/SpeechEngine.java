package com.linglink.offline;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineTts;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/** CPU-only speech inference from the locally installed Sherpa model packs. */
public final class SpeechEngine implements AutoCloseable {
    public static final String MODELS_PATH = "models/speech";
    public static final int INPUT_SAMPLE_RATE = 16_000;

    private static final int MIN_ASR_SAMPLES = INPUT_SAMPLE_RATE / 40;
    private static final long PLAYBACK_STALL_MS = 10_000;

    private final File modelRoot;
    private final Object recognizerLock = new Object();
    private final Object ttsLock = new Object();
    private final AtomicLong cancellation = new AtomicLong();

    private volatile boolean closed;
    private OfflineRecognizer recognizer;
    private OfflineAsr recognizerAsr;
    private OfflineTts tts;
    private String ttsKey;

    public SpeechEngine(Context context) {
        modelRoot = new File(Objects.requireNonNull(context, "context").getFilesDir(), MODELS_PATH);
    }

    /** Decodes a complete utterance: normalized mono float PCM at 16 kHz. Call off the UI thread. */
    public String transcribe(float[] samples) throws Exception {
        return transcribe(samples, OfflineAsr.SENSE_VOICE);
    }

    /** Decodes with the requested installed backend. Call off the UI thread. */
    public String transcribe(float[] samples, OfflineAsr asr) throws Exception {
        Objects.requireNonNull(samples, "samples");
        Objects.requireNonNull(asr, "asr");
        synchronized (recognizerLock) {
            requireOpen();
            if (samples.length < MIN_ASR_SAMPLES) {
                return "";
            }
            loadRecognizer(asr);

            int limit = asr.maxChunkSamples();
            if (samples.length <= limit) {
                return decode(samples);
            }
            StringBuilder result = new StringBuilder();
            for (int from = 0; from < samples.length;) {
                int to = chunkEnd(samples, from, limit);
                if (containsNonzeroSample(samples, from, to)) {
                    String text = decode(Arrays.copyOfRange(samples, from, to));
                    if (!text.isEmpty()) {
                        if (result.length() != 0) result.append(' ');
                        result.append(text);
                    }
                }
                from = to;
            }
            return result.toString();
        }
    }

    private String decode(float[] samples) {
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(samples, INPUT_SAMPLE_RATE);
            recognizer.decode(stream);
            return recognizer.getResult(stream).getText().trim();
        } finally {
            stream.release();
        }
    }

    private static boolean containsNonzeroSample(float[] samples, int from, int to) {
        // Avoid feeding an entirely silent split to a decoder that may output a silence marker.
        for (int i = from; i < to; i++) {
            if (samples[i] != 0.0f) return true;
        }
        return false;
    }

    private static int chunkEnd(float[] samples, int from, int limit) {
        if (samples.length - from <= limit) return samples.length;
        // Avoid leaving a sliver of audio with too little context for the final decode.
        return quietCut(samples, from, Math.min(from + limit, samples.length - INPUT_SAMPLE_RATE));
    }

    // Choose the quietest 20 ms frame in the two seconds before the decoder's limit.
    private static int quietCut(float[] samples, int from, int limit) {
        int frame = INPUT_SAMPLE_RATE / 50;
        int searchFrom = Math.max(from, limit - 2 * INPUT_SAMPLE_RATE);
        int cut = limit;
        float lowest = Float.POSITIVE_INFINITY;
        for (int end = limit; end - frame >= searchFrom; end -= frame) {
            float energy = 0;
            for (int i = end - frame; i < end; i++) {
                energy += samples[i] * samples[i];
            }
            if (energy < lowest) {
                cut = end - frame / 2;
                lowest = energy;
            }
        }
        return cut;
    }

    /**
     * Generates and plays text on the current audio route. Blocks through playback, or returns
     * when {@link #stop()} cancels the utterance. Call off the UI thread.
     */
    public void speak(String text) throws Exception {
        speak(text, "zh");
    }

    public void speak(String text, String language) throws Exception {
        speak(text, language, OfflineVoice.Backend.DEFAULT);
    }

    void speak(String text, String language, OfflineVoice.Backend backend) throws Exception {
        String utterance = Objects.requireNonNull(text, "text").trim();
        long ticket = cancellation.get();
        synchronized (ttsLock) {
            requireOpen();
            if (utterance.isEmpty() || isCancelled(ticket)) {
                return;
            }
            OfflineVoice voice = OfflineVoice.select(modelRoot, language, backend);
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
        return synthesize(text, language, OfflineVoice.Backend.DEFAULT);
    }

    GeneratedAudio synthesize(String text, String language, OfflineVoice.Backend backend) throws IOException {
        synchronized (ttsLock) {
            requireOpen();
            OfflineVoice voice = OfflineVoice.select(modelRoot, language, backend);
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
                releaseRecognizer();
            }
        }
    }

    private void loadRecognizer(OfflineAsr asr) throws IOException {
        if (recognizerAsr != asr) {
            OfflineRecognizerConfig config = asr.configuration(modelRoot, cpuThreads());
            // Validate files before switching, and keep only one native model in memory.
            releaseRecognizer();
            recognizer = new OfflineRecognizer(null, config);
            recognizerAsr = asr;
        }
    }

    private void releaseRecognizer() {
        OfflineRecognizer previous = recognizer;
        recognizer = null;
        recognizerAsr = null;
        if (previous != null) {
            previous.release();
        }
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
}
