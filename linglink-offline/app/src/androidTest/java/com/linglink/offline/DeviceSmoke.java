package com.linglink.offline;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Bundle;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.k2fsa.sherpa.onnx.GeneratedAudio;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Uses only public/generated fixtures; does not open the microphone or play audio. */
public final class DeviceSmoke extends Instrumentation {
    private static final Map<String, String> SAMPLES = Map.ofEntries(
        Map.entry("zh", "你好，今天天气很好。"), Map.entry("en", "Hello, how are you today?"),
        Map.entry("fr", "Bonjour, comment allez-vous aujourd’hui ?"), Map.entry("pt", "Bom dia, como você está hoje?"),
        Map.entry("es", "Hola, ¿cómo estás hoy?"), Map.entry("ja", "こんにちは。今日はいい天気ですね。"),
        Map.entry("tr", "Merhaba, bugün nasılsınız?"), Map.entry("ru", "Доброе утро, как поживаете?"),
        Map.entry("ar", "مرحبًا، كيف حالك اليوم؟"), Map.entry("ko", "안녕하세요, 오늘은 날씨가 좋습니다."),
        Map.entry("th", "สวัสดีค่ะ วันนี้อากาศดี"), Map.entry("it", "Buongiorno, come stai oggi?"),
        Map.entry("de", "Guten Morgen, wie geht es dir?"), Map.entry("vi", "Chào bạn, hôm nay trời rất đẹp."),
        Map.entry("ms", "Selamat pagi, apa khabar hari ini?"), Map.entry("id", "Selamat pagi, apa kabar hari ini?"),
        Map.entry("tl", "Magandang umaga, kumusta ka ngayon?"), Map.entry("hi", "नमस्ते, आज मौसम अच्छा है।"),
        Map.entry("zh-Hant", "你好，今天天氣很好。"), Map.entry("pl", "Dzień dobry, jak się dzisiaj masz?"),
        Map.entry("cs", "Dobrý den, jak se dnes máte?"), Map.entry("nl", "Goedemorgen, hoe gaat het vandaag?"),
        Map.entry("km", "សួស្តី ថ្ងៃនេះអាកាសធាតុល្អ។"), Map.entry("my", "မင်္ဂလာပါ၊ ဒီနေ့ ရာသီဥတု ကောင်းပါတယ်။"),
        Map.entry("fa", "سلام، امروز هوا خوب است."), Map.entry("gu", "નમસ્તે, આજે હવામાન સારું છે."),
        Map.entry("ur", "السلام علیکم، آج موسم اچھا ہے۔"), Map.entry("te", "నమస్కారం, ఈ రోజు వాతావరణం బాగుంది."),
        Map.entry("mr", "नमस्कार, आज हवामान छान आहे."), Map.entry("he", "שלום, מזג האוויר היום טוב."),
        Map.entry("bn", "নমস্কার, আজ আবহাওয়া ভালো।"), Map.entry("ta", "வணக்கம், இன்று வானிலை நன்றாக உள்ளது."),
        Map.entry("uk", "Добрий день, як у вас справи?"), Map.entry("bo", "བཀྲ་ཤིས་བདེ་ལེགས།"),
        Map.entry("kk", "Сәлеметсіз бе, бүгін ауа райы жақсы."), Map.entry("mn", "Сайн байна уу, өнөөдөр цаг агаар сайхан байна."),
        Map.entry("ug", "ياخشىمۇسىز، بۈگۈن ھاۋا ياخشى."), Map.entry("yue", "你好呀，今日天氣好好。")
    );
    private Bundle args;

    @Override public void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        args = bundle == null ? Bundle.EMPTY : bundle;
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            Context target = getTargetContext();
            File zip = new File(target.getFilesDir(), "smoke-models.zip");
            if (zip.isFile()) {
                try (InputStream stream = new FileInputStream(zip)) {
                    new ModelPack(target.getFilesDir()).install(stream, progress -> {});
                }
                if (!zip.delete()) throw new IllegalStateException("Could not remove temporary test input");
                report.putString("modelImport", "PASS");
            } else {
                report.putString("modelImport", "using previously installed models");
            }
            checkImportPaths(target);
            if (Boolean.parseBoolean(args.getString("onlyExtras"))) {
                report.putString("extras", checkExtras(target));
                finish(-1, report);
                return;
            }

            try (TextRecognizer latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                 TextRecognizer chinese = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build())) {
                checkOcr(latin, "OFFLINE BEAN");
                checkOcr(chinese, "今天下雨");
            }
            report.putString("ocr", "PASS: Latin, Chinese");

            try (SpeechEngine speech = new SpeechEngine(target)) {
                byte[] fixture;
                try (InputStream stream = getContext().getAssets().open("en.wav")) {
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[16384];
                    for (int n; (n = stream.read(buffer)) != -1; ) bytes.write(buffer, 0, n);
                    fixture = bytes.toByteArray();
                }
                String transcript = speech.transcribe(samples(fixture));
                if (transcript.trim().isEmpty()) throw new AssertionError("SenseVoice returned no transcription");
                report.putString("asr", transcript);
            }
            report.putString("tts", checkTts(target));
            if (Boolean.parseBoolean(args.getString("extras"))) {
                report.putString("extras", checkExtras(target));
            }
            File hy = new File(target.getFilesDir(), "models/translation/hy-mt1.5-1.8b.gguf");
            if (hy.isFile()) {
                try (TranslationEngine engine = new TranslationEngine(target)) {
                    String english = engine.translate("你好，欢迎来到北京。", "zh", "en");
                    if (!english.toLowerCase(java.util.Locale.ROOT).contains("beijing")) {
                        throw new AssertionError("Unexpected Chinese-to-English translation: " + english);
                    }
                    String chinese = engine.translate("The train leaves at eight.", "en", "zh");
                    if (!chinese.contains("火车") && !chinese.contains("列车")) {
                        throw new AssertionError("Unexpected English-to-Chinese translation: " + chinese);
                    }
                    report.putString("translation", english + " / " + chinese);
                }
            } else {
                report.putString("translation", "SKIPPED: no official model weights");
            }
            finish(-1, report);
        } catch (Throwable failure) {
            report.putString("failure", android.util.Log.getStackTraceString(failure));
            finish(0, report);
        }
    }

    private String checkExtras(Context context) throws Exception {
        File models = new File(context.getFilesDir(), "models");
        File speechRoot = new File(context.getFilesDir(), SpeechEngine.MODELS_PATH);
        float[] english = readSamples("en");
        float[] chinese = readSamples("zh");
        List<String> passed = new ArrayList<>();
        try (SpeechEngine speech = new SpeechEngine(context)) {
            for (OfflineAsr backend : OfflineAsr.values()) {
                if (backend == OfflineAsr.SENSE_VOICE || !backend.installed(speechRoot)) continue;
                android.util.Log.i("LingLinkOfflineSmoke", "Decoding with " + backend);
                boolean chineseOnly = backend == OfflineAsr.PARAFORMER || backend == OfflineAsr.ZIPFORMER_CTC;
                String result = speech.transcribe(chineseOnly ? chinese : english, backend);
                if (result.trim().isEmpty()) throw new AssertionError("Empty ASR result: " + backend);
                android.util.Log.i("LingLinkOfflineSmoke", backend + ": " + result);
                passed.add(backend.name());
            }
            for (OfflineVoice.Backend backend : OfflineVoice.Backend.values()) {
                if (backend == OfflineVoice.Backend.DEFAULT) continue;
                for (String code : SAMPLES.keySet()) {
                    if (!OfflineVoice.installed(speechRoot, code, backend)) continue;
                    android.util.Log.i("LingLinkOfflineSmoke", "Synthesizing " + code + " with " + backend);
                    assertPcm(speech.synthesize(SAMPLES.get(code), code, backend), code + "/" + backend);
                    passed.add(backend.name() + "/" + code);
                }
            }
        }
        for (TranslationEngine.Backend backend : TranslationEngine.Backend.values()) {
            if (backend == TranslationEngine.DEFAULT_BACKEND || !backend.installed(models)) continue;
            android.util.Log.i("LingLinkOfflineSmoke", "Translating with " + backend);
            try (TranslationEngine engine = new TranslationEngine(context, backend)) {
                String result = engine.translate("你好，欢迎来到北京。", "zh", "en");
                if (!result.toLowerCase(java.util.Locale.ROOT).contains("beijing")) {
                    throw new AssertionError("Unexpected translation from " + backend + ": " + result);
                }
                String chineseResult = engine.translate("The train leaves at eight.", "en", "zh");
                if (!chineseResult.contains("火车") && !chineseResult.contains("列车")) {
                    throw new AssertionError("Unexpected translation from " + backend + ": " + chineseResult);
                }
            }
            passed.add(backend.name());
        }
        if (PaddleOcr.installed(models)) {
            try (PaddleOcr ocr = new PaddleOcr(models)) {
                for (String expected : List.of("OFFLINE BEAN", "今天下雨")) {
                    Bitmap bitmap = textImage(expected);
                    try {
                        String result = ocr.recognize(bitmap);
                        if (!result.replaceAll("\\s+", "").equalsIgnoreCase(expected.replace(" ", ""))) {
                            throw new AssertionError("Unexpected PaddleOCR text: " + result);
                        }
                    } finally {
                        bitmap.recycle();
                    }
                }
                passed.add("PaddleOCR");
            }
        }
        if (VoiceActivity.installed(speechRoot)) {
            List<float[]> segments = new ArrayList<>();
            try (VoiceActivity vad = new VoiceActivity(speechRoot)) {
                for (int i = 0; i < english.length; i += 1733) {
                    vad.accept(java.util.Arrays.copyOfRange(english, i, Math.min(i + 1733, english.length)), segments::add);
                }
                vad.accept(new float[16000], segments::add);
                vad.finish(segments::add);
            }
            if (segments.isEmpty()) throw new AssertionError("Silero did not segment the English WAV");
            passed.add("Silero");
        }
        int expected = Integer.parseInt(args.getString("expectedExtraChecks", "0"));
        if (passed.size() < expected) throw new AssertionError("Expected at least " + expected + " checks: " + passed);
        return "PASS " + passed.size() + ": " + String.join(", ", passed);
    }

    private float[] readSamples(String language) throws IOException {
        try (InputStream stream = getContext().getAssets().open(language + ".wav");
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            for (int n; (n = stream.read(buffer)) != -1;) bytes.write(buffer, 0, n);
            return samples(bytes.toByteArray());
        }
    }

    private void checkImportPaths(Context context) throws Exception {
        ModelPack importer = new ModelPack(context.getCacheDir());
        for (String path : new String[] {"speech/tts/../model", "speech/voice/!v/Mr serious"}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
                zip.putNextEntry(new ZipEntry("manifest.json"));
                String manifest = "{\"version\":2,\"files\":[{\"path\":\"" + path
                    + "\",\"size\":1,\"sha256\":\"" + "0".repeat(64) + "\"}]}";
                zip.write(manifest.getBytes(StandardCharsets.UTF_8));
            }
            try {
                importer.install(new ByteArrayInputStream(bytes.toByteArray()), progress -> {});
                throw new AssertionError("Unexpectedly accepted path: " + path);
            } catch (IOException expected) {
                if (!expected.getMessage().contains("清单条目无效")) throw expected;
            }
        }
    }

    private String checkTts(Context context) throws Exception {
        if (!SAMPLES.keySet().equals(TranslationEngine.supportedLanguages())) {
            throw new AssertionError("TTS smoke samples differ from the language menu");
        }
        File models = new File(context.getFilesDir(), SpeechEngine.MODELS_PATH);
        List<String> passed = new ArrayList<>();
        try (SpeechEngine speech = new SpeechEngine(context)) {
            for (String code : TranslationEngine.supportedLanguages()) {
                if (!OfflineVoice.installed(models, code)) continue;
                android.util.Log.i("LingLinkOfflineSmoke", "Synthesizing " + code);
                assertPcm(speech.synthesize(SAMPLES.get(code), code), code);
                passed.add(code);
            }
        }
        int expected = Integer.parseInt(args.getString("expectedVoices", "3"));
        if (passed.size() != expected) {
            throw new AssertionError("Expected " + expected + " voices, verified " + passed);
        }
        return "PASS " + passed.size() + ": " + String.join(", ", passed);
    }

    private static void assertPcm(GeneratedAudio audio, String label) {
        float[] pcm = audio.getSamples();
        float peak = 0;
        for (float sample : pcm) {
            if (!Float.isFinite(sample)) throw new AssertionError("Invalid PCM for " + label);
            peak = Math.max(peak, Math.abs(sample));
        }
        if (audio.getSampleRate() < 8000 || pcm.length < audio.getSampleRate() / 10 || peak < 0.003f) {
            throw new AssertionError("Silence or invalid audio for " + label + ": " + pcm.length);
        }
    }

    private Bitmap textImage(String text) {
        Bitmap bitmap = Bitmap.createBitmap(1024, 240, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setColor(Color.BLACK);
        paint.setTextSize(84);
        canvas.drawText(text, 48, 147, paint);
        return bitmap;
    }

    private void checkOcr(TextRecognizer recognizer, String expected) throws Exception {
        Bitmap bitmap = textImage(expected);
        try {
            String actual = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)),
                40, TimeUnit.SECONDS).getText();
            if (!actual.replaceAll("\\s+", "").contains(expected.replace(" ", ""))) {
                throw new AssertionError("OCR expected " + expected + ", got " + actual);
            }
        } finally {
            bitmap.recycle();
        }
    }

    private float[] samples(byte[] wave) {
        ByteBuffer data = ByteBuffer.wrap(wave).order(ByteOrder.LITTLE_ENDIAN);
        data.position(12);
        boolean correctFormat = false;
        while (data.remaining() >= 8) {
            byte[] four = new byte[4];
            data.get(four);
            String chunk = new String(four, StandardCharsets.US_ASCII);
            int size = data.getInt();
            if (size < 0 || size > data.remaining()) break;
            int next = data.position() + size + (size & 1);
            if (chunk.equals("fmt ") && size >= 16) {
                int format = data.getShort(), channels = data.getShort(), rate = data.getInt();
                data.getInt();
                data.getShort();
                correctFormat = format == 1 && channels == 1 && rate == 16000 && data.getShort() == 16;
            } else if (chunk.equals("data") && correctFormat) {
                float[] pcm = new float[size / 2];
                for (int i = 0; i < pcm.length; i++) pcm[i] = data.getShort() / 32768f;
                return pcm;
            }
            if (next > data.limit()) break;
            data.position(next);
        }
        throw new IllegalArgumentException("Expected 16 kHz 16-bit mono fixture");
    }
}
