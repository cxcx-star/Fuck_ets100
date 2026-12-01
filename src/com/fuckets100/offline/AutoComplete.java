package com.fuckets100.offline;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 云端自动完成：按官方流程把一套作业“做完”并回传。
 *
 * 流程（与上游 AutoCompleteEngine / ets-demo 一致）：
 * checkstart → m/homework/info → score-drop → ppr-res
 *   → 逐题 [pre-upload + oss-config + OSS 直传 + m/audio/sync-v2]
 *   → set-use-time → report-score → m/homework/submit → 回读成绩
 *
 * 作答音频使用与上游相同的静音 mp3 占位，评分用本地生成的 0–5 分档案与 XML。
 */
public final class AutoComplete {

    public interface Listener {
        void onStage(String label, int percent);
    }

    /** 用户可调参数：要上报的绝对分数（<0 表示满分）与总用时（秒，<=0 表示按题量自动）。 */
    public static final class Options {
        public double score = -1;
        public int totalSeconds = 0;
    }

    public static final class Result {
        public double officialDetailScore = -1;
        public int officialDetailCount;
        public String resourceId = "";
        public double reportedScore;
        public double paperTotal;
        public double officialPoint;
        public int questionCount;
        public int useTime;
        public String message = "";
    }

    private static final byte[] SILENT_MP3 = buildSilentMp3();

    private AutoComplete() {}

    private static byte[] buildSilentMp3() {
        byte[] b = new byte[36];
        b[0] = (byte) 0xFF;
        b[1] = (byte) 0xFB;
        b[2] = (byte) 0x90;
        b[3] = 0x00;
        return b;
    }

    private static final class Q {
        int order = 1;
        String entityId = "";
        String category = "";
        String text = "";
        String choose = "";
        boolean isChoose;
    }

    public static Result run(Context context, String token, String parentId,
                             CloudApi.Homework homework, Paper paper, Options options,
                             java.util.Map<Integer, java.io.File> recordings,
                             Listener listener) throws Exception {
        List<Q> questions = flatten(paper);
        if (questions.isEmpty()) throw new Exception("这套作业没有可作答的题目");
        CloudApi.clearLog();
        CloudApi.log("homework id=" + homework.id + " name=" + homework.name
                + " set_id=" + homework.setId + " resource_id=" + homework.resourceId
                + " status=" + homework.status + " pk=" + homework.pk + " set_type=" + homework.setType);
        CloudApi.log("questions=" + questions.size() + " 首题 entity=" + questions.get(0).entityId);
        boolean[] isChoose = new boolean[questions.size()];
        for (int i = 0; i < questions.size(); i++) isChoose[i] = questions.get(i).isChoose;
        int[] questionTimes = AutoScore.allocateTimes(isChoose,
                options == null ? 0 : options.totalSeconds);

        String resourceId = homework.resourceId == null || homework.resourceId.isEmpty()
                ? "58" : homework.resourceId;
        String homeworkId = homework.id;
        String currentToken = token;

        listener.onStage("[1/8] 读取作业信息…", 3);

        // checkstart：官方会下发最新的 resource_id
        try {
            JSONObject started;
            try {
                started = CloudApi.checkStart(currentToken, homeworkId);
            } catch (CloudApi.ApiException e) {
                if (!isTokenExpired(e)) throw e;
                String renewed = CloudSession.relogin(context);
                if (renewed == null) renewed = CloudApi.refreshToken(currentToken);
                currentToken = renewed;
                CloudAuth.setToken(context, currentToken);
                started = CloudApi.checkStart(currentToken, homeworkId);
            }
            CloudApi.log("checkstart=" + cutText(started.toString(), 300));
            JSONObject body = bodyOf(started);
            if (body != null) {
                String next = body.optString("resource_id", "");
                if (next.isEmpty()) next = body.optString("id", "");
                if (!next.isEmpty() && !"0".equals(next)) resourceId = next;
            }
        } catch (Exception ignored) {
        }

        // 官方卷面总分 + 官方逐题记录（score[] 里带 entity/order，是 entity_id 的权威来源）
        double paperTotal = paper.totalScore;
        java.util.Map<Integer, String> entityByOrder = new java.util.HashMap<>();
        java.util.List<Long> entitySeq = new java.util.ArrayList<>();
        try {
            JSONObject info = CloudApi.homeworkInfo(currentToken, homeworkId, resourceId, parentId);
            JSONObject body = bodyOf(info);
            if (body != null) {
                double total = body.optDouble("total_point", 0);
                if (total > 0) paperTotal = total;
                JSONArray rows = body.optJSONArray("score");
                if (rows != null && rows.length() > 0) {
                    CloudApi.log("info.score 条数=" + rows.length()
                            + " 首条=" + cutText(String.valueOf(rows.opt(0)), 320));
                    for (int i = 0; i < rows.length(); i++) {
                        JSONObject row = rows.optJSONObject(i);
                        if (row == null) continue;
                        String eid = row.optString("entity_id", "").trim();
                        if (eid.isEmpty()) eid = row.optString("real_id", "").trim();
                        if (eid.isEmpty()) eid = row.optString("stid", "").trim();
                        if (eid.isEmpty()) continue;
                        int order = row.optInt("order", 0);
                        if (order <= 0) order = row.optInt("item_order", i) + 1;
                        entityByOrder.put(order, eid);
                        try {
                            entitySeq.add(Long.parseLong(eid));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    CloudApi.log("info.score 里的 entity 数=" + entityByOrder.size());
                } else {
                    CloudApi.log("info 里没有 score[]");
                }
            }
        } catch (Exception e) {
            CloudApi.log("m/homework/info 失败：" + e.getMessage());
        }
        if (paperTotal <= 0) paperTotal = 100;
        CloudApi.log("resourceId=" + resourceId + " paperTotal=" + paperTotal
                + " paper.totalScore=" + paper.totalScore);

        // 目标分：用户填了就用用户填的（不超过卷面分），否则满分
        double targetScore = paperTotal;
        if (options != null && options.score >= 0) {
            targetScore = Math.min(options.score, paperTotal);
        }
        double rate = Math.max(0.0, Math.min(1.0, targetScore / paperTotal));
        double isePerQuestion = 5.0 * rate;

        // 用 g/homework/struct 的 real_id 校正 entity_id（content.json 的 stid 在云端包里可能为空）
        if (hasEmptyEntity(paper)) {
            try {
                JSONObject struct = CloudApi.homeworkStruct(currentToken, homeworkId, parentId, resourceId);
                JSONObject body = bodyOf(struct);
                JSONArray contents = body == null ? null : body.optJSONArray("contents");
                if (contents == null && body != null && body.optJSONObject("struct") != null) {
                    contents = body.optJSONObject("struct").optJSONArray("contents");
                }
                if (contents == null) contents = struct.optJSONArray("contents");

                if (contents != null && contents.length() > 0) {
                    CloudApi.log("struct contents[0]=" + cutText(contents.optJSONObject(0) == null
                            ? String.valueOf(contents.opt(0)) : contents.optJSONObject(0).toString(), 300));
                    java.util.Map<String, String> byGroup = new java.util.HashMap<>();
                    java.util.List<String> byOrder = new java.util.ArrayList<>();
                    for (int i = 0; i < contents.length(); i++) {
                        JSONObject c = contents.optJSONObject(i);
                        if (c == null) {
                            byOrder.add("");
                            continue;
                        }
                        String realId = c.optString("real_id", "").trim();
                        if (realId.isEmpty()) realId = c.optString("entity_id", "").trim();
                        if (realId.isEmpty()) realId = c.optString("id", "").trim();
                        String group = c.optString("group_name", "").trim();
                        if (!realId.isEmpty() && !group.isEmpty()) byGroup.put(group, realId);
                        byOrder.add(realId);
                    }
                    java.util.List<Section> sections = paper.sections;
                    for (int i = 0; i < sections.size(); i++) {
                        Section sec = sections.get(i);
                        if (!sec.entityId.isEmpty()) continue;
                        String realId = byGroup.get(sec.title);
                        if (realId == null && byOrder.size() == sections.size()) realId = byOrder.get(i);
                        if (realId != null && !realId.isEmpty()) sec.entityId = realId;
                    }
                    CloudApi.log("struct real_ids byGroup=" + byGroup + " byOrder=" + byOrder);
                } else {
                    CloudApi.log("struct 里没有 contents");
                }
            } catch (Exception e) {
                CloudApi.log("struct 读取失败：" + e.getMessage());
            }
        }

        // 结构校正后重新展开，题目对象才会带上新的 entity_id
        questions = flatten(paper);
        if (!entityByOrder.isEmpty()) {
            for (int i = 0; i < questions.size(); i++) {
                Q q = questions.get(i);
                if (q.entityId != null && !q.entityId.isEmpty()) continue;
                String eid = entityByOrder.get(i + 1);
                if (eid != null) q.entityId = eid;
            }
        }
        // 官方逐题 entity 是连续编号时（score[] 里相邻两条差 1），按题号顺序生成
        boolean sequential = entitySeq.size() >= 2;
        for (int i = 1; i < entitySeq.size() && sequential; i++) {
            if (entitySeq.get(i) - entitySeq.get(i - 1) != 1) sequential = false;
        }
        if (sequential) {
            long base = entitySeq.get(0);
            for (int i = 0; i < questions.size(); i++) {
                Q q = questions.get(i);
                q.entityId = String.valueOf(base + i);
                // 每题一个 entity 时，它就是该 entity 的第 1 题
                q.order = 1;
            }
            CloudApi.log("逐题递增 entity 模式：base=" + base + " 共 " + questions.size() + " 条（order 统一为 1）");
        }

        // 逐题分数：用户在某题上填了分数就用它，否则用整体分数统一分配的 ISE
        double[] iseByQuestion = new double[questions.size()];
        boolean anyOverride = false;
        double sumIse = 0;
        for (int i = 0; i < questions.size(); i++) {
            double ise = isePerQuestion;
            Question src = Repo.get().questionAt(homework.id, i);
            if (src != null && src.scoreOverride >= 0) {
                ise = Math.max(0, Math.min(5, src.scoreOverride));
                anyOverride = true;
            }
            iseByQuestion[i] = ise;
            sumIse += ise;
        }
        if (anyOverride && !questions.isEmpty()) {
            double avgIse = sumIse / questions.size();
            rate = Math.max(0.0, Math.min(1.0, avgIse / 5.0));
            targetScore = Math.round(paperTotal * rate * 100.0) / 100.0;
            CloudApi.log("逐题分数覆盖生效：平均 ISE=" + AutoScore.fmt2(avgIse)
                    + " → 目标分 " + AutoScore.fmt2(targetScore));
        }

        int emptyEntity = 0;
        for (Q q : questions) {
            if (q.entityId == null || q.entityId.isEmpty()) emptyEntity++;
        }
        CloudApi.log("entity 空：" + emptyEntity + "/" + questions.size());
        if (emptyEntity == questions.size()) {
            throw new Exception("没能拿到题目的 entity_id（官方 real_id），服务端不会记账，"
                    + "所以之前才会\"成功但没有分数\"。请把这份日志发给我，我按真实结构再对一次。");
        }

        // 只有已经交过的作业才清旧分；待完成作业直接 sync，避免把新建的作答记录清掉
        boolean resubmit = "2".equals(homework.status) || "3".equals(homework.status);
        if (resubmit) {
            try {
                CloudApi.scoreDrop(currentToken, homeworkId);
                CloudApi.log("score-drop 已执行（重新提交）");
            } catch (Exception e) {
                CloudApi.log("score-drop 失败：" + e.getMessage());
            }
        } else {
            CloudApi.log("status=" + homework.status + "，跳过 score-drop");
        }

        listener.onStage("[2/8] 准备题目资源…", 8);

        // ppr-res：初始化资源绑定（失败不拦）
        try {
            JSONArray batch = new JSONArray();
            for (int i = 0; i < questions.size(); i++) {
                JSONObject item = new JSONObject();
                item.put("entity_id", questions.get(i).entityId);
                item.put("order", i);
                batch.put(item);
            }
            CloudApi.pprResources(currentToken, batch);
        } catch (Exception ignored) {
        }

        String seqId = String.valueOf(System.currentTimeMillis())
                + String.format(Locale.US, "%04d", new Random().nextInt(10000));
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);

        int useTime = 0;

        for (int i = 0; i < questions.size(); i++) {
            Q q = questions.get(i);
            listener.onStage("[3/8] 第 " + (i + 1) + "/" + questions.size() + " 题："
                    + (q.text.isEmpty() ? q.category : cut(q.text, 18)), 10 + 70 * i / questions.size());
            useTime += questionTimes[i];

            // 评分档案：逐题覆盖优先，否则按整体分数缩放
            double ise = iseByQuestion[i];
            AutoScore.Profile profile = AutoScore.profileForIse(ise);
            String detail = AutoScore.buildScoreDetail(profile,
                    q.isChoose ? "choose" : q.category, q.isChoose ? q.choose : "");
            String xml = AutoScore.generateXml(
                    q.text.isEmpty() ? (q.isChoose ? q.choose : "answer") : q.text,
                    profile, q.category, i);

            JSONObject params = new JSONObject();
            params.put("homework_id", CloudApi.idValue(homeworkId));
            params.put("resource_id", resourceId);
            params.put("set_id", homework.setId.isEmpty() ? homework.id : homework.setId);
            params.put("entity_id", q.entityId);
            params.put("order", String.valueOf(q.order));
            params.put("score", AutoScore.fmt2(ise));
            params.put("correct", 1);
            params.put("auto_submit", 1);
            params.put("use_time", useTime);
            params.put("graduation", 0.125);
            params.put("score_detail", detail);
            params.put("serial_id", "0");
            params.put("mistake_id", "");
            params.put("client_time", fmt.format(new Date()));
            params.put("version", "2");
            params.put("mark_service", 1);
            params.put("seq_id", seqId);
            params.put("spx_file_url", "");
            params.put("mark_trace_id", "{\"engine\": \"cloud\"}");

            java.io.File recording = recordings == null ? null : recordings.get(i);
            try {
                syncOne(currentToken, params, q, xml, i, recording);
            } catch (CloudApi.ApiException e) {
                if (isTokenExpired(e)) {
                    String renewed = CloudSession.relogin(context);
                    if (renewed == null) renewed = CloudApi.refreshToken(currentToken);
                    currentToken = renewed;
                    CloudAuth.setToken(context, currentToken);
                    syncOne(currentToken, params, q, xml, i, recording);
                } else {
                    throw new Exception("第 " + (i + 1) + " 题同步失败：" + e.getMessage()
                            + "（code=" + e.code + "）");
                }
            }
        }

        listener.onStage("[6/8] 提交用时与成绩…", 86);

        double finalScore = Math.round(targetScore * 100.0) / 100.0;
        try {
            JSONObject p = new JSONObject();
            p.put("homework_id", CloudApi.idValue(homeworkId));
            p.put("resource_id", resourceId);
            p.put("use_time", useTime);
            p.put("reset", 0);
            p.put("end", 1);
            p.put("correct", 0);
            p.put("version", 2);
            CloudApi.setUseTime(currentToken, p);
        } catch (Exception ignored) {
        }

        int scoreRate = (int) Math.round(finalScore / Math.max(1.0, paperTotal) * 1_000_000.0);
        JSONObject report = new JSONObject();
        report.put("homework_id", CloudApi.idValue(homeworkId));
        report.put("homework_score_rate", scoreRate);
        report.put("homework_complete_rate", 1_000_000);
        report.put("homework_use_time", useTime);
        report.put("seq_id", "");
        report.put("is_confirm_commit", 1);
        report.put("resource_id", resourceId);
        report.put("parent_account_id", parentId == null ? "" : parentId);
        CloudApi.reportScore(currentToken, report);

        try {
            JSONObject p = new JSONObject();
            p.put("homework_id", CloudApi.idValue(homeworkId));
            p.put("resource_id", resourceId);
            p.put("seq_id", "");
            p.put("use_time", useTime);
            CloudApi.submitHomework(currentToken, p);
        } catch (Exception ignored) {
        }

        listener.onStage("[7/8] 回读官方成绩…", 94);

        Result result = new Result();
        result.paperTotal = paperTotal;
        result.resourceId = resourceId;
        result.reportedScore = finalScore;
        result.questionCount = questions.size();
        result.useTime = useTime;
        result.officialPoint = finalScore;
        try {
            JSONObject info = CloudApi.homeworkInfo(currentToken, homeworkId, resourceId, parentId);
            JSONObject body = bodyOf(info);
            if (body != null) {
                double point = body.optDouble("point", -1);
                if (point < 0) point = body.optDouble("total_point", -1);
                if (point >= 0) result.officialPoint = point;
                CloudApi.log("回读 point=" + result.officialPoint + " total_point="
                        + body.optDouble("total_point", -1)
                        + " score条数=" + (body.optJSONArray("score") == null ? 0 : body.optJSONArray("score").length())
                        + " submit_time=" + body.optString("submit_time", "")
                        + " use_time=" + body.optString("use_time", ""));
            }
        } catch (Exception ignored) {
        }
        // 官方回读没有分数时（常见于首次上报没结算），补报一次再回读
        if (result.officialPoint <= 0.01 && finalScore > 0.01) {
            try {
                CloudApi.reportScore(currentToken, report);
                Thread.sleep(900);
                JSONObject again = CloudApi.homeworkInfo(currentToken, homeworkId, resourceId, parentId);
                JSONObject body2 = bodyOf(again);
                if (body2 != null) {
                    double point = body2.optDouble("point", -1);
                    if (point < 0) point = body2.optDouble("total_point", -1);
                    if (point > 0) result.officialPoint = point;
                }
            } catch (Exception ignored) {
            }
        }
        // 官方逐题成绩明细：确认到底记了多少分
        try {
            JSONObject detail = CloudApi.scoreDetail(currentToken, homeworkId, resourceId, parentId);
            CloudApi.log("score-detail → " + cutText(detail.toString(), 400));
            JSONObject body = bodyOf(detail);
            JSONArray rows = body == null ? null : body.optJSONArray("score");
            if (rows == null && body != null) rows = body.optJSONArray("data");
            if (rows != null) {
                double sum = 0;
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.optJSONObject(i);
                    if (row == null) continue;
                    double point = row.optDouble("point", Double.NaN);
                    if (Double.isNaN(point)) point = row.optDouble("score", Double.NaN);
                    if (Double.isNaN(point)) point = row.optDouble("total_score", 0);
                    sum += point;
                }
                result.officialDetailCount = rows.length();
                result.officialDetailScore = Math.round(sum * 100.0) / 100.0;
                CloudApi.log("score-detail 条数=" + rows.length() + " 合计=" + result.officialDetailScore);
            }
        } catch (Exception e) {
            CloudApi.log("score-detail 失败：" + e.getMessage());
        }

        result.message = "已完成 " + questions.size() + " 题，用时 " + useTime + " 秒";
        listener.onStage("[8/8] 完成", 100);
        return result;
    }

    private static void syncOne(String token, JSONObject params, Q q, String xml, int index,
                                java.io.File recording) throws Exception {
        String uploadId = "";
        String uploadUrl = "";
        String detailId = "";
        String detailUrl = "";

        try {
            uploadId = CloudApi.preUpload(token);
        } catch (Exception ignored) {
        }
        byte[] audioBytes = SILENT_MP3;
        String audioExt = "mp3";
        if (recording != null && recording.isFile() && recording.length() > 1024) {
            try {
                audioBytes = readBytes(recording);
                audioExt = Recordings.extOf(recording);
            } catch (Exception ignored) {
            }
        }
        if (!uploadId.isEmpty() && (!q.isChoose || recording != null)) {
            try {
                JSONObject cfg = bodyOf(CloudApi.ossConfig(token, "audio", uploadId));
                if (cfg != null) {
                    uploadUrl = CloudApi.uploadOssForm(
                            cfg.optString("host"), cfg.optString("dir"), uploadId + "." + audioExt,
                            cfg.optString("accessid"), cfg.optString("policy"),
                            cfg.optString("signature"), cfg.optString("callback"), audioBytes);
                }
            } catch (Exception ignored) {
            }
        }

        try {
            detailId = CloudApi.preUpload(token);
        } catch (Exception ignored) {
        }
        if (!detailId.isEmpty()) {
            try {
                JSONObject cfg = bodyOf(CloudApi.ossConfig(token, "xml", detailId));
                if (cfg != null) {
                    detailUrl = CloudApi.uploadOssForm(
                            cfg.optString("host"), cfg.optString("dir"), detailId + ".xml",
                            cfg.optString("accessid"), cfg.optString("policy"),
                            cfg.optString("signature"), cfg.optString("callback"),
                            xml.getBytes("UTF-8"));
                }
            } catch (Exception ignored) {
            }
        }

        CloudApi.log("sync #" + (index + 1) + " entity=" + q.entityId + " order=" + params.optString("order")
                + " score=" + params.optString("score") + " upload=" + (uploadUrl.isEmpty() ? "-" : "ok")
                + " detail=" + (detailUrl.isEmpty() ? "-" : "ok"));
        params.put("upload_file_id", uploadId);
        params.put("upload_file_url", uploadUrl);
        params.put("detail_file_id", detailId);
        params.put("detail_file_url", detailUrl);
        JSONObject resp = CloudApi.syncQuestion(token, params);
        JSONObject rbody = bodyOf(resp);
        if (rbody != null) {
            CloudApi.log("  ↳ point=" + rbody.optString("point", "?")
                    + " item_order=" + rbody.optString("item_order", "?")
                    + " is_order_update=" + rbody.optString("is_order_update", "?")
                    + " total_complete=" + rbody.optString("total_complete", "?"));
        }
    }

    private static List<Q> flatten(Paper paper) {
        List<Q> out = new ArrayList<>();
        for (Section s : paper.sections) {
            int inSection = 0;
            if (s.questions.isEmpty()) {
                if (s.original != null && !s.original.isEmpty() && !s.entityId.isEmpty()) {
                    Q q = new Q();
                    q.entityId = s.entityId;
                    q.category = s.structureType;
                    q.text = s.original;
                    q.isChoose = false;
                    q.order = ++inSection;
                    out.add(q);
                }
                continue;
            }
            for (Question qu : s.questions) {
                Q q = new Q();
                q.order = ++inSection;
                q.entityId = s.entityId;
                q.category = s.structureType;
                q.isChoose = !qu.options.isEmpty() || "collector.choose".equals(s.structureType);
                q.choose = qu.correct == null ? "" : qu.correct;
                q.text = qu.text;
                if (q.text.isEmpty() && !qu.answers.isEmpty()) q.text = qu.answers.get(0);
                out.add(q);
            }
        }
        return out;
    }

    private static byte[] readBytes(java.io.File f) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream((int) f.length());
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    private static boolean hasEmptyEntity(Paper paper) {
        for (Section sec : paper.sections) {
            if (sec.entityId == null || sec.entityId.isEmpty()) return true;
        }
        return false;
    }

    private static String cutText(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private static JSONObject bodyOf(JSONObject response) {
        if (response == null) return null;
        JSONObject body = response.optJSONObject("body");
        return body == null ? response : body;
    }

    private static boolean isTokenExpired(CloudApi.ApiException e) {
        return e.code == 20004 || e.code == 401 || e.code == 40001;
    }

    private static String cut(String s, int n) {
        if (s.length() <= n) return s;
        return s.substring(0, n) + "…";
    }
}
