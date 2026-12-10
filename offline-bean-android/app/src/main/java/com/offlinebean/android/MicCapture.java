package com.offlinebean.android;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;

import java.io.IOException;
import java.util.Arrays;

final class MicCapture {
    private static final int RATE = 16000;
    private static final int LIMIT = RATE * 60;
    volatile boolean stopped;

    @SuppressLint("MissingPermission") // The activity checks RECORD_AUDIO before creating a capture.
    float[] read(Runnable onStarted) throws IOException {
        int buffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (buffer <= 0) throw new IOException("设备不支持 16 kHz 录音");
        AudioRecord record = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(buffer * 2, 6400));
        float[] audio = new float[LIMIT];
        short[] frame = new short[1600];
        int size = 0;
        try {
            if (record.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("无法初始化麦克风");
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IOException("无法开始录音");
            }
            onStarted.run();
            while (!stopped && size < LIMIT) {
                int n = record.read(frame, 0, Math.min(frame.length, LIMIT - size), AudioRecord.READ_NON_BLOCKING);
                if (n < 0) throw new IOException("读取麦克风失败：" + n);
                for (int i = 0; i < n; i++) audio[size++] = frame[i] / 32768.0f;
                if (n == 0) SystemClock.sleep(10);
            }
        } finally {
            if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop();
            record.release();
        }
        if (size < RATE / 5) throw new IOException("录音太短，请再试一次");
        return Arrays.copyOf(audio, size);
    }
}
