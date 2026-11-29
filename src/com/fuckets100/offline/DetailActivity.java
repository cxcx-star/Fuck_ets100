package com.fuckets100.offline;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 答案详情页。 */
public class DetailActivity extends Activity {

    public static final String EXTRA_INDEX = "index";
    public static final String EXTRA_CLOUD = "cloud";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Paper paper;
    private int paperIndex;
    private boolean isCloud;
    private CloudApi.Homework homework;
    private int questionCursor;
    private WavRecorder activeRecorder;
    private LinearLayout content;
    private TextView subtitle;
    private ProgressBar progress;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        paperIndex = getIntent().getIntExtra(EXTRA_INDEX, -1);
        isCloud = getIntent().getBooleanExtra(EXTRA_CLOUD, false);
        paper = isCloud ? Repo.get().cloudPaperAt(paperIndex) : Repo.get().paperAt(paperIndex);
        if (isCloud) homework = CloudActivity.homeworkAt(paperIndex);
        if (paper == null) {
            Toast.makeText(this, "试卷已失效，请重新扫描", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        setContentView(buildUi());
        if (paper.loaded && !paper.sections.isEmpty()) {
            render();
        } else {
            load();
        }
    }

    private View buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(getColor(R.color.bg));
        int pad = Ui.dp(this, 16);
        root.setPadding(pad, Ui.dp(this, 12), pad, 0);

        LinearLayout top = Ui.row(this);
        TextView back = Ui.text(this, "‹", 30, getColor(R.color.text_primary));
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, 0, Ui.dp(this, 10), Ui.dp(this, 4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        top.addView(back);

        TextView title = Ui.text(this, paper.title, 17, getColor(R.color.text_primary));
        Ui.bold(title);
        top.addView(title, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (isCloud) {
            final CloudApi.Homework homework = CloudActivity.homeworkAt(paperIndex);
            if (homework != null) {
                Button auto = Ui.button(this, "自动完成", getColor(R.color.accent), Color.WHITE);
                auto.setTextSize(12);
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                alp.rightMargin = Ui.dp(this, 8);
                auto.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        AutoRunner.start(DetailActivity.this, homework, paper, null);
                    }
                });
                top.addView(auto, alp);
            }
        }

        Button copyAll = Ui.button(this, "复制全部", getColor(R.color.divider), getColor(R.color.text_primary));
        copyAll.setTextSize(12);
        copyAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyAllAnswers();
            }
        });
        top.addView(copyAll);
        root.addView(top);

        subtitle = Ui.text(this, "", 11, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams subLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(this, 2);
        subLp.bottomMargin = Ui.dp(this, 8);
        root.addView(subtitle, subLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = Ui.column(this);
        content.setPadding(0, 0, 0, Ui.dp(this, 24));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private void load() {
        progress.setVisibility(View.VISIBLE);
        subtitle.setText("正在解析答案…");
        content.removeAllViews();
        TextView hint = Ui.text(this, "正在读取本机 resource 资源包并解析…", 13,
                getColor(R.color.text_secondary));
        content.addView(hint);

        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    Source source = Repo.get().source;
                    if (source == null) source = new ShellSource();
                    Scanner.load(paper, source);
                } catch (Throwable t) {
                    error = BuildInfo.describe(t);
                    paper.error = error;
                }
                final String fError = error;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            progress.setVisibility(View.GONE);
                            if (paper.sections.isEmpty()) {
                                subtitle.setText("解析失败");
                                content.removeAllViews();
                                content.addView(Ui.text(DetailActivity.this,
                                        fError != null ? fError : (paper.error != null ? paper.error : "没有解析到内容"),
                                        13, getColor(R.color.err)));
                                return;
                            }
                            render();
                        } catch (Throwable t) {
                            subtitle.setText("界面渲染失败");
                            content.removeAllViews();
                            content.addView(Ui.text(DetailActivity.this, BuildInfo.describe(t), 12,
                                    getColor(R.color.err)));
                        }
                    }
                });
            }
        }, "parse").start();
    }

    private void render() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        if ("云端".equals(paper.region)) {
            subtitle.setText("云端 · " + paper.sections.size() + " 个大题 · " + paper.questionCount()
                    + " 题 · 长按题目可复制");
        } else {
            subtitle.setText(paper.region + " · " + fmt.format(new Date(paper.timeMs)) + " · "
                    + paper.dirs.size() + " 个资源包 · " + paper.questionCount() + " 题 · 长按题目可复制");
        }
        content.removeAllViews();
        questionCursor = 0;
        for (Section section : paper.sections) {
            content.addView(buildSection(section));
        }
        if (paper.sections.isEmpty()) {
            content.addView(Ui.text(this, "没有解析到题目", 13, getColor(R.color.err)));
        }
    }

    private View buildSection(Section section) {
        LinearLayout card = Ui.card(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 12);
        card.setLayoutParams(lp);

        LinearLayout head = Ui.row(this);
        View bar = new View(this);
        bar.setBackground(Ui.round(this, getColor(R.color.accent), 2, 0, 0));
        LinearLayout.LayoutParams barLp = Ui.lp(Ui.dp(this, 4), Ui.dp(this, 16));
        barLp.rightMargin = Ui.dp(this, 8);
        head.addView(bar, barLp);
        TextView title = Ui.text(this, section.title, 16, getColor(R.color.text_primary));
        Ui.bold(title);
        head.addView(title, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView count = Ui.text(this,
                section.questions.isEmpty() ? "原文" : (section.questions.size() + " 题"), 12,
                getColor(R.color.text_secondary));
        head.addView(count);
        card.addView(head);

        if (!section.original.isEmpty()) {
            card.addView(buildOriginal(section.original,
                    section.title.contains("朗读") ? "查看朗读原文" : "查看听力原文"));
        }

        for (Question q : section.questions) {
            card.addView(buildQuestion(q, questionCursor++));
        }
        if (section.questions.isEmpty() && isCloud && homework != null
                && section.entityId != null && !section.entityId.isEmpty()) {
            // 朗读类大题没有“题目”对象，但自动完成会把它算作一道题，这里对齐序号并给出录音入口
            LinearLayout block = Ui.column(this);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = Ui.dp(this, 10);
            block.setLayoutParams(blp);
            block.addView(Ui.text(this, "本篇朗读（提交时算作一道题，可单独录音）", 12,
                    getColor(R.color.text_secondary)));
            block.addView(buildRecordRow(questionCursor));
            questionCursor++;
            card.addView(block);
        }
        return card;
    }

    private View buildOriginal(final String original, String label) {
        LinearLayout wrap = Ui.column(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 10);
        wrap.setLayoutParams(lp);

        final TextView toggle = Ui.text(this, "▸ " + label, 12, getColor(R.color.accent));
        toggle.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        wrap.addView(toggle);

        final TextView body = Ui.text(this, original, 12.5f, getColor(R.color.text_secondary));
        body.setBackground(Ui.round(this, getColor(R.color.bg), 10, 0, 0));
        body.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        body.setVisibility(View.GONE);
        body.setTextIsSelectable(true);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Ui.dp(this, 6);
        wrap.addView(body, bodyLp);

        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = body.getVisibility() != View.VISIBLE;
                body.setVisibility(show ? View.VISIBLE : View.GONE);
                toggle.setText((show ? "▾ " : "▸ ") + toggle.getText().toString().substring(2));
            }
        });
        return wrap;
    }

    private View buildQuestion(final Question q, final int globalIndex) {
        LinearLayout block = Ui.column(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 14);
        block.setLayoutParams(lp);

        LinearLayout titleRow = Ui.row(this);
        titleRow.setGravity(Gravity.TOP);
        TextView no = Ui.text(this, String.valueOf(q.no), 12, Color.WHITE);
        no.setGravity(Gravity.CENTER);
        no.setBackground(Ui.round(this, getColor(R.color.accent), 8, 0, 0));
        no.setMinWidth(Ui.dp(this, 22));
        no.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
        LinearLayout.LayoutParams noLp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        noLp.rightMargin = Ui.dp(this, 8);
        noLp.topMargin = Ui.dp(this, 1);
        titleRow.addView(no, noLp);

        TextView text = Ui.text(this, q.text.isEmpty() ? "（见下方答案）" : q.text, 14,
                getColor(R.color.text_primary));
        titleRow.addView(text, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        block.addView(titleRow);

        // 选项
        if (!q.options.isEmpty()) {
            for (Option o : q.options) {
                boolean correct = !q.correct.isEmpty() && q.correct.equalsIgnoreCase(o.label);
                LinearLayout row = Ui.row(this);
                row.setGravity(Gravity.TOP);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.topMargin = Ui.dp(this, 6);
                rowLp.leftMargin = Ui.dp(this, 30);
                row.setLayoutParams(rowLp);
                TextView opt = Ui.text(this,
                        (correct ? "✓ " : "") + o.label + ". " + o.text, 13,
                        correct ? getColor(R.color.ok) : getColor(R.color.text_primary));
                if (correct) Ui.bold(opt);
                row.addView(opt, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                block.addView(row);
            }
            if (!q.correct.isEmpty()) {
                block.addView(answerLine("答案  " + q.correct, true));
            }
        }

        // 参考答案
        if (!q.answers.isEmpty()) {
            block.addView(answerLine(q.answers.get(0), true));
            if (q.answers.size() > 1) {
                final LinearLayout others = Ui.column(this);
                LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                olp.topMargin = Ui.dp(this, 8);
                olp.leftMargin = Ui.dp(this, 30);
                others.setLayoutParams(olp);

                final TextView toggle = Ui.text(this, "▸ 其他可接受答案（" + (q.answers.size() - 1) + "）",
                        11, getColor(R.color.accent));
                toggle.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
                others.addView(toggle);

                StringBuilder sb = new StringBuilder();
                for (int i = 1; i < q.answers.size(); i++) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("· ").append(q.answers.get(i));
                }
                final TextView body = Ui.text(this, sb.toString(), 12, getColor(R.color.text_secondary));
                body.setTextIsSelectable(true);
                body.setVisibility(View.GONE);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = Ui.dp(this, 4);
                others.addView(body, blp);

                toggle.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean show = body.getVisibility() != View.VISIBLE;
                        body.setVisibility(show ? View.VISIBLE : View.GONE);
                        String label = toggle.getText().toString().substring(2);
                        toggle.setText((show ? "▾ " : "▸ ") + label);
                    }
                });
                block.addView(others);
            }
        }

        if (!q.note.isEmpty()) {
            TextView note = Ui.text(this, q.note, 11, getColor(R.color.text_secondary));
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = Ui.dp(this, 6);
            block.addView(note, nlp);
        }

        if (q.answers.isEmpty() && q.options.isEmpty() && !q.original.isEmpty()) {
            TextView orig = Ui.text(this, q.original, 12.5f, getColor(R.color.text_secondary));
            orig.setTextIsSelectable(true);
            block.addView(orig);
        }

        if (isCloud && homework != null) {
            block.addView(buildRecordRow(globalIndex));
        }

        block.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                String answer = q.plainAnswer();
                if (answer.isEmpty()) answer = q.text;
                copy("第 " + q.no + " 题答案", answer);
                return true;
            }
        });
        return block;
    }

    private View answerLine(String text, boolean primary) {
        TextView tv = Ui.text(this, "参考答案  " + text, primary ? 14 : 13,
                primary ? getColor(R.color.ok) : getColor(R.color.text_primary));
        if (primary) Ui.bold(tv);
        tv.setTextIsSelectable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 8);
        lp.leftMargin = Ui.dp(this, 30);
        tv.setLayoutParams(lp);
        return tv;
    }

    // ------------------------------------------------------------ 逐题录音

    private View buildRecordRow(final int index) {
        LinearLayout row = Ui.row(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(this, 8);
        lp.leftMargin = Ui.dp(this, 30);
        row.setLayoutParams(lp);

        Button btn = Ui.button(this, "录音", getColor(R.color.divider), getColor(R.color.text_primary));
        btn.setTextSize(11);
        final TextView state = Ui.text(this, recordStateText(index), 11,
                getColor(R.color.text_secondary));
        btn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showRecordDialog(index, state);
            }
        });
        row.addView(btn);
        LinearLayout.LayoutParams slp = Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp.leftMargin = Ui.dp(this, 10);
        row.addView(state, slp);
        return row;
    }

    private String recordStateText(int index) {
        if (homework == null) return "";
        File f = Recordings.find(this, homework.id, index);
        if (f == null) return "未设置录音（默认上传静音占位）";
        return "已录音 " + (f.length() / 1024) + " KB · " + Recordings.extOf(f)
                + "（提交时作为该题音频上传）";
    }

    private void showRecordDialog(final int index, final TextView stateView) {
        if (homework == null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9001);
            Toast.makeText(this, "请允许录音权限后再点一次", Toast.LENGTH_SHORT).show();
            return;
        }

        final WavRecorder recorder = new WavRecorder();
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);

        final TextView status = Ui.text(this, recordStateText(index) + "\n点“开始录音”录这一题的作答（16kHz WAV）。",
                12, getColor(R.color.text_secondary));
        box.addView(status);

        LinearLayout btns = Ui.row(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 10);
        final Button rec = Ui.button(this, "开始录音", getColor(R.color.accent), Color.WHITE);
        final Button play = Ui.button(this, "试听", getColor(R.color.divider), getColor(R.color.text_primary));
        final Button del = Ui.button(this, "删除", getColor(R.color.divider), getColor(R.color.text_primary));
        rec.setTextSize(12);
        play.setTextSize(12);
        del.setTextSize(12);
        btns.addView(rec);
        LinearLayout.LayoutParams gap1 = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        gap1.leftMargin = Ui.dp(this, 8);
        btns.addView(play, gap1);
        LinearLayout.LayoutParams gap2 = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        gap2.leftMargin = Ui.dp(this, 8);
        btns.addView(del, gap2);
        box.addView(btns, blp);

        final Handler handler = new Handler(Looper.getMainLooper());
        final long[] startedAt = {0};
        final Runnable ticker = new Runnable() {
            @Override
            public void run() {
                if (recorder.isRecording()) {
                    long sec = (System.currentTimeMillis() - startedAt[0]) / 1000;
                    status.setText("录音中… " + sec + " 秒（再点“停止”结束）");
                    handler.postDelayed(this, 300);
                }
            }
        };

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("第 " + (index + 1) + " 题录音")
                .setView(box)
                .setPositiveButton("完成", null)
                .create();

        rec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (recorder.isRecording()) {
                    int sec = recorder.stop();
                    File f = Recordings.find(DetailActivity.this, homework.id, index);
                    status.setText("已保存" + (f == null ? "" : "（" + (f.length() / 1024) + " KB）")
                            + "，约 " + sec + " 秒");
                    rec.setText("重新录音");
                    stateView.setText(recordStateText(index));
                } else {
                    try {
                        recorder.start(Recordings.path(DetailActivity.this, homework.id, index, "wav"));
                        startedAt[0] = System.currentTimeMillis();
                        status.setText("录音中… 0 秒（再点“停止”结束）");
                        rec.setText("停止");
                        handler.post(ticker);
                    } catch (Exception e) {
                        status.setText("录音失败：" + e.getMessage());
                    }
                }
            }
        });

        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                File f = Recordings.find(DetailActivity.this, homework.id, index);
                if (f == null) {
                    status.setText("还没有录音");
                    return;
                }
                try {
                    MediaPlayer player = new MediaPlayer();
                    player.setDataSource(f.getAbsolutePath());
                    player.prepare();
                    player.start();
                    status.setText("正在试听…");
                } catch (Exception e) {
                    status.setText("试听失败：" + e.getMessage());
                }
            }
        });

        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (recorder.isRecording()) recorder.stop();
                Recordings.delete(DetailActivity.this, homework.id, index);
                status.setText("已删除，将上传静音占位");
                rec.setText("开始录音");
                stateView.setText(recordStateText(index));
            }
        });

        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                if (recorder.isRecording()) recorder.stop();
                stateView.setText(recordStateText(index));
            }
        });
        dialog.show();
    }

    private void copyAllAnswers() {
        if (paper.sections.isEmpty()) {
            Toast.makeText(this, "还没有解析结果", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append(paper.title).append('\n');
        for (Section s : paper.sections) {
            sb.append('\n').append("【").append(s.title).append("】").append('\n');
            for (Question q : s.questions) {
                sb.append(q.no).append(". ").append(q.text.replace('\n', ' ')).append('\n');
                for (Option o : q.options) {
                    sb.append("   ").append(o.label).append(". ").append(o.text).append('\n');
                }
                if (!q.correct.isEmpty()) sb.append("   答案：").append(q.correct).append('\n');
                for (String a : q.answers) {
                    sb.append("   答案：").append(a).append('\n');
                }
            }
        }
        copy("答案", sb.toString());
    }

    private void copy(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
        Toast.makeText(this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
    }
}
