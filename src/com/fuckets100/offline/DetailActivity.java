package com.fuckets100.offline;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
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
    private int activeIndex = -1;
    private Button activeButton;
    private TextView activeState;
    private long recStartAt;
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
                Button ttsAll = Ui.button(this, "合成语音", getColor(R.color.divider),
                        getColor(R.color.text_primary));
                ttsAll.setTextSize(12);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.rightMargin = Ui.dp(this, 8);
                ttsAll.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showTtsDialog();
                    }
                });
                top.addView(ttsAll, tlp);
            }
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
        if (isCloud && homework != null) Repo.get().indexQuestions(homework.id, paper);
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
        LinearLayout wrap = Ui.column(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = Ui.dp(this, 6);
        wlp.leftMargin = Ui.dp(this, 30);
        wrap.setLayoutParams(wlp);

        LinearLayout row = Ui.row(this);
        final Button rec = Ui.button(this, "录音", getColor(R.color.divider), getColor(R.color.text_primary));
        final Button play = Ui.button(this, "试听", getColor(R.color.divider), getColor(R.color.text_primary));
        final Button del = Ui.button(this, "删除", getColor(R.color.divider), getColor(R.color.text_primary));
        rec.setTextSize(11);
        play.setTextSize(11);
        del.setTextSize(11);
        final TextView state = Ui.text(this, recordStateText(index), 11, getColor(R.color.text_secondary));

        rec.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleRecording(index, rec, state);
            }
        });
        play.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playRecording(index, state);
            }
        });
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopActiveRecording();
                Recordings.delete(DetailActivity.this, homework.id, index);
                Recordings.setFile(DetailActivity.this, homework.id, index, null);
                state.setText(recordStateText(index));
            }
        });
        row.addView(rec);
        LinearLayout.LayoutParams g1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        g1.leftMargin = Ui.dp(this, 6);
        row.addView(play, g1);
        LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        g2.leftMargin = Ui.dp(this, 6);
        row.addView(del, g2);
        LinearLayout.LayoutParams g3 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        g3.leftMargin = Ui.dp(this, 10);
        row.addView(state, g3);
        wrap.addView(row);

        // 本题分数（0–5，留空则按整体分数统一分配）
        LinearLayout scoreRow = Ui.row(this);
        LinearLayout.LayoutParams srp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srp.topMargin = Ui.dp(this, 4);
        scoreRow.setLayoutParams(srp);
        scoreRow.addView(Ui.text(this, "本题分数", 11, getColor(R.color.text_secondary)));
        final EditText scoreInput = new EditText(this);
        scoreInput.setHint("按整体");
        scoreInput.setTextSize(12);
        scoreInput.setSingleLine(true);
        scoreInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        scoreInput.setTextColor(getColor(R.color.text_primary));
        scoreInput.setHintTextColor(getColor(R.color.text_secondary));
        scoreInput.setBackground(Ui.round(this, getColor(R.color.bg), 8, getColor(R.color.divider), 1));
        scoreInput.setPadding(Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2));
        Question indexed = Repo.get().questionAt(homework.id, index);
        if (indexed != null && indexed.scoreOverride >= 0) {
            scoreInput.setText(trim(indexed.scoreOverride));
        }
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                Ui.dp(this, 76), ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.leftMargin = Ui.dp(this, 8);
        scoreRow.addView(scoreInput, sp);
        scoreRow.addView(Ui.text(this, "（0–5，留空=按整体分数）", 11, getColor(R.color.text_secondary)));
        scoreInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {}

            @Override
            public void afterTextChanged(android.text.Editable e) {
                Question q = Repo.get().questionAt(homework.id, index);
                if (q == null) return;
                String t = e.toString().trim();
                if (t.isEmpty()) {
                    q.scoreOverride = -1;
                    return;
                }
                try {
                    double v = Double.parseDouble(t);
                    q.scoreOverride = Math.max(0, Math.min(5, v));
                } catch (NumberFormatException ignored) {
                }
            }
        });
        wrap.addView(scoreRow);
        return wrap;
    }

    private static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.valueOf(v);
    }

    private String recordStateText(int index) {
        if (homework == null) return "";
        File f = Recordings.find(this, homework.id, index);
        if (f == null) return "未录音（将上传静音占位）";
        return "已有音频 " + (f.length() / 1024) + " KB";
    }

    private void toggleRecording(final int index, final Button btn, final TextView state) {
        if (activeRecorder != null && activeRecorder.isRecording()) {
            boolean same = activeIndex == index;
            stopActiveRecording();
            if (same) {
                state.setText(recordStateText(index));
                return;
            }
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 9001);
            Toast.makeText(this, "请允许录音权限后再点一次", Toast.LENGTH_SHORT).show();
            return;
        }
        final WavRecorder recorder = new WavRecorder();
        try {
            Recordings.delete(this, homework.id, index);
            recorder.start(Recordings.path(this, homework.id, index, "wav"));
        } catch (Exception e) {
            Toast.makeText(this, "录音失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }
        activeRecorder = recorder;
        activeIndex = index;
        activeButton = btn;
        activeState = state;
        recStartAt = System.currentTimeMillis();
        btn.setText("停止");
        state.setText("录音中… 0 秒");

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (recorder.isRecording() && activeRecorder == recorder) {
                    long sec = (System.currentTimeMillis() - recStartAt) / 1000;
                    state.setText("录音中… " + sec + " 秒");
                    new Handler(Looper.getMainLooper()).postDelayed(this, 400);
                }
            }
        }, 400);
    }

    private void stopActiveRecording() {
        if (activeRecorder == null) return;
        int index = activeIndex;
        WavRecorder r = activeRecorder;
        activeRecorder = null;
        activeIndex = -1;
        int sec = r.stop();
        if (activeButton != null) activeButton.setText("录音");
        if (activeState != null && homework != null) {
            activeState.setText(recordStateText(index) + (sec > 0 ? " · " + sec + " 秒" : ""));
        }
        activeButton = null;
        activeState = null;
        if (homework != null) {
            File f = Recordings.find(this, homework.id, index);
            Repo.get().questionAt(homework.id, index);
            if (f != null) Recordings.setFile(this, homework.id, index, f);
        }
    }

    private void playRecording(int index, TextView state) {
        if (homework == null) return;
        File f = Recordings.find(this, homework.id, index);
        if (f == null) {
            state.setText("还没有音频");
            return;
        }
        try {
            MediaPlayer player = new MediaPlayer();
            player.setDataSource(f.getAbsolutePath());
            player.prepare();
            player.start();
            state.setText("正在试听…");
        } catch (Exception e) {
            state.setText("试听失败：" + e.getMessage());
        }
    }

    // ------------------------------------------------------- 合成语音（整卷）

    private void showTtsDialog() {
        if (homework == null) return;
        final SharedPreferences sp = CloneTts.prefs(this);
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);

        box.addView(Ui.text(this, "tts.ai API Key（克隆必填；留空只能用免费 TTS）", 12,
                getColor(R.color.text_secondary)));
        final EditText keyInput = new EditText(this);
        keyInput.setText(CloneTts.apiKey(this));
        keyInput.setHint("粘贴 API Key");
        keyInput.setTextSize(12);
        keyInput.setSingleLine(true);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setTextColor(getColor(R.color.text_primary));
        keyInput.setHintTextColor(getColor(R.color.text_secondary));
        keyInput.setBackground(Ui.round(this, getColor(R.color.bg), 10, getColor(R.color.divider), 1));
        keyInput.setPadding(Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 6));
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.topMargin = Ui.dp(this, 6);
        box.addView(keyInput, klp);

        final TextView refState = Ui.text(this, refText(), 11, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(this, 10);
        box.addView(refState, rlp);

        Button pick = Ui.button(this, "选择参考录音（10–30 秒）", getColor(R.color.divider),
                getColor(R.color.text_primary));
        pick.setTextSize(12);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(this, 6);
        box.addView(pick, plp);

        final TextView status = Ui.text(this, "", 11, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 10);
        box.addView(status, slp);

        Button cloneAll = Ui.button(this, "开始克隆（整卷）", getColor(R.color.accent), Color.WHITE);
        Button freeAll = Ui.button(this, "免费 TTS（整卷）", getColor(R.color.divider),
                getColor(R.color.text_primary));
        Button clearAll = Ui.button(this, "全部清除", getColor(R.color.err), Color.WHITE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = Ui.dp(this, 8);
        box.addView(cloneAll, blp);
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp2.topMargin = Ui.dp(this, 6);
        box.addView(freeAll, blp2);
        LinearLayout.LayoutParams blp3 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp3.topMargin = Ui.dp(this, 6);
        box.addView(clearAll, blp3);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("合成语音")
                .setView(box)
                .setPositiveButton("关闭", null)
                .create();

        pick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("audio/*");
                try {
                    startActivityForResult(intent, 9101);
                } catch (Exception e) {
                    status.setText("没有可用的文件选择器");
                }
            }
        });

        cloneAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String key = keyInput.getText().toString().trim();
                CloneTts.setApiKey(DetailActivity.this, key);
                if (key.isEmpty()) {
                    status.setText("克隆需要 tts.ai API Key：去 tts.ai 注册后把它粘到上面");
                    return;
                }
                if (sp.getString("ref_file", "").isEmpty()) {
                    status.setText("先点「选择参考录音」选一段你的声音");
                    return;
                }
                runBatchTts(true, status);
            }
        });

        freeAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CloneTts.setApiKey(DetailActivity.this, keyInput.getText().toString().trim());
                runBatchTts(false, status);
            }
        });

        clearAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(DetailActivity.this)
                        .setTitle("全部清除？")
                        .setMessage("会删除这份作业所有已录音/已合成的音频，且不能恢复。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认清除", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int w) {
                                clearAllAudio();
                                status.setText("已清除本题卷的全部音频");
                                refState.setText(refText());
                            }
                        })
                        .show();
            }
        });

        dialog.show();
    }

    private String refText() {
        String ref = CloneTts.prefs(this).getString("ref_file", "");
        return ref.isEmpty() ? "参考录音：未选择" : "参考录音：已选择";
    }

    private void clearAllAudio() {
        stopActiveRecording();
        if (homework == null) return;
        java.util.List<Question> list = Repo.get().questionsOf(homework.id);
        for (int i = 0; i < list.size(); i++) {
            Recordings.delete(this, homework.id, i);
            list.get(i).recordFile = null;
        }
        File dir = Recordings.dir(this, homework.id);
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
        render();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 9101 && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try {
                java.io.InputStream in = getContentResolver().openInputStream(data.getData());
                File out = new File(getFilesDir(), "ref_voice.audio");
                FileOutputStream fos = new FileOutputStream(out);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                in.close();
                fos.close();
                CloneTts.prefs(this).edit().putString("ref_file", out.getAbsolutePath()).apply();
                Toast.makeText(this, "参考录音已保存", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "读取参考录音失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void runBatchTts(final boolean clone, final TextView status) {
        final java.util.List<Question> list = Repo.get().questionsOf(homework.id);
        if (list.isEmpty()) {
            status.setText("题目索引为空，返回再进一次");
            return;
        }
        final String ref = CloneTts.prefs(this).getString("ref_file", "");
        final String model = CloneTts.prefs(this).getString("model", "");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                String lastError = null;
                for (int i = 0; i < list.size(); i++) {
                    final int idx = i;
                    final int total = list.size();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            status.setText("合成中 " + (idx + 1) + "/" + total + "…");
                        }
                    });
                    Question q = list.get(i);
                    String text = q.ttsText();
                    if (text == null || text.trim().isEmpty()) continue;
                    try {
                        boolean zh = Parser.containsChinese(text);
                        File out = clone
                                ? CloneTts.clone(DetailActivity.this, text, new File(ref),
                                        model.isEmpty() ? "cosyvoice3" : model, zh ? "zh" : "en")
                                : CloneTts.free(DetailActivity.this, text, model, zh ? "zh" : "en", "");
                        File dst = Recordings.path(DetailActivity.this, homework.id, i, "wav");
                        Recordings.delete(DetailActivity.this, homework.id, i);
                        FileOutputStream fos = new FileOutputStream(dst);
                        java.io.FileInputStream in = new java.io.FileInputStream(out);
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                        in.close();
                        fos.close();
                        Recordings.setFile(DetailActivity.this, homework.id, i, dst);
                        ok++;
                    } catch (Exception e) {
                        lastError = e.getMessage();
                    }
                }
                final int fOk = ok;
                final String fErr = lastError;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        status.setText("已生成 " + fOk + "/" + list.size() + " 题"
                                + (fErr == null ? "" : "；最后错误：" + fErr));
                        render();
                    }
                });
            }
        }, "batch-tts").start();
    }

    @Override
    protected void onDestroy() {
        stopActiveRecording();
        super.onDestroy();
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
