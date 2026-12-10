package com.offlinebean.android;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String TAG = "OfflineBean";
    private static final int PAPER = Color.rgb(246, 248, 243);
    private static final int INK = Color.rgb(24, 43, 35);
    private static final int MUTED = Color.rgb(71, 96, 83);
    private static final int GREEN = Color.rgb(27, 105, 75);
    private static final int PALE = Color.rgb(225, 238, 229);
    private static final int MIC_PERMISSION = 10, IMAGE = 20, PACK = 21;
    private static final String[] LANGUAGE_CODES = TranslationEngine.supportedLanguages().toArray(new String[0]);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private EditText input;
    private TextView output, status, modelsStatus;
    private Spinner source, target;
    private Button record, translate, speak, ocr, install, swap;
    private volatile MicCapture capture;
    private boolean busy, destroyed;
    private ModelPack modelPack;
    // The worker owns inference and disposal. The UI can request TTS cancellation.
    private volatile SpeechEngine speech;
    private TranslationEngine translation;
    private boolean speaking;
    private volatile boolean stopSpeaking;
    private String outputLanguage;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        modelPack = new ModelPack(getFilesDir());
        setContentView(content());
        if (saved != null) {
            input.setText(saved.getString("input", ""));
            output.setText(saved.getString("output", ""));
            outputLanguage = saved.getString("outputLanguage");
            source.setSelection(saved.getInt("source", 0));
            target.setSelection(saved.getInt("target", 1));
        }
        run("正在检查模型…", () -> {
            modelPack.recover();
            onUi(this::refreshModels);
            return "就绪";
        });
    }

    private View content() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(PAPER);
        LinearLayout page = column();
        page.setPadding(dp(20), dp(18), dp(20), dp(24));
        scroll.addView(page);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                page.setPadding(edges.left + dp(20), edges.top + dp(18),
                    edges.right + dp(20), Math.max(edges.bottom, keyboard.bottom) + dp(24));
            } else {
                page.setPadding(dp(20), insets.getSystemWindowInsetTop() + dp(18), dp(20),
                    insets.getSystemWindowInsetBottom() + dp(24));
            }
            return insets;
        });

        TextView eyebrow = text("●  本机处理 · 无需账号", 13, GREEN, true);
        page.addView(eyebrow);
        page.addView(text("离线豆角", 35, INK, true));
        page.addView(text("录音转写、文字翻译与图片识字", 16, MUTED, false));

        LinearLayout editor = card(page);
        editor.addView(text("输入", 18, INK, true));
        LinearLayout languages = row();
        source = language("源语言", 0);
        target = language("目标语言", 1);
        swap = button("⇄", false, v -> swapLanguages());
        swap.setContentDescription("交换源语言与目标语言");
        languages.addView(source, new LinearLayout.LayoutParams(0, dp(48), 1));
        languages.addView(swap, new LinearLayout.LayoutParams(dp(54), dp(48)));
        languages.addView(target, new LinearLayout.LayoutParams(0, dp(48), 1));
        editor.addView(languages);
        input = new EditText(this);
        input.setHint("输入文字，或从录音和图片获取");
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(17);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinHeight(dp(112));
        input.setMaxLines(8);
        input.setBackground(round(PAPER, 12));
        input.setPadding(dp(12), dp(12), dp(12), dp(12));
        editor.addView(input);
        LinearLayout tools = row();
        record = button("录音转写", false, v -> recordClicked());
        ocr = button("图片识字", false, v -> pick(IMAGE, "image/*"));
        tools.addView(record, weight());
        tools.addView(ocr, weight());
        editor.addView(tools);
        translate = button("开始翻译", true, v -> translateClicked());
        editor.addView(translate);

        LinearLayout result = card(page);
        result.addView(text("译文", 18, INK, true));
        output = text("", 18, INK, false);
        output.setMinHeight(dp(72));
        output.setHint("译文会显示在这里");
        output.setHintTextColor(MUTED);
        output.setTextIsSelectable(true);
        output.setPadding(0, dp(9), 0, dp(9));
        result.addView(output);
        LinearLayout actions = row();
        speak = button("朗读", false, v -> speakClicked());
        actions.addView(speak, weight());
        actions.addView(button("复制译文", false, v -> copyTranslation()), weight());
        result.addView(actions);

        LinearLayout models = card(page);
        models.addView(text("离线模型", 18, INK, true));
        modelsStatus = text("", 14, MUTED, false);
        models.addView(modelsStatus);
        install = button("导入模型包 ZIP", false, v -> pick(PACK, "*/*"));
        models.addView(install);
        status = text("", 14, GREEN, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(status);
        scroll.setFocusableInTouchMode(true);
        scroll.requestFocus();
        return scroll;
    }

    private void refreshModels() {
        File models = new File(getFilesDir(), "models");
        File speechRoot = new File(getFilesDir(), SpeechEngine.MODELS_PATH);
        int voices = 0;
        for (String code : LANGUAGE_CODES) {
            if (OfflineVoice.installed(speechRoot, code)) voices++;
        }
        modelsStatus.setText("语音包：" + (new File(models, "speech").isDirectory() ? "已导入" : "未导入")
            + "　翻译包：" + (new File(models, "translation").isDirectory() ? "已导入" : "未导入")
            + "\n离线朗读：" + voices + " / " + LANGUAGE_CODES.length + " 种语言"
            + "\n图片识字支持中、日、韩、天城文和拉丁字母，模型已随应用安装。");
    }

    private void pick(int request, String mime) {
        if (busy) return;
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType(mime);
        startActivityForResult(pick, request);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == PACK) {
            run("正在导入并校验模型包…", () -> {
                closeEngines();
                try (InputStream stream = getContentResolver().openInputStream(uri)) {
                    if (stream == null) throw new IOException("无法打开所选模型包");
                    modelPack.install(stream, percent -> onUi(() -> status.setText("正在导入模型：" + percent + "%")));
                } finally {
                    onUi(this::refreshModels);
                }
                return "模型导入完成";
            });
        } else if (request == IMAGE) {
            String language = selected(source);
            run("正在识别图片…", () -> {
                InputImage image;
                if (Build.VERSION.SDK_INT >= 28) {
                    image = InputImage.fromBitmap(ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(getContentResolver(), uri), (decoder, info, ignored) -> {
                            int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            if (max > 2560) decoder.setTargetSampleSize((max + 2559) / 2560);
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        }), 0);
                } else {
                    image = InputImage.fromFilePath(this, uri);
                }
                TextRecognizer recognizer = switch (language) {
                    case "zh", "zh-Hant", "yue" -> TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                    case "ja" -> TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());
                    case "ko" -> TextRecognition.getClient(new KoreanTextRecognizerOptions.Builder().build());
                    case "hi", "mr" -> TextRecognition.getClient(new DevanagariTextRecognizerOptions.Builder().build());
                    default -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                };
                try {
                    String text = Tasks.await(recognizer.process(image)).getText().trim();
                    if (text.isEmpty()) return "在图片里没有找到文字";
                    onUi(() -> input.setText(text));
                    return "图片识别完成";
                } finally {
                    recognizer.close();
                }
            });
        }
    }

    private void recordClicked() {
        if (capture != null) {
            capture.stopped = true;
            record.setEnabled(false);
            return;
        }
        if (busy || !requireModels("speech")) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
            return;
        }
        startRecording();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code != MIC_PERMISSION) return;
        if (grants.length != 0 && grants[0] == PackageManager.PERMISSION_GRANTED) startRecording();
        else status.setText("需要麦克风权限才能录音转写");
    }

    private void startRecording() {
        if (busy || destroyed) return;
        MicCapture current = new MicCapture();
        capture = current;
        run("正在启动麦克风…", () -> {
            float[] samples;
            try {
                samples = current.read(() -> onUi(() -> status.setText("录音中，点击停止开始转写（最长 60 秒）")));
            } finally {
                capture = null;
                onUi(this::updateButtons);
            }
            onUi(() -> status.setText("正在本机转写…"));
            String text = speech().transcribe(samples);
            if (text == null || text.trim().isEmpty()) return "没有识别到语音";
            onUi(() -> input.setText(text.trim()));
            return "转写完成";
        });
    }

    private void translateClicked() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) {
            status.setText("请先输入要翻译的文字");
            return;
        }
        if (text.codePointCount(0, text.length()) > 1200) {
            status.setText("请把长文本分段，每次最多 1,200 字符");
            return;
        }
        String from = selected(source), to = selected(target);
        if (from.equals(to)) {
            output.setText(text);
            outputLanguage = to;
            status.setText("源语言和目标语言相同");
            return;
        }
        if (!requireModels("translation")) return;
        run("正在本机翻译，首次加载可能需要一些时间…", () -> {
            if (translation == null) translation = new TranslationEngine(getApplicationContext());
            String result = translation.translate(text, from, to);
            if (result == null || result.trim().isEmpty()) throw new IOException("模型没有返回译文");
            onUi(() -> {
                output.setText(result.trim());
                outputLanguage = to;
            });
            return "翻译完成";
        });
    }

    private void speakClicked() {
        if (speaking) {
            stopSpeaking = true;
            SpeechEngine engine = speech;
            if (engine != null) engine.stop();
            speak.setEnabled(false);
            return;
        }
        String translated = output.getText().toString().trim();
        String text = translated.isEmpty() ? input.getText().toString().trim() : translated;
        if (text.isEmpty()) {
            status.setText("请先输入或识别要朗读的文字");
            return;
        }
        String language = translated.isEmpty() ? selected(source)
                : outputLanguage == null ? selected(target) : outputLanguage;
        File speechRoot = new File(getFilesDir(), SpeechEngine.MODELS_PATH);
        if (!OfflineVoice.installed(speechRoot, language)) {
            status.setText("未导入" + languageName(language) + "朗读模型，请导入对应的模型包 ZIP");
            return;
        }
        stopSpeaking = false;
        speaking = true;
        run("正在本机朗读…", () -> {
            SpeechEngine engine = speech();
            if (!stopSpeaking) engine.speak(text, language);
            return stopSpeaking ? "朗读已停止" : "朗读完成";
        });
    }

    private void swapLanguages() {
        int first = source.getSelectedItemPosition();
        source.setSelection(target.getSelectedItemPosition());
        target.setSelection(first);
        String result = output.getText().toString();
        if (!result.isEmpty()) {
            output.setText(input.getText());
            outputLanguage = LANGUAGE_CODES[first];
            input.setText(result);
        }
    }

    private void copyTranslation() {
        String text = output.getText().toString();
        if (text.isEmpty()) return;
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("译文", text));
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
    }

    private SpeechEngine speech() throws Exception {
        if (speech == null) speech = new SpeechEngine(getApplicationContext());
        return speech;
    }

    private void closeEngines() {
        try {
            if (speech != null) speech.close();
        } finally {
            speech = null;
            try {
                if (translation != null) translation.close();
            } finally {
                translation = null;
            }
        }
    }

    private boolean requireModels(String group) {
        if (new File(getFilesDir(), "models/" + group).isDirectory()) return true;
        status.setText("请先从下方导入离线模型包");
        return false;
    }

    private interface Job {
        String execute() throws Exception;
    }

    private void run(String message, Job job) {
        if (busy || destroyed) return;
        busy = true;
        status.setText(message);
        updateButtons();
        worker.execute(() -> {
            String result;
            try {
                result = job.execute();
            } catch (Exception | LinkageError failure) {
                Log.e(TAG, "Offline operation failed", failure);
                Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                result = "未完成：" + (cause.getLocalizedMessage() == null ? cause.getClass().getSimpleName()
                    : cause.getLocalizedMessage());
            }
            String done = result;
            onUi(() -> {
                busy = false;
                speaking = false;
                status.setText(done);
                updateButtons();
            });
        });
    }

    private void onUi(Runnable action) {
        runOnUiThread(() -> { if (!destroyed) action.run(); });
    }

    private void updateButtons() {
        boolean recording = capture != null;
        record.setText(recording ? "停止并转写" : "录音转写");
        record.setEnabled(!busy || recording);
        speak.setText(speaking ? "停止朗读" : "朗读");
        speak.setEnabled(!busy || speaking);
        for (View v : new View[]{translate, ocr, install, swap, source, target, input}) v.setEnabled(!busy);
    }

    @Override protected void onStop() {
        MicCapture current = capture;
        if (current != null) current.stopped = true;
        stopSpeaking = true;
        SpeechEngine engine = speech;
        if (engine != null) engine.stop();
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle saved) {
        super.onSaveInstanceState(saved);
        saved.putString("input", input.getText().toString());
        saved.putString("output", output.getText().toString());
        saved.putString("outputLanguage", outputLanguage);
        saved.putInt("source", source.getSelectedItemPosition());
        saved.putInt("target", target.getSelectedItemPosition());
    }

    @Override protected void onDestroy() {
        destroyed = true;
        worker.execute(this::closeEngines);
        worker.shutdown();
        super.onDestroy();
    }

    private Spinner language(String description, int index) {
        Spinner spinner = new Spinner(this);
        String[] languageNames = new String[LANGUAGE_CODES.length];
        for (int i = 0; i < languageNames.length; i++) {
            languageNames[i] = languageName(LANGUAGE_CODES[i]);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, languageNames);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(index);
        spinner.setContentDescription(description);
        return spinner;
    }

    private static String languageName(String code) {
        return switch (code) {
            case "zh" -> "简体中文";
            case "zh-Hant" -> "繁体中文";
            case "yue" -> "粤语";
            default -> Locale.forLanguageTag(code).getDisplayLanguage(Locale.SIMPLIFIED_CHINESE);
        };
    }

    private String selected(Spinner spinner) {
        return LANGUAGE_CODES[spinner.getSelectedItemPosition()];
    }

    private LinearLayout card(LinearLayout page) {
        LinearLayout card = column();
        card.setBackground(round(Color.WHITE, 20));
        card.setPadding(dp(15), dp(15), dp(15), dp(15));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(15);
        params.bottomMargin = dp(3);
        page.addView(card, params);
        return card;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private Button button(String label, boolean primary, View.OnClickListener action) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextColor(primary ? Color.WHITE : INK);
        btn.setBackgroundTintList(ColorStateList.valueOf(primary ? GREEN : PALE));
        btn.setMinHeight(dp(48));
        btn.setMinimumHeight(dp(48));
        btn.setOnClickListener(action);
        return btn;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(3));
        return params;
    }

    private GradientDrawable round(int fill, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
