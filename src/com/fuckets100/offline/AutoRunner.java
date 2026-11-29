package com.fuckets100.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.DialogInterface;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/** 自动完成的设置框 + 进度框 + 结果框，云端列表页和答案详情页共用。 */
final class AutoRunner {

    interface Callback {
        void onDone();
    }

    private AutoRunner() {}

    static void start(final Activity activity, final CloudApi.Homework homework,
                      final Paper paper, final Callback callback) {
        if (homework == null || paper == null) return;
        if (homework.id == null || homework.id.isEmpty()) {
            Toast.makeText(activity, "这个作业缺少 homework_id，无法自动完成", Toast.LENGTH_SHORT).show();
            return;
        }

        final SharedPreferences sp = activity.getSharedPreferences("auto_opts", Activity.MODE_PRIVATE);
        final double full = paper.totalScore > 0 ? paper.totalScore : 0;

        LinearLayout form = Ui.column(activity);
        form.setPadding(Ui.dp(activity, 20), Ui.dp(activity, 8), Ui.dp(activity, 20), 0);

        String scoreHint = full > 0 ? String.format(Locale.US, "满分 %.1f，留空=满分", full) : "留空=满分";
        form.addView(Ui.text(activity, "要上报的分数（" + scoreHint + "）", 12,
                activity.getColor(R.color.text_secondary)));
        final EditText scoreInput = input(activity, "分数", sp.getString("score", ""));
        LinearLayout.LayoutParams slp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(activity, 6);
        form.addView(scoreInput, slp);

        LinearLayout.LayoutParams tlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(activity, 12);
        TextView timeLabel = Ui.text(activity, "总用时（分钟，留空按题量自动）", 12,
                activity.getColor(R.color.text_secondary));
        form.addView(timeLabel, tlp);
        final EditText timeInput = input(activity, "自动", sp.getString("minutes", ""));
        LinearLayout.LayoutParams mlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = Ui.dp(activity, 6);
        form.addView(timeInput, mlp);

        LinearLayout.LayoutParams wlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = Ui.dp(activity, 12);
        form.addView(Ui.text(activity,
                "提交会以你的账号把作业逐题写入云端：分数真实计入、旧分被覆盖；作答音频是静音占位。",
                11, activity.getColor(R.color.warn)), wlp);

        boolean special = "1".equals(homework.pk) || "6".equals(homework.setType)
                || homework.name.contains("词汇") || homework.name.contains("默写")
                || homework.name.toLowerCase(Locale.US).contains("pk")
                || homework.name.contains("模拟");
        if (special) {
            LinearLayout.LayoutParams slp2 = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            slp2.topMargin = Ui.dp(activity, 8);
            form.addView(Ui.text(activity,
                    "注意：这份作业看起来是词汇/PK/模拟考试类，官方结算走的是另一套接口，"
                            + "自动完成可能不会产生分数。",
                    11, activity.getColor(R.color.err)), slp2);
        }

        new AlertDialog.Builder(activity)
                .setTitle("自动完成：" + homework.name)
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("开始", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        double score = parseDouble(scoreInput.getText().toString(), full > 0 ? full : -1);
                        double minutes = parseDouble(timeInput.getText().toString(), -1);
                        if (score > full && full > 0) score = full;
                        int seconds = minutes > 0 ? (int) Math.round(minutes * 60) : 0;
                        sp.edit()
                                .putString("score", score >= 0 ? trimNumber(score) : "")
                                .putString("minutes", minutes > 0 ? trimNumber(minutes) : "")
                                .apply();
                        run(activity, homework, paper, score, seconds, callback);
                    }
                })
                .show();
    }

    private static void run(final Activity activity, final CloudApi.Homework homework,
                            final Paper paper, final double score, final int totalSeconds,
                            final Callback callback) {
        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setMessage("准备中…");
        progress.setCancelable(false);
        progress.show();

        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                AutoComplete.Result result = null;
                try {
                    AutoComplete.Options options = new AutoComplete.Options();
                    options.score = score;
                    options.totalSeconds = totalSeconds;
                    String token = CloudSession.ensureToken(activity);
                    result = AutoComplete.run(activity,
                            token, CloudAuth.parentId(activity),
                            homework, paper, options,
                            Recordings.load(activity, homework.id),
                            new AutoComplete.Listener() {
                                @Override
                                public void onStage(String label, int percent) {
                                    activity.runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            progress.setMessage(label);
                                        }
                                    });
                                }
                            });
                } catch (Exception e) {
                    error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
                final String fError = error;
                final AutoComplete.Result fResult = result;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            progress.dismiss();
                        } catch (Exception ignored) {
                        }
                        if (fError != null) {
                            new AlertDialog.Builder(activity)
                                    .setTitle("自动完成失败")
                                    .setMessage(fError)
                                    .setPositiveButton("好", null)
                                    .setNeutralButton("复制日志", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            copyLog(activity);
                                        }
                                    })
                                    .show();
                            return;
                        }
                        showResult(activity, homework, fResult);
                        if (callback != null) callback.onDone();
                    }
                });
            }
        }, "auto-complete").start();
    }

    private static void showResult(final Activity activity, final CloudApi.Homework homework,
                                   final AutoComplete.Result r) {
        if (r == null) return;
        int pct = (int) Math.round(r.reportedScore / Math.max(1.0, r.paperTotal) * 100);
        String text = "题数：" + r.questionCount + "\n"
                + "上报：" + fmt1(r.reportedScore) + " / " + fmt1(r.paperTotal) + "（" + pct + "%）\n"
                + "官方回读：" + fmt1(r.officialPoint) + "\n"
                + (r.officialDetailCount > 0
                    ? "官方明细：" + r.officialDetailCount + " 条，合计 " + fmt1(r.officialDetailScore) + "\n"
                    : "")
                + "用时：" + r.useTime + " 秒\n\n" + r.message;
        if (r.officialPoint <= 0.05) {
            text += "\n\n官方暂时没有给出分数。";
        }
        text += "\n\n—— 最近日志 ——\n" + tailLog(14);
        new AlertDialog.Builder(activity)
                .setTitle("自动完成结束")
                .setMessage(text)
                .setPositiveButton("好", null)
                .setNeutralButton("刷新成绩", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        refreshScore(activity, homework.id,
                                r.resourceId.isEmpty() ? homework.resourceId : r.resourceId);
                    }
                })
                .setNegativeButton("复制日志", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        copyLog(activity);
                    }
                })
                .show();
    }

    /** 官方结算是异步的：隔一会儿再查一次 score-detail / info，看分数有没有落账。 */
    private static void refreshScore(final Activity activity, final String homeworkId,
                                     final String resourceId) {
        final ProgressDialog progress = new ProgressDialog(activity);
        progress.setMessage("正在查询官方成绩…");
        progress.setCancelable(false);
        progress.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text;
                try {
                    String token = CloudAuth.token(activity);
                    String parent = CloudAuth.parentId(activity);
                    CloudApi.clearLog();
                    JSONObject info = CloudApi.homeworkInfo(token, homeworkId, resourceId, parent);
                    JSONObject body = info.optJSONObject("body") == null ? info : info.optJSONObject("body");
                    double point = body.optDouble("point", -1);
                    JSONArray rows = body.optJSONArray("score");
                    text = "官方 point：" + (point < 0 ? "未返回" : String.valueOf(point)) + "\n"
                            + "官方明细条数：" + (rows == null ? 0 : rows.length()) + "\n"
                            + "submit_time：" + body.optString("submit_time", "-");
                } catch (Exception e) {
                    text = "查询失败：" + e.getMessage();
                }
                final String fText = text;
                activity.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            progress.dismiss();
                        } catch (Exception ignored) {
                        }
                        new AlertDialog.Builder(activity)
                                .setTitle("官方成绩")
                                .setMessage(fText)
                                .setPositiveButton("好", null)
                                .show();
                    }
                });
            }
        }, "score-refresh").start();
    }

    /** 日志末尾几行，直接显示在结果框里，方便截图/复制。 */
    private static String tailLog(int lines) {
        String[] all = CloudApi.dumpLog().split("\n");
        int start = Math.max(0, all.length - lines);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < all.length; i++) {
            if (all[i].isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(all[i]);
        }
        return sb.toString();
    }

    private static void copyLog(Activity activity) {
        String log = CloudApi.dumpLog();
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("ets100-auto-log", log));
        Toast.makeText(activity, "日志已复制（" + log.length() + " 字）", Toast.LENGTH_SHORT).show();
    }

    private static EditText input(Activity activity, String hint, String value) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setHintTextColor(activity.getColor(R.color.text_secondary));
        e.setTextColor(activity.getColor(R.color.text_primary));
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        e.setBackground(Ui.round(activity, activity.getColor(R.color.bg), 10,
                activity.getColor(R.color.divider), 1));
        e.setPadding(Ui.dp(activity, 12), Ui.dp(activity, 8), Ui.dp(activity, 12), Ui.dp(activity, 8));
        if (value != null && !value.isEmpty()) e.setText(value);
        return e;
    }

    private static double parseDouble(String text, double def) {
        if (text == null) return def;
        String t = text.trim();
        if (t.isEmpty()) return def;
        try {
            return Double.parseDouble(t);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static String trimNumber(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.valueOf(v);
    }

    private static String fmt1(double v) {
        return String.format(Locale.US, "%.1f", v);
    }
}
