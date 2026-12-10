package com.linglink.offline;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.NoiseSuppressor;
import android.os.SystemClock;

import java.io.IOException;
import java.util.Arrays;
import java.util.function.Consumer;

final class MicCapture {
    private static final int RATE = 16000;
    private static final int LIMIT = RATE * 60;
    volatile boolean stopped;

    float[] read(Runnable onStarted) throws IOException {
        return read(onStarted, null, false);
    }

    @SuppressLint("MissingPermission") // The activity checks RECORD_AUDIO before creating a capture.
    float[] read(Runnable onStarted, Consumer<float[]> onAudio, boolean enhance) throws IOException {
        int buffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (buffer <= 0) throw new IOException("设备不支持 16 kHz 录音");
        AudioRecord record = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(buffer * 2, 6400));
        float[] audio = new float[LIMIT];
        short[] frame = new short[1600];
        int size = 0;
        AudioEffect echo = null, noise = null;
        try {
            if (record.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("无法初始化麦克风");
            if (enhance) {
                echo = effect(record.getAudioSessionId(), true);
                noise = effect(record.getAudioSessionId(), false);
            }
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IOException("无法开始录音");
            }
            onStarted.run();
            while (!stopped && size < LIMIT) {
                int n = record.read(frame, 0, Math.min(frame.length, LIMIT - size), AudioRecord.READ_NON_BLOCKING);
                if (n < 0) throw new IOException("读取麦克风失败：" + n);
                int start = size;
                for (int i = 0; i < n; i++) audio[size++] = frame[i] / 32768.0f;
                if (onAudio != null && n > 0) onAudio.accept(Arrays.copyOfRange(audio, start, size));
                if (n == 0) SystemClock.sleep(10);
            }
        } finally {
            try {
                if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop();
            } finally {
                if (echo != null) echo.release();
                if (noise != null) noise.release();
                record.release();
            }
        }
        if (size < RATE / 5) throw new IOException("录音太短，请再试一次");
        return Arrays.copyOf(audio, size);
    }

    private static AudioEffect effect(int session, boolean echo) {
        AudioEffect effect = null;
        try {
            if (echo && AcousticEchoCanceler.isAvailable()) effect = AcousticEchoCanceler.create(session);
            if (!echo && NoiseSuppressor.isAvailable()) effect = NoiseSuppressor.create(session);
            if (effect != null && effect.setEnabled(true) == AudioEffect.SUCCESS) return effect;
        } catch (RuntimeException unavailable) {
            android.util.Log.w("LingLinkOffline", "Device audio effect unavailable", unavailable);
        }
        if (effect != null) effect.release();
        return null;
    }
}
