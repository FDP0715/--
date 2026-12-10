package com.linglink.offline;

import android.graphics.Bitmap;
import android.os.Build;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Optional CPU OCR for the official PP-OCRv6 small and PP-LCNet document-angle exports. */
final class PaddleOcr implements AutoCloseable {
    private static final String[] STAGES = {"det", "rec", "doc-ori"};
    private static final int SOURCE_EDGE_LIMIT = 4096;
    private static final int DET_EDGE_LIMIT = 960;
    private static final int ORI_SHORT_SIDE = 256;
    private static final int ORI_CROP = 224;
    private static final int REC_HEIGHT = 48;
    private static final int REC_BASE_WIDTH = 320;
    private static final int REC_MAX_WIDTH = 3200;
    private static final float[] MEAN = {0.485f, 0.456f, 0.406f};
    private static final float[] STD = {0.229f, 0.224f, 0.225f};

    private final String[] vocabulary;
    private final OrtEnvironment environment;
    private final Stage[] stages = new Stage[STAGES.length];
    private boolean closed;

    static boolean installed(File modelRoot) {
        if (modelRoot == null) return false;
        for (String stage : STAGES) {
            for (String name : new String[]{"inference.onnx", "inference.yml"}) {
                File file = modelFile(modelRoot, stage, name);
                if (!file.isFile() || !file.canRead() || file.length() == 0) return false;
            }
        }
        return true;
    }

    PaddleOcr(File modelRoot) throws IOException, OrtException {
        if (!installed(modelRoot)) throw new IOException("Incomplete Paddle OCR model pack");
        vocabulary = readVocabulary(modelFile(modelRoot, "rec", "inference.yml"));
        environment = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            options.setInterOpNumThreads(1);
            // Dynamic detector and recognizer inputs can have very different footprints.
            options.setMemoryPatternOptimization(false);
            for (int i = 0; i < STAGES.length; i++) {
                OrtSession session = environment.createSession(
                        modelFile(modelRoot, STAGES[i], "inference.onnx").getAbsolutePath(), options);
                stages[i] = new Stage(session);
                if (session.getNumInputs() != 1 || session.getNumOutputs() != 1) {
                    throw new IOException("Unexpected Paddle OCR input/output count for " + STAGES[i]);
                }
                stages[i].input = session.getInputNames().iterator().next();
            }
        } catch (IOException | OrtException | RuntimeException | LinkageError failure) {
            try {
                close();
            } catch (OrtException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    synchronized String recognize(Bitmap bitmap) throws IOException, OrtException {
        ensureOpen();
        if (bitmap == null || bitmap.isRecycled()) throw new IllegalArgumentException("Invalid bitmap");
        Bitmap software = bitmap;
        Bitmap scaled = bitmap;
        try {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            if (Build.VERSION.SDK_INT >= 26 && bitmap.getConfig() == Bitmap.Config.HARDWARE) {
                software = bitmap.copy(Bitmap.Config.ARGB_8888, false);
                if (software == null) throw new IOException("Could not read the bitmap");
                scaled = software;
            }
            int longSide = Math.max(width, height);
            if (longSide > SOURCE_EDGE_LIMIT) {
                double scale = (double) SOURCE_EDGE_LIMIT / longSide;
                width = Math.max(1, (int) Math.round(width * scale));
                height = Math.max(1, (int) Math.round(height * scale));
                scaled = Bitmap.createScaledBitmap(software, width, height, true);
            }
            int[] pixels = new int[width * height];
            scaled.getPixels(pixels, 0, width, 0, 0, width, height);
            return recognizePixels(pixels, width, height);
        } finally {
            if (scaled != bitmap && scaled != software) scaled.recycle();
            if (software != bitmap && software != null) software.recycle();
        }
    }

    // Kept independent of android.graphics so the full model pipeline can also be exercised on host.
    synchronized String recognizePixels(int[] argb, int width, int height) throws IOException, OrtException {
        ensureOpen();
        if (width <= 0 || height <= 0 || (long) width * height != argb.length) {
            throw new IllegalArgumentException("Invalid pixel dimensions");
        }
        Image src = new Image(argb, width, height, documentAngle(new Image(argb, width, height, 0)));
        double scale = Math.min(1.0, (double) DET_EDGE_LIMIT / Math.max(src.width, src.height));
        int detWidth = roundTo32(src.width * scale);
        int detHeight = roundTo32(src.height * scale);
        FloatBuffer input = preprocess(src, detWidth, detWidth, detHeight, false, false,
                -0.5, -0.5, (double) src.width / detWidth, 0, 0, (double) src.height / detHeight);
        List<PaddleTextBoxes.Box> boxes = execute(stages[0], input, detWidth, detHeight, (scores, shape) -> {
            if (shape.length != 4 || shape[0] != 1 || shape[1] != 1
                    || shape[2] <= 0 || shape[2] > DET_EDGE_LIMIT
                    || shape[3] <= 0 || shape[3] > DET_EDGE_LIMIT) {
                throw new IOException("Unexpected Paddle detector output shape");
            }
            return PaddleTextBoxes.detect(scores, (int) shape[3], (int) shape[2], src.width, src.height);
        });
        StringBuilder text = new StringBuilder();
        for (PaddleTextBoxes.Box box : boxes) {
            String line = recognizeLine(src, box).trim();
            if (line.isEmpty()) continue;
            if (text.length() > 0) text.append('\n');
            text.append(line);
        }
        return text.toString();
    }

    private int documentAngle(Image src) throws IOException, OrtException {
        double ratio = (double) ORI_SHORT_SIDE / Math.min(src.width, src.height);
        // Compute the crop in source coordinates; no large resized intermediate is needed.
        double resizedW = Math.round(ratio * src.width);
        double resizedH = Math.round(ratio * src.height);
        double stepX = src.width / resizedW;
        double stepY = src.height / resizedH;
        FloatBuffer input = preprocess(src, ORI_CROP, ORI_CROP, ORI_CROP, true, false,
                Math.floor((resizedW - ORI_CROP) / 2) * stepX - 0.5,
                Math.floor((resizedH - ORI_CROP) / 2) * stepY - 0.5, stepX, 0, 0, stepY);
        return execute(stages[2], input, ORI_CROP, ORI_CROP, (scores, shape) -> {
            if (shape.length != 2 || shape[0] != 1 || shape[1] != 4) {
                throw new IOException("Unexpected Paddle document orientation output shape");
            }
            // Labels are corrective counterclockwise rotations: 0, 90, 180, 270.
            return argmax(scores, 0, 4);
        });
    }

    private String recognizeLine(Image src, PaddleTextBoxes.Box box) throws IOException, OrtException {
        double lineWidth = box.width();
        double lineHeight = box.height();
        double x = box.x[0], y = box.y[0];
        double ux = box.x[1] - x, uy = box.y[1] - y;
        double vx = box.x[3] - x, vy = box.y[3] - y;
        // Paddle's rotated crop turns tall strips 90° counterclockwise before recognition.
        if (lineHeight / lineWidth >= 1.5) {
            x += ux;
            y += uy;
            double oldUx = ux, oldUy = uy;
            ux = vx;
            uy = vy;
            vx = -oldUx;
            vy = -oldUy;
            double swap = lineWidth;
            lineWidth = lineHeight;
            lineHeight = swap;
        }
        int contentWidth = Math.min(REC_MAX_WIDTH,
                Math.max(1, (int) Math.ceil(REC_HEIGHT * lineWidth / lineHeight)));
        int inputWidth = Math.max(REC_BASE_WIDTH, contentWidth);
        FloatBuffer input = preprocess(src, contentWidth, inputWidth, REC_HEIGHT, false, true,
                x, y, ux / contentWidth, uy / contentWidth, vx / REC_HEIGHT, vy / REC_HEIGHT);
        return execute(stages[1], input, inputWidth, REC_HEIGHT, (scores, shape) -> {
            if (shape.length != 3 || shape[0] != 1 || shape[1] < 1
                    || shape[2] != vocabulary.length || shape[1] * shape[2] != scores.remaining()) {
                throw new IOException("Paddle recognition output does not match the official CTC dictionary");
            }
            StringBuilder line = new StringBuilder();
            int previous = 0;
            for (int t = 0; t < (int) shape[1]; t++) {
                int next = argmax(scores, t * vocabulary.length, vocabulary.length);
                if (next != 0 && next != previous) line.append(vocabulary[next]);
                previous = next;
            }
            return line.toString();
        });
    }

    private interface Decode<T> {
        T read(FloatBuffer scores, long[] shape) throws IOException;
    }

    private <T> T execute(Stage stage, FloatBuffer input, int width, int height, Decode<T> decode)
            throws OrtException, IOException {
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, input,
                    new long[]{1, 3, height, width});
             OrtSession.Result result = stage.session.run(Collections.singletonMap(stage.input, tensor))) {
            if (!(result.get(0) instanceof OnnxTensor)) throw new IOException("Expected a Paddle OCR tensor");
            OnnxTensor output = (OnnxTensor) result.get(0);
            FloatBuffer scores = output.getFloatBuffer();
            if (scores == null) throw new IOException("Expected float32 Paddle OCR scores");
            TensorInfo info = output.getInfo();
            return decode.read(scores, info.getShape());
        }
    }

    private static FloatBuffer preprocess(Image src, int contentWidth, int width, int height,
            boolean rgb, boolean recognition, double originX, double originY, double ux, double uy,
            double vx, double vy) {
        int plane = width * height;
        FloatBuffer input = ByteBuffer.allocateDirect(3 * plane * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < contentWidth; x++) {
                double px = originX + (x + 0.5) * ux + (y + 0.5) * vx;
                double py = originY + (x + 0.5) * uy + (y + 0.5) * vy;
                int pixel = src.sample(px, py);
                int offset = y * width + x;
                for (int c = 0; c < 3; c++) {
                    int shift = (rgb ? 2 - c : c) * 8;
                    float val = ((pixel >> shift) & 255) / 255.0f;
                    input.put(c * plane + offset,
                            recognition ? (val - 0.5f) * 2 : (val - MEAN[c]) / STD[c]);
                }
            }
        }
        // Newly allocated direct buffers are zeroed, including recognizer right padding.
        return input;
    }

    private static int argmax(FloatBuffer scores, int start, int count) {
        int best = 0;
        float max = scores.get(start);
        for (int i = 1; i < count; i++) {
            float value = scores.get(start + i);
            if (value > max) {
                max = value;
                best = i;
            }
        }
        return best;
    }

    private static int roundTo32(double n) {
        return Math.max(32, (int) Math.round(n / 32) * 32);
    }

    private static File modelFile(File root, String stage, String name) {
        return new File(root, "ocr/paddle/" + stage + "/" + name);
    }

    private static String[] readVocabulary(File yaml) throws IOException {
        // Read the official block sequence of single Unicode characters, not arbitrary YAML.
        // Preserve the ideographic space and apostrophe; neither may be trimmed or discarded.
        List<String> vocab = new ArrayList<>();
        vocab.add(""); // CTC blank
        boolean found = false;
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                new FileInputStream(yaml), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) {
                if (!found) {
                    found = line.equals("  character_dict:");
                    continue;
                }
                if (!line.startsWith("  - ")) break;
                String symbol = line.substring(4);
                if (symbol.length() >= 2 && symbol.charAt(0) == '\''
                        && symbol.charAt(symbol.length() - 1) == '\'') {
                    symbol = symbol.substring(1, symbol.length() - 1).replace("''", "'");
                }
                if (symbol.codePointCount(0, symbol.length()) != 1) {
                    throw new IOException("Invalid character in Paddle OCR dictionary");
                }
                vocab.add(symbol);
            }
        }
        if (!found || vocab.size() <= 1) throw new IOException("Missing Paddle OCR character dictionary");
        vocab.add(" "); // Paddle's CTCLabelDecode defaults use_space_char to true.
        return vocab.toArray(new String[0]);
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Paddle OCR is closed");
    }

    @Override public synchronized void close() throws OrtException {
        if (closed) return;
        closed = true;
        OrtException failure = null;
        for (int i = stages.length - 1; i >= 0; i--) {
            if (stages[i] == null) continue;
            try {
                stages[i].session.close();
            } catch (OrtException error) {
                if (failure == null) failure = error;
                else failure.addSuppressed(error);
            }
        }
        if (failure != null) throw failure;
    }

    private static final class Stage {
        final OrtSession session;
        String input;

        Stage(OrtSession session) {
            this.session = session;
        }
    }

    /** A zero-copy rotated image view with bilinear reads and white-composited transparency. */
    private static final class Image {
        final int[] argb;
        final int rawWidth, rawHeight, width, height, angle;

        Image(int[] argb, int width, int height, int angle) {
            this.argb = argb;
            rawWidth = width;
            rawHeight = height;
            this.angle = angle;
            this.width = (angle & 1) == 0 ? width : height;
            this.height = (angle & 1) == 0 ? height : width;
        }

        int sample(double x, double y) {
            x = Math.max(0, Math.min(width - 1, x));
            y = Math.max(0, Math.min(height - 1, y));
            int x0 = (int) x, y0 = (int) y;
            int x1 = Math.min(width - 1, x0 + 1), y1 = Math.min(height - 1, y0 + 1);
            double dx = x - x0, dy = y - y0;
            int a = at(x0, y0), b = at(x1, y0), c = at(x0, y1), d = at(x1, y1);
            int out = 0;
            for (int shift = 0; shift <= 16; shift += 8) {
                double top = channel(a, shift) * (1 - dx) + channel(b, shift) * dx;
                double bottom = channel(c, shift) * (1 - dx) + channel(d, shift) * dx;
                out |= (int) Math.round(top * (1 - dy) + bottom * dy) << shift;
            }
            return out;
        }

        private int at(int x, int y) {
            switch (angle) {
                case 1: return argb[x * rawWidth + rawWidth - 1 - y];
                case 2: return argb[(rawHeight - 1 - y) * rawWidth + rawWidth - 1 - x];
                case 3: return argb[(rawHeight - 1 - x) * rawWidth + y];
                default: return argb[y * rawWidth + x];
            }
        }

        private static int channel(int argb, int shift) {
            int alpha = argb >>> 24;
            int color = (argb >>> shift) & 255;
            if (alpha == 255) return color;
            return (color * alpha + 255 * (255 - alpha) + 127) / 255;
        }
    }
}
