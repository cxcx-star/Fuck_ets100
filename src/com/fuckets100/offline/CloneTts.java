package com.fuckets100.offline;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 语音合成：用自己的参考录音 + 文本生成音频。
 *
 * 两种后端：
 *  - 克隆（tts.ai /v1/voice-clone/，需要 API Key）
 *  - 免费 TTS（tts.ai /v1/tts/，匿名可用，不需要 Key）
 */
final class CloneTts {

    private static final String BASE = "https://api.tts.ai";

    private CloneTts() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("clone_tts", Context.MODE_PRIVATE);
    }

    static String apiKey(Context c) {
        String stored = prefs(c).getString("api_key", null);
        if (stored == null || stored.isEmpty()) return "";
        String plain = Secret.decrypt(stored);
        return plain == null ? "" : plain;   // 解密失败（换机/清数据）就当没设置
    }

    static void setApiKey(Context c, String key) {
        String k = key == null ? "" : key.trim();
        if (k.isEmpty()) {
            prefs(c).edit().remove("api_key").apply();
            return;
        }
        String enc = Secret.encrypt(k);
        prefs(c).edit().putString("api_key", enc == null ? "" : enc).apply();
    }

    /** 克隆合成，返回保存好的音频文件。 */
    static File clone(Context c, String text, File reference, String model, String language)
            throws Exception {
        String key = apiKey(c);
        if (key.isEmpty()) throw new Exception("还没有填写 tts.ai 的 API Key（克隆功能需要）");
        if (reference == null || !reference.isFile()) throw new Exception("没有参考录音");
        byte[] ref = readBytes(reference);
        String boundary = "----ets" + Long.toHexString(System.nanoTime());
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, boundary, "text", text);
        field(body, boundary, "model", model);
        field(body, boundary, "format", "wav");
        if (language != null && !language.isEmpty()) field(body, boundary, "language", language);
        file(body, boundary, "reference_audio", reference.getName(), "audio/wav", ref);
        body.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));

        HttpURLConnection conn = open(BASE + "/v1/voice-clone/");
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        byte[] data = body.toByteArray();
        conn.setFixedLengthStreamingMode(data.length);
        OutputStream os = conn.getOutputStream();
        try {
            os.write(data);
        } finally {
            os.close();
        }
        int code = conn.getResponseCode();
        String type = conn.getContentType() == null ? "" : conn.getContentType().toLowerCase();
        if (code != 200) {
            String err = readText(conn, code);
            conn.disconnect();
            throw new Exception("克隆合成失败 HTTP " + code + " " + err);
        }
        byte[] audio;
        if (type.startsWith("audio/") || type.contains("octet-stream")) {
            audio = readBytes(conn.getInputStream());
            conn.disconnect();
        } else {
            String json = readText(conn, code);
            conn.disconnect();
            JSONObject o = new JSONObject(json);
            String uuid = o.optString("uuid", "");
            if (uuid.isEmpty()) throw new Exception("克隆合成没有返回音频：" + clip(json));
            audio = poll(uuid, key);
        }
        File out = new File(c.getCacheDir(), "tts_" + System.currentTimeMillis() + ".wav");
        FileOutputStream fos = new FileOutputStream(out);
        try {
            fos.write(audio);
        } finally {
            fos.close();
        }
        return out;
    }

    /**
     * 匿名可用的免费 TTS 模型；带 Key 时优先用更强的模型，失败再退回免费模型。
     * 匿名请求里塞 premium 模型会被直接 401，所以必须白名单。
     */
    private static final String FREE_MODEL = "kokoro";

    /** 免费 TTS，返回保存好的音频文件。 */
    static File free(Context c, String text, String model, String language, String voice)
            throws Exception {
        String prefer = model == null || model.isEmpty() ? FREE_MODEL : model;
        try {
            return freeOnce(c, text, prefer, language, voice);
        } catch (Exception e) {
            if (prefer.equals(FREE_MODEL)) throw e;
            return freeOnce(c, text, FREE_MODEL, language, voice);
        }
    }

    private static File freeOnce(Context c, String text, String model, String language, String voice)
            throws Exception {
        String boundary = "----ets" + Long.toHexString(System.nanoTime());
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, boundary, "text", text);
        field(body, boundary, "format", "wav");
        field(body, boundary, "language", language == null ? "en" : language);
        if (model != null && !model.isEmpty()) field(body, boundary, "model", model);
        if (voice != null && !voice.isEmpty()) field(body, boundary, "voice", voice);
        body.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));

        HttpURLConnection conn = open(BASE + "/v1/tts/");
        String key = apiKey(c);
        if (!key.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        byte[] data = body.toByteArray();
        conn.setFixedLengthStreamingMode(data.length);
        OutputStream os = conn.getOutputStream();
        try {
            os.write(data);
        } finally {
            os.close();
        }
        int code = conn.getResponseCode();
        String text2 = readText(conn, code);
        conn.disconnect();
        if (code != 200) {
            if (code == 401) throw new Exception("这个模型需要 tts.ai API Key（免费模型：" + FREE_MODEL + "）");
            throw new Exception("TTS 失败 HTTP " + code + " " + clip(text2));
        }
        String uuid = new JSONObject(text2).optString("uuid", "");
        if (uuid.isEmpty()) throw new Exception("TTS 没有返回任务： " + clip(text2));
        byte[] audio = poll(uuid, key);
        File out = new File(c.getCacheDir(), "tts_" + System.currentTimeMillis() + ".wav");
        FileOutputStream fos = new FileOutputStream(out);
        try {
            fos.write(audio);
        } finally {
            fos.close();
        }
        return out;
    }

    private static byte[] poll(String uuid, String key) throws Exception {
        long deadline = System.currentTimeMillis() + 120000;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(1500);
            HttpURLConnection conn = get(BASE + "/v1/speech/results/?uuid=" + uuid);
            if (key != null && !key.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key);
            int code = conn.getResponseCode();
            String json = readText(conn, code);
            conn.disconnect();
            if (code != 200) continue;
            JSONObject o = new JSONObject(json);
            String status = o.optString("status", "");
            if ("failed".equals(status)) throw new Exception("合成失败：" + clip(json));
            String url = o.optString("result_url", "");
            if (url.isEmpty()) url = o.optString("url", "");
            if (!url.isEmpty() && ("completed".equals(status) || o.optBoolean("transferred", false))) {
                HttpURLConnection dl = get(url);
                int c2 = dl.getResponseCode();
                if (c2 != 200) throw new Exception("下载合成结果失败 HTTP " + c2);
                byte[] audio = readBytes(dl.getInputStream());
                dl.disconnect();
                return audio;
            }
        }
        throw new Exception("合成超时，稍后再试");
    }

    // ---------------------------------------------------------------- http

    private static HttpURLConnection get(String url) throws Exception {
        HttpURLConnection c = open(url);
        c.setRequestMethod("GET");
        c.setDoOutput(false);
        return c;
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(20000);
        c.setReadTimeout(90000);
        c.setRequestProperty("User-Agent", "ets100-offline/1.3");
        return c;
    }

    private static void field(ByteArrayOutputStream b, String boundary, String name, String value)
            throws Exception {
        b.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        b.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes("UTF-8"));
        b.write(value.getBytes("UTF-8"));
        b.write("\r\n".getBytes("UTF-8"));
    }

    private static void file(ByteArrayOutputStream b, String boundary, String name, String filename,
                             String type, byte[] content) throws Exception {
        b.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        String disp = "Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"";
        b.write((disp + "\r\n").getBytes("UTF-8"));
        b.write(("Content-Type: " + type + "\r\n\r\n").getBytes("UTF-8"));
        b.write(content);
        b.write("\r\n".getBytes("UTF-8"));
    }

    private static String readText(HttpURLConnection c, int code) throws Exception {
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    private static byte[] readBytes(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    static byte[] readBytes(File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        return readBytes(in);
    }

    private static String clip(String s) {
        if (s == null) return "";
        String t = s.replace('\n', ' ');
        return t.length() > 160 ? t.substring(0, 160) + "…" : t;
    }
}
