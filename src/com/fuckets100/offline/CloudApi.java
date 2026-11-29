package com.fuckets100.offline;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSession;

/**
 * e听说（ETS100）官方云端接口的最小实现：登录、取父账户、作业列表、资源下载。
 * 请求签名规则见仓库文档 ets读取/API_DOC.md。
 *
 * 只与 api.ets100.com / cdn.subject.ets100.com 通信，不经过任何第三方服务器。
 */
public final class CloudApi {

    static final String API_BASE = "https://api.ets100.com";
    static final String CDN_BASE = "https://cdn.subject.ets100.com";
    private static final String PID = "grlx";
    private static final String SECRET = "555ffbe95ccf4e9535a110170b445ab8";
    private static final String UA = "libcurl-agent/1.0";

    public static final class ApiException extends Exception {
        public final int code;

        ApiException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    public static final class Content {
        public final String groupName;
        public final String url;
        /** 官方 real_id / entity_id：逐题同步的 entity_id 就是它。 */
        public String realId = "";

        Content(String groupName, String url) {
            this.groupName = groupName;
            this.url = url;
        }
    }

    public static final class Homework {
        public final String name;
        public final List<Content> contents = new ArrayList<>();
        public String id = "";
        public String setId = "";
        public String resourceId = "";
        public String status = "";
        public String setType = "";
        public String pk = "";

        Homework(String name) {
            this.name = name;
        }
    }

    public static final class HomeworkList {
        public final String baseUrl;
        public final List<Homework> items = new ArrayList<>();

        HomeworkList(String baseUrl) {
            this.baseUrl = baseUrl;
        }
    }

    private static final java.util.ArrayDeque<String> LOG = new java.util.ArrayDeque<>();

    static void log(String line) {
        synchronized (LOG) {
            LOG.addLast(line);
            while (LOG.size() > 400) LOG.removeFirst();
        }
    }

    public static String dumpLog() {
        synchronized (LOG) {
            StringBuilder sb = new StringBuilder();
            for (String line : LOG) sb.append(line).append('\n');
            return sb.toString();
        }
    }

    public static void clearLog() {
        synchronized (LOG) {
            LOG.clear();
        }
    }

    private static String cut(String s, int n) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').replace('\r', ' ');
        return t.length() <= n ? t : t.substring(0, n) + "…";
    }

    private CloudApi() {}

    // ------------------------------------------------------------ 请求与签名

    private static String md5Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static String md5Upper(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02X", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    static JSONObject params() {
        JSONObject p = new JSONObject();
        try {
            p.put("sn", "test");
            p.put("system", "4");
            p.put("global_client_version", "5.4.5");
            p.put("sign_response", 1);
        } catch (Exception ignored) {
        }
        return p;
    }

    static JSONObject post(String route, JSONObject params) throws Exception {
        long ts = System.currentTimeMillis() / 1000L;

        JSONObject item = new JSONObject();
        item.put("r", route);
        item.put("params", params);
        JSONArray arr = new JSONArray();
        arr.put(item);

        String bodyJson = arr.toString();
        String bodyB64 = Base64.getEncoder().encodeToString(bodyJson.getBytes("UTF-8"));
        String sign = md5Hex(PID + ts + bodyB64 + SECRET);

        JSONObject head = new JSONObject();
        head.put("version", "1.0");
        head.put("sign", sign);
        head.put("pid", PID);
        head.put("time", ts);

        JSONObject payload = new JSONObject();
        payload.put("body", bodyB64);
        payload.put("head", head);

        long started = System.currentTimeMillis();
        String text;
        try {
            text = httpPost(API_BASE + "/" + route, payload.toString());
        } catch (Exception e) {
            log(route + " ✗ " + e.getClass().getSimpleName() + ": " + cut(e.getMessage(), 160));
            throw e;
        }
        String t = text.trim();
        JSONObject obj;
        if (t.startsWith("[")) {
            JSONArray a = new JSONArray(t);
            obj = a.optJSONObject(0);
        } else {
            obj = new JSONObject(t);
        }
        if (obj == null) throw new ApiException(-1, "接口返回为空");
        int code = obj.optInt("code", 0);
        log(route + " → code=" + code + " msg=" + cut(obj.optString("msg", ""), 80)
                + " " + (System.currentTimeMillis() - started) + "ms"
                + (code != 0 ? " body=" + cut(text, 240) : ""));
        if (code != 0) {
            throw new ApiException(code, obj.optString("msg", "接口返回 code=" + code));
        }
        return obj;
    }

    private static String httpPost(String url, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        c.setRequestProperty("Accept", "*/*");
        byte[] data = body.getBytes("UTF-8");
        c.setFixedLengthStreamingMode(data.length);
        OutputStream os = c.getOutputStream();
        try {
            os.write(data);
            os.flush();
        } finally {
            os.close();
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String text = readAll(in);
        c.disconnect();
        return text;
    }

    private static String readAll(InputStream in) throws IOException {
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

    // ---------------------------------------------------------------- 接口

    /** 登录，返回 token。遇到 code=30014（需要绑定设备）时自动走绑定接口。 */
    public static String login(String phone, String password, String deviceCode) throws Exception {
        JSONObject p = params();
        p.put("phone", phone);
        p.put("password", password);
        p.put("device_code", deviceCode);
        p.put("device_name", "DESKTOP");
        p.put("version", "3");
        p.put("local_ip", "127.0.0.1");
        try {
            return tokenOf(post("user/login", p));
        } catch (ApiException e) {
            if (e.code != 30014) throw e;
            return bind(phone, password, deviceCode);
        }
    }

    /** 首次登录时给新设备绑定一个名额；接口会直接返回 token。 */
    private static String bind(String phone, String password, String deviceCode) throws Exception {
        JSONObject p = params();
        p.put("phone", phone);
        p.put("password", password);
        p.put("email", "");
        p.put("code", "0");
        p.put("version", "2");
        p.put("device_name", "1337");
        p.put("device_code", deviceCode);
        p.put("local_ip", "127.0.0.1");
        return tokenOf(post("user/rebind-code", p));
    }

    /** 用旧 token 换新 token，避免把密码存在手机上。 */
    public static String refreshToken(String token) throws Exception {
        JSONObject p = new JSONObject();
        p.put("token", token);
        p.put("version", "2");
        p.put("system", "4");
        return tokenOf(post("user/rebind-code", p));
    }

    public static String parentAccountId(String token) throws Exception {
        JSONObject p = params();
        p.put("token", token);
        p.put("version", "3");
        JSONObject r = post("m/ecard/list", p);
        JSONObject body = r.optJSONObject("body");
        if (body == null) return null;
        Iterator<String> it = body.keys();
        while (it.hasNext()) {
            JSONObject o = body.optJSONObject(it.next());
            if (o == null) continue;
            String pid = o.optString("parent_id", "").trim();
            if (!pid.isEmpty()) return pid;
        }
        return null;
    }

    /** 作业状态：0=待完成，2=已完成，3=已过期（官方客户端的三类列表）。 */
    public static final String[] STATUSES = {"0", "1", "2", "3"};

    /** 拉全部作业（待完成 + 已完成 + 已过期），按 id 去重合并。 */
    public static HomeworkList homeworkList(String token, String parentId) throws Exception {
        String base = "";
        List<Homework> all = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        Exception lastError = null;
        int okCount = 0;
        for (String status : STATUSES) {
            try {
                HomeworkList part = homeworkList(token, parentId, status);
                okCount++;
                if (base.isEmpty() && !part.baseUrl.isEmpty() && !CDN_BASE.equals(part.baseUrl)) {
                    base = part.baseUrl;
                }
                for (Homework hw : part.items) {
                    String key = hw.id.isEmpty() ? hw.name : hw.id;
                    if (seen.add(key)) all.add(hw);
                }
            } catch (Exception e) {
                lastError = e;
            }
        }
        if (okCount == 0) {
            throw lastError == null ? new ApiException(-1, "作业列表为空") : lastError;
        }
        HomeworkList merged = new HomeworkList(base.isEmpty() ? CDN_BASE : base);
        merged.items.addAll(all);
        return merged;
    }

    public static HomeworkList homeworkList(String token, String parentId, String status)
            throws Exception {
        JSONObject p = params();
        p.put("token", token);
        p.put("parent_account_id", parentId);
        p.put("limit", "0");
        p.put("status", status);
        p.put("offset", "0");
        p.put("max_end_time", "");
        p.put("max_homework_id", "");
        p.put("min_end_time", "");
        p.put("min_homework_id", "");
        p.put("get_to_do_count", 1);
        p.put("show_old_homework", 1);
        p.put("parent_homework_id", "");
        p.put("get_all_count", 1);
        p.put("check_pass", 1);
        p.put("get_to_overtime_count", 1);
        p.put("version", "3");

        JSONObject r = post("g/homework/list", p);
        JSONObject body = r.optJSONObject("body");
        if (body == null) throw new ApiException(-1, "作业列表为空");

        String baseUrl = body.optString("base_url", "").trim();
        if (baseUrl.isEmpty()) baseUrl = CDN_BASE;
        HomeworkList list = new HomeworkList(baseUrl);

        JSONArray data = body.optJSONArray("data");
        if (data == null) return list;
        for (int i = 0; i < data.length(); i++) {
            JSONObject hw = data.optJSONObject(i);
            if (hw == null) continue;
            String name = hw.optString("name", "").trim();
            if (name.isEmpty()) name = "作业 " + (i + 1);
            Homework homework = new Homework(name);
            homework.id = hw.optString("id", "").trim();
            if (homework.id.isEmpty()) homework.id = hw.optString("homework_id", "").trim();
            homework.setId = hw.optString("set_id", "").trim();
            homework.resourceId = hw.optString("resource_id", "").trim();
            homework.status = hw.optString("status", "").trim();
            if (homework.status.isEmpty()) homework.status = status;
            homework.setType = hw.optString("set_type", "").trim();
            homework.pk = hw.optString("pk", "").trim();
            JSONObject struct = hw.optJSONObject("struct");
            JSONArray contents = struct == null ? null : struct.optJSONArray("contents");
            if (contents != null) {
                for (int k = 0; k < contents.length(); k++) {
                    JSONObject c = contents.optJSONObject(k);
                    if (c == null) continue;
                    String url = c.optString("url", "").trim();
                    if (url.isEmpty()) continue;
                    String group = c.optString("group_name", "").trim();
                    Content item = new Content(group, url);
                    item.realId = c.optString("real_id", "").trim();
                    if (item.realId.isEmpty()) item.realId = c.optString("entity_id", "").trim();
                    if (item.realId.isEmpty()) item.realId = c.optString("id", "").trim();
                    homework.contents.add(item);
                }
            }
            list.items.add(homework);
        }
        return list;
    }

    public static String zipUrl(String baseUrl, String contentUrl) {
        String u = contentUrl.replaceFirst("^http://", "https://");
        if (u.startsWith("http://") || u.startsWith("https://")) return u;
        String base = baseUrl.replaceFirst("^http://", "https://");
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base + (u.startsWith("/") ? u : "/" + u);
    }

    public static String fileNameOf(String url) {
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int s = path.lastIndexOf('/');
        String name = s >= 0 ? path.substring(s + 1) : path;
        return name.isEmpty() ? "resource.zip" : name;
    }

    /**
     * 下载资源包。cdn.subject.ets100.com 的证书实际签发给 default.chinanetcenter.com，
     * 所以只对这个 CDN 放宽主机名校验，同时要求证书主体确实是网宿那张证书，链校验依然保留。
     */
    public static void download(String url, File out, Progress progress) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (c instanceof HttpsURLConnection) {
            ((HttpsURLConnection) c).setHostnameVerifier(CDN_HOSTNAME_VERIFIER);
        }
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "*/*");
        int code = c.getResponseCode();
        if (code != 200) throw new IOException("下载失败 HTTP " + code);
        long total = c.getContentLengthLong();
        InputStream in = c.getInputStream();
        File tmp = new File(out.getAbsolutePath() + ".part");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            byte[] buf = new byte[16384];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                done += n;
                if (progress != null) progress.onProgress(done, total);
            }
        } finally {
            try {
                fos.close();
            } catch (IOException ignored) {
            }
            in.close();
            c.disconnect();
        }
        if (out.exists() && !out.delete()) throw new IOException("无法覆盖旧缓存");
        if (!tmp.renameTo(out)) throw new IOException("无法写入缓存");
    }

    public interface Progress {
        void onProgress(long done, long total);
    }

    private static final HostnameVerifier CDN_HOSTNAME_VERIFIER = new HostnameVerifier() {
        @Override
        public boolean verify(String hostname, SSLSession session) {
            try {
                if (HttpsURLConnection.getDefaultHostnameVerifier().verify(hostname, session)) return true;
                java.security.cert.Certificate[] chain = session.getPeerCertificates();
                if (chain == null || chain.length == 0) return false;
                X509Certificate leaf = (X509Certificate) chain[0];
                String dn = leaf.getSubjectX500Principal().getName();
                // 只认网宿 CDN 那张证书的主体；攻击者拿不到同名证书，链校验仍然生效
                if (dn.contains("CN=default.chinanetcenter.com")) return true;
                for (java.security.cert.Certificate c : chain) {
                    String n = ((X509Certificate) c).getSubjectX500Principal().getName();
                    if (n.contains("CN=default.chinanetcenter.com")) return true;
                }
                return false;
            } catch (Exception e) {
                return false;
            }
        }
    };

    // ---------------------------------------------------------- 自动完成

    static Object idValue(String id) {
        if (id == null) return "";
        try {
            return Integer.parseInt(id.trim());
        } catch (Exception e) {
            return id;
        }
    }

    private static JSONObject withToken(String token) {
        JSONObject p = params();
        try {
            p.put("token", token);
        } catch (Exception ignored) {
        }
        return p;
    }

    public static JSONObject checkStart(String token, String homeworkId) throws Exception {
        JSONObject p = withToken(token);
        p.put("homework_id", idValue(homeworkId));
        return post("g/homework/checkstart", p);
    }

    public static JSONObject homeworkInfo(String token, String homeworkId, String resourceId,
                                          String parentId) throws Exception {
        JSONObject p = withToken(token);
        p.put("version", "2");
        p.put("homework_id", idValue(homeworkId));
        p.put("resource_id", resourceId == null ? "" : resourceId);
        if (parentId != null && !parentId.isEmpty()) p.put("parent_account_id", parentId);
        return post("m/homework/info", p);
    }

    /** 作业结构：contents[].real_id / group_name / url，是逐题同步 entity_id 的权威来源。 */
    /** 官方逐题成绩明细：用来核对到底记了多少分。 */
    public static JSONObject scoreDetail(String token, String homeworkId, String resourceId,
                                         String parentId) throws Exception {
        JSONObject p = withToken(token);
        p.put("homework_id", idValue(homeworkId));
        p.put("resource_id", resourceId == null ? "" : resourceId);
        p.put("parent_account_id", parentId == null ? "" : parentId);
        return post("g/homework/score-detail", p);
    }

    public static JSONObject homeworkStruct(String token, String homeworkId, String parentId,
                                            String resourceId) throws Exception {
        JSONObject p = withToken(token);
        p.put("id", homeworkId);
        p.put("parent_account_id", parentId == null ? "" : parentId);
        if (resourceId != null && !resourceId.isEmpty()) p.put("resource_id", resourceId);
        return post("g/homework/struct", p);
    }

    public static void scoreDrop(String token, String homeworkId) throws Exception {
        JSONObject p = withToken(token);
        p.put("homework_id", idValue(homeworkId));
        p.put("resource_id", "");
        p.put("seq_id", "");
        post("g/homework/score-drop", p);
    }

    public static void pprResources(String token, JSONArray batch) throws Exception {
        JSONObject p = withToken(token);
        p.put("batch", batch);
        post("g/set/ppr-res", p);
    }

    public static String preUpload(String token) throws Exception {
        JSONObject r = post("m/file/pre-upload", withToken(token));
        JSONObject body = r.optJSONObject("body");
        String id = body == null ? "" : body.optString("id", "");
        if (id.isEmpty()) id = r.optString("id", "");
        return id;
    }

    public static JSONObject ossConfig(String token, String type, String id) throws Exception {
        JSONObject p = withToken(token);
        p.put("type", type);
        p.put("id", id);
        return post("system/oss-config", p);
    }

    public static JSONObject syncQuestion(String token, JSONObject extra) throws Exception {
        JSONObject p = withToken(token);
        Iterator<String> it = extra.keys();
        while (it.hasNext()) {
            String k = it.next();
            p.put(k, extra.opt(k));
        }
        p.put("version", "2");
        return post("m/audio/sync-v2", p);
    }

    public static void setUseTime(String token, JSONObject extra) throws Exception {
        JSONObject p = withToken(token);
        Iterator<String> it = extra.keys();
        while (it.hasNext()) {
            String k = it.next();
            p.put(k, extra.opt(k));
        }
        post("m/homework/set-use-time", p);
    }

    public static void reportScore(String token, JSONObject extra) throws Exception {
        JSONObject p = withToken(token);
        Iterator<String> it = extra.keys();
        while (it.hasNext()) {
            String k = it.next();
            p.put(k, extra.opt(k));
        }
        post("g/homework/report-score", p);
    }

    public static void submitHomework(String token, JSONObject extra) throws Exception {
        JSONObject p = withToken(token);
        Iterator<String> it = extra.keys();
        while (it.hasNext()) {
            String k = it.next();
            p.put(k, extra.opt(k));
        }
        post("m/homework/submit", p);
    }

    /** OSS 表单直传，返回可访问的文件地址。 */
    public static String uploadOssForm(String host, String dir, String name, String accessId,
                                       String policy, String signature, String callback,
                                       byte[] content) throws Exception {
        String boundary = "------------------------" + Long.toHexString(System.nanoTime());
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        String[][] fields = {
                {"name", name},
                {"key", dir + name},
                {"OSSAccessKeyId", accessId},
                {"policy", policy},
                {"signature", signature},
                {"callback", callback},
        };
        for (String[] f : fields) {
            body.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
            body.write(("Content-Disposition: form-data; name=\"" + f[0] + "\"\r\n\r\n").getBytes("UTF-8"));
            body.write(f[1].getBytes("UTF-8"));
            body.write("\r\n".getBytes("UTF-8"));
        }
        body.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        body.write(("Content-Disposition: form-data; name=\"file\"; filename=\"" + name + "\"\r\n")
                .getBytes("UTF-8"));
        body.write("Content-Type: application/octet-stream\r\n\r\n".getBytes("UTF-8"));
        body.write(content);
        body.write("\r\n".getBytes("UTF-8"));
        body.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));

        byte[] data = body.toByteArray();
        HttpURLConnection c = (HttpURLConnection) new URL(host).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        c.setFixedLengthStreamingMode(data.length);
        OutputStream os = c.getOutputStream();
        try {
            os.write(data);
            os.flush();
        } finally {
            os.close();
        }
        int code = c.getResponseCode();
        String text = readAll(code >= 400 ? c.getErrorStream() : c.getInputStream());
        c.disconnect();
        if (code < 200 || code >= 300) {
            throw new IOException("OSS 上传失败 HTTP " + code + " " + text);
        }
        String base = host.endsWith("/") ? host.substring(0, host.length() - 1) : host;
        return base + "/" + dir + name;
    }

    private static String tokenOf(JSONObject r) throws ApiException {
        JSONObject body = r.optJSONObject("body");
        String token = body == null ? "" : body.optString("token", "").trim();
        if (token.isEmpty()) token = r.optString("token", "").trim();
        if (token.isEmpty()) throw new ApiException(-1, "登录成功但没有拿到 token");
        return token;
    }
}
