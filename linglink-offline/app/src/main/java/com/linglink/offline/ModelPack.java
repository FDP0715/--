package com.linglink.offline;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class ModelPack {
    private static final long GIB = 1024L * 1024 * 1024;
    private static final int MAX_INDEX_BYTES = 256 * 1024;
    private final File root;
    private final File stage;
    private final File backup;

    interface Progress {
        void onProgress(int percent);
    }

    private static final class Entry {
        final long size;
        final String digest;
        Entry(long size, String digest) {
            this.size = size;
            this.digest = digest;
        }
    }

    ModelPack(File filesDir) {
        root = new File(filesDir, "models");
        stage = new File(filesDir, "models.staged");
        backup = new File(filesDir, "models.backup");
    }

    void recover() throws IOException {
        if (backup.exists()) {
            if (root.exists()) delete(backup);
            else if (!backup.renameTo(root)) throw new IOException("无法恢复上一次安装的模型包");
        }
        delete(stage);
    }

    void install(InputStream input, Progress progress) throws Exception {
        recover();
        try (ZipInputStream zip = new ZipInputStream(input)) {
            ZipEntry first = zip.getNextEntry();
            if (first == null || !first.getName().equals("manifest.json") || first.isDirectory()) {
                throw new IOException("这不是linglink-offline 模型包，缺少 manifest.json");
            }
            byte[] buffer = new byte[128 * 1024];
            ByteArrayOutputStream index = new ByteArrayOutputStream();
            int n;
            while ((n = zip.read(buffer)) != -1) {
                if (index.size() + n > MAX_INDEX_BYTES) throw new IOException("模型清单过大");
                index.write(buffer, 0, n);
            }
            JSONObject manifest = new JSONObject(new String(index.toByteArray(), StandardCharsets.UTF_8));
            int version = manifest.getInt("version");
            if (version != 1 && version != 2) throw new IOException("不支持此模型包版本");
            long maxBytes = version == 1 ? 4 * GIB : 8 * GIB;
            JSONArray files = manifest.getJSONArray("files");
            if (files.length() == 0 || files.length() > 1024) throw new IOException("模型文件数量无效");
            Map<String, Entry> remaining = new LinkedHashMap<>();
            long total = 0;
            for (int i = 0; i < files.length(); i++) {
                JSONObject file = files.getJSONObject(i);
                String path = file.getString("path");
                long size = file.getLong("size");
                String digest = file.getString("sha256");
                if (!validPath(path, version) || size < 0 || size > maxBytes - total
                    || !digest.matches("[a-f0-9]{64}") || remaining.containsKey(path)) {
                    throw new IOException("模型清单条目无效：" + path);
                }
                total += size;
                remaining.put(path, new Entry(size, digest));
            }
            if (total == 0 || stage.getParentFile().getUsableSpace() < total + 32L * 1024 * 1024) {
                throw new IOException("剩余存储空间不足，无法导入模型");
            }
            if (!stage.mkdir()) throw new IOException("无法创建临时模型目录");
            long done = 0;
            int lastPercent = -1;
            for (ZipEntry file; (file = zip.getNextEntry()) != null; ) {
                String path = file.getName();
                Entry entry = remaining.remove(path);
                if (entry == null || file.isDirectory()) throw new IOException("意外的模型文件：" + path);
                File dest = new File(stage, path);
                File parent = dest.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("无法建立模型子目录");
                MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
                long written = 0;
                try (FileOutputStream stream = new FileOutputStream(dest)) {
                    while ((n = zip.read(buffer)) != -1) {
                        written += n;
                        if (written > entry.size) throw new IOException("模型文件超出声明大小：" + path);
                        stream.write(buffer, 0, n);
                        sha256.update(buffer, 0, n);
                        done += n;
                        int percent = (int) (done * 100 / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            progress.onProgress(percent);
                        }
                    }
                    if (written != entry.size || !hex(sha256.digest()).equals(entry.digest)) {
                        throw new IOException("模型文件校验失败：" + path);
                    }
                }
            }
            if (!remaining.isEmpty()) throw new IOException("模型包不完整");
            if (root.exists() && !root.renameTo(backup)) throw new IOException("无法暂存原模型目录");
            if (!stage.renameTo(root)) throw new IOException("无法启用新模型包");
        } finally {
            recover();
        }
    }

    private static boolean validPath(String path, int version) {
        if (path.length() > 220 || !(path.startsWith("speech/") || path.startsWith("translation/")
                || (version == 2 && path.startsWith("ocr/paddle/")))) return false;
        String[] parts = path.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            // This fixed eSpeak data directory name is not an arbitrary special path segment.
            if (version == 2 && i == 4 && part.equals("!v")
                    && path.startsWith("speech/tts/espeak-ng-data/voices/!v/")) continue;
            if (version == 2 && i == 5 && path.equals("speech/tts/espeak-ng-data/voices/!v/Mr serious")) continue;
            if (!part.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) return false;
        }
        return true;
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return out.toString();
    }

    private static void delete(File dir) throws IOException {
        if (!dir.exists()) return;
        if (dir.isDirectory()) {
            File[] files = dir.listFiles();
            if (files == null) throw new IOException("无法读取旧模型目录");
            for (File file : files) delete(file);
        }
        if (!dir.delete()) throw new IOException("无法清理旧模型文件：" + dir.getName());
    }
}
