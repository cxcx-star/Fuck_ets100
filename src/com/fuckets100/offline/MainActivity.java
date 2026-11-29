package com.fuckets100.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import rikka.shizuku.Shizuku;

/** 首页：Shizuku 状态 + 扫描本地试卷列表。 */
public class MainActivity extends Activity {

    private static final int REQ_SHIZUKU = 4211;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Paper> papers = new ArrayList<>();

    private TextView statusTitle;
    private TextView statusDetail;
    private View statusDot;
    private Button authButton;
    private Button refreshButton;
    private Button scanButton;
    private ProgressBar progress;
    private ListView listView;
    private TextView emptyView;
    private TextView listHeader;

    private PaperAdapter adapter;
    private boolean busy;
    private boolean scanning;
    private boolean autoScanTried;
    private boolean directAvailable;
    private boolean directChecked;

    private final Shizuku.OnBinderReceivedListener binderReceivedListener =
            new Shizuku.OnBinderReceivedListener() {
                @Override
                public void onBinderReceived() {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            refreshStatus();
                        }
                    });
                }
            };

    private final Shizuku.OnBinderDeadListener binderDeadListener = new Shizuku.OnBinderDeadListener() {
        @Override
        public void onBinderDead() {
            ui.post(new Runnable() {
                @Override
                public void run() {
                    refreshStatus();
                }
            });
        }
    };

    private final Shizuku.OnRequestPermissionResultListener permissionListener =
            new Shizuku.OnRequestPermissionResultListener() {
                @Override
                public void onRequestPermissionResult(int requestCode, int grantResult) {
                    if (requestCode == REQ_SHIZUKU) {
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                refreshStatus();
                                if (ShizukuShell.granted()) startScan();
                            }
                        });
                    }
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        try {
            Shizuku.addRequestPermissionResultListener(permissionListener);
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
        } catch (Throwable ignored) {
        }
        refreshStatus();
        checkDirect();
        showLastCrash();
        if (App.lastRunUnclean && App.readCrash(this) == null) {
            toast("上次运行被异常结束（没有 Java 堆栈，可能是被系统或 Shizuku 杀掉）");
        }
    }

    private void showLastCrash() {
        final String crash = App.readCrash(this);
        if (crash == null || crash.trim().isEmpty()) return;
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        TextView body = Ui.text(this, crash, 11, getColor(R.color.text_primary));
        body.setTextIsSelectable(true);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        scroll.addView(body);
        new AlertDialog.Builder(this)
                .setTitle("上次运行的崩溃日志")
                .setView(scroll)
                .setPositiveButton("复制", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("crash", crash));
                        toast("已复制");
                    }
                })
                .setNegativeButton("关闭", null)
                .setNeutralButton("清除", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        App.clearCrash(MainActivity.this);
                    }
                })
                .show();
    }

    /** 如果系统允许直接读 /Android/data（旧系统或已 root），就不必依赖 Shizuku。 */
    private void checkDirect() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    ok = !new DirectSource().listDirs().isEmpty();
                } catch (Throwable ignored) {
                }
                final boolean f = ok;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        directAvailable = f;
                        directChecked = true;
                        refreshStatus();
                    }
                });
            }
        }, "direct-check").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    @Override
    protected void onDestroy() {
        try {
            Shizuku.removeRequestPermissionResultListener(permissionListener);
            Shizuku.removeBinderReceivedListener(binderReceivedListener);
            Shizuku.removeBinderDeadListener(binderDeadListener);
        } catch (Throwable ignored) {
        }
        App.clearMarker(this);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(getColor(R.color.bg));
        int pad = Ui.dp(this, 16);
        root.setPadding(pad, Ui.dp(this, 14), pad, 0);

        TextView title = Ui.text(this, "ETS100 答案离线版", 22, getColor(R.color.text_primary));
        Ui.bold(title);
        root.addView(title);

        TextView subtitle = Ui.text(this, "本地读取只走 Shizuku、不联网；云端模式只连 e听说 官方接口", 12,
                getColor(R.color.text_secondary));
        LinearLayout.LayoutParams subLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Ui.dp(this, 4);
        root.addView(subtitle, subLp);

        root.addView(Ui.space(this, 12));

        // 状态卡片
        LinearLayout statusCard = Ui.card(this);
        LinearLayout statusRow = Ui.row(this);
        statusDot = new View(this);
        LinearLayout.LayoutParams dotLp = Ui.lp(Ui.dp(this, 9), Ui.dp(this, 9));
        dotLp.rightMargin = Ui.dp(this, 8);
        statusDot.setBackground(dot(getColor(R.color.warn)));
        statusRow.addView(statusDot, dotLp);
        statusTitle = Ui.text(this, "检查中…", 15, getColor(R.color.text_primary));
        Ui.bold(statusTitle);
        statusRow.addView(statusTitle);
        statusCard.addView(statusRow);

        statusDetail = Ui.text(this, "", 12, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams detailLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        detailLp.topMargin = Ui.dp(this, 6);
        statusCard.addView(statusDetail, detailLp);

        LinearLayout buttonRow = Ui.row(this);
        LinearLayout.LayoutParams brLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = Ui.dp(this, 12);
        authButton = Ui.button(this, "授权 Shizuku", getColor(R.color.accent), Color.WHITE);
        authButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onAuthClick();
            }
        });
        buttonRow.addView(authButton);
        refreshButton = Ui.button(this, "刷新状态", getColor(R.color.divider), getColor(R.color.text_primary));
        LinearLayout.LayoutParams rbLp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rbLp.leftMargin = Ui.dp(this, 8);
        refreshButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshStatus();
            }
        });
        buttonRow.addView(refreshButton, rbLp);
        Button helpButton = Ui.button(this, "使用说明", getColor(R.color.divider), getColor(R.color.text_primary));
        LinearLayout.LayoutParams hbLp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hbLp.leftMargin = Ui.dp(this, 8);
        helpButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHelp();
            }
        });
        buttonRow.addView(helpButton, hbLp);
        statusCard.addView(buttonRow, brLp);
        root.addView(statusCard);

        // 目录
        TextView path = Ui.text(this, "数据目录  " + EtsPaths.ROOT, 10, getColor(R.color.text_secondary));
        path.setSingleLine(false);
        LinearLayout.LayoutParams pathLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pathLp.topMargin = Ui.dp(this, 10);
        pathLp.leftMargin = Ui.dp(this, 4);
        root.addView(path, pathLp);

        // 扫描按钮
        LinearLayout scanRow = Ui.row(this);
        LinearLayout.LayoutParams scanRowLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        scanRowLp.topMargin = Ui.dp(this, 12);
        scanButton = Ui.button(this, "扫描本地试卷", getColor(R.color.accent), Color.WHITE);
        scanButton.setTextSize(15);
        scanButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startScan();
            }
        });
        scanRow.addView(scanButton, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0));
        progress = new ProgressBar(this);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pgLp = Ui.lp(Ui.dp(this, 28), Ui.dp(this, 28));
        pgLp.leftMargin = Ui.dp(this, 12);
        scanRow.addView(progress, pgLp);
        root.addView(scanRow, scanRowLp);

        LinearLayout cloudRow = Ui.row(this);
        Button cloudBtn = Ui.button(this, "云端读取（需要 e听说 账号）", getColor(R.color.card),
                getColor(R.color.text_primary));
        cloudBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, CloudActivity.class));
            }
        });
        cloudRow.addView(cloudBtn, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams cloudLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        cloudLp.topMargin = Ui.dp(this, 8);
        root.addView(cloudRow, cloudLp);

        listHeader = Ui.text(this, "试卷列表", 12, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams lhLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lhLp.topMargin = Ui.dp(this, 16);
        lhLp.bottomMargin = Ui.dp(this, 6);
        root.addView(listHeader, lhLp);

        FrameLayout listWrap = new FrameLayout(this);
        LinearLayout.LayoutParams listWrapLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setClipToPadding(false);
        listView.setPadding(0, 0, 0, Ui.dp(this, 16));
        adapter = new PaperAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                openPaper(position);
            }
        });
        listWrap.addView(listView);

        emptyView = Ui.text(this, "还没有扫描到试卷\n\n先在 e听说 里打开/下载一次听力作业，\n再回来点“扫描本地试卷”", 13,
                getColor(R.color.text_secondary));
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        listWrap.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(listWrap, listWrapLp);

        return root;
    }

    private GradientDrawable dot(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    // -------------------------------------------------------------- status

    private void refreshStatus() {
        try {
            refreshStatusInner();
        } catch (Throwable t) {
            try {
                statusTitle.setText("状态检查失败");
                statusDetail.setText(BuildInfo.describe(t));
            } catch (Throwable ignored) {
            }
        }
    }

    private void refreshStatusInner() {
        boolean shizukuAlive = ShizukuShell.available();
        boolean granted = ShizukuShell.granted();

        if (directAvailable) {
            setStatus(getColor(R.color.ok), "直读模式可用",
                    "系统允许直接读取 e听说 目录，无需 Shizuku");
            authButton.setVisibility(View.GONE);
            refreshButton.setText("刷新状态");
            scanButton.setEnabled(!busy);
            if (papers.isEmpty() && !scanning && !autoScanTried) startScan();
            return;
        }

        if (granted) {
            setStatus(getColor(R.color.ok), "Shizuku 已连接",
                    "服务版本 " + ShizukuShell.version() + " · 将以 shell 身份读取 e听说 目录");
            authButton.setText("已授权");
            authButton.setEnabled(false);
            authButton.setBackground(Ui.round(this, getColor(R.color.divider), 12, 0, 0));
            authButton.setTextColor(getColor(R.color.text_secondary));
            scanButton.setEnabled(!busy);
            if (papers.isEmpty() && !scanning && !autoScanTried) startScan();
        } else if (shizukuAlive) {
            setStatus(getColor(R.color.warn), "等待 Shizuku 授权",
                    "点左侧「授权 Shizuku」，在 Shizuku 弹窗里选择“允许”");
            resetAuthButton("授权 Shizuku");
        } else {
            setStatus(getColor(R.color.err), "Shizuku 未连接",
                    "没收到 Shizuku 的 binder。请确认 Shizuku 服务已启动（无线调试或 ADB 启动），"
                            + "然后回到本页会自动连接；已启动仍连不上就点“打开 Shizuku”看一眼");
            resetAuthButton("打开 Shizuku");
        }
    }

    private void resetAuthButton(String text) {
        authButton.setText(text);
        authButton.setEnabled(true);
        authButton.setBackground(Ui.round(this, getColor(R.color.accent), 12, 0, 0));
        authButton.setTextColor(Color.WHITE);
        scanButton.setEnabled(!busy);
    }

    private void setStatus(int color, String title, String detail) {
        statusDot.setBackground(dot(color));
        statusTitle.setText(title);
        statusDetail.setText(detail);
    }

    private void onAuthClick() {
        if (!ShizukuShell.available()) {
            openApp(EtsPaths.SHIZUKU_PACKAGE, "没有找到 Shizuku，请先安装");
            return;
        }
        try {
            ShizukuShell.requestPermission(REQ_SHIZUKU);
        } catch (Throwable t) {
            toast("申请授权失败：" + t.getClass().getSimpleName() + " " + t.getMessage());
        }
    }

    private void openApp(String pkg, String fallback) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) {
                toast(fallback);
                return;
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast(fallback);
        }
    }

    private void showHelp() {
        String text = "1. 安装并启动 Shizuku（用无线调试或电脑 ADB 启动服务），保持 Shizuku 在后台运行。\n\n"
                + "2. 在本页点“授权 Shizuku”，在 Shizuku 弹出的窗口选择“允许”。\n\n"
                + "3. 打开 e听说，进入任意一次听力作业并让它下载完成（本地会生成 resource 目录）。\n\n"
                + "4. 回到本页点“扫描本地试卷”，列表里出现试卷后点开即可看到答案。\n\n"
                + "连不上 Shizuku 时：先确认 Shizuku 服务在运行；仍不行就强行停止本应用再打开"
                + "（新的进程启动时 Shizuku 会重新下发 binder），或者重启一次 Shizuku 服务。\n\n"
                + "云端模式：首页点「云端读取」，用你自己的 e听说 账号登录后拉取作业并解析，\n"
                + "只与 api.ets100.com 通信；登录可能把官方客户端挤下线，做题前别登。\n\n"
                + "说明：本地模式的解析全在手机上完成，不需要联网。";
        new AlertDialog.Builder(this)
                .setTitle("使用说明")
                .setMessage(text)
                .setPositiveButton("知道了", null)
                .setNeutralButton("运行自检", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        runSelfTest();
                    }
                })
                .show();
    }

    // ---------------------------------------------------------------- scan

    private void startScan() {
        autoScanTried = true;
        if (busy) return;
        if (!ShizukuShell.granted()) {
            toast("先完成 Shizuku 授权（或点“打开 Shizuku”启动服务）");
            refreshStatus();
            return;
        }
        busy = true;
        scanning = true;
        try {
            progress.setVisibility(View.VISIBLE);
            scanButton.setEnabled(false);
            listHeader.setText("正在扫描…");
        } catch (Throwable ignored) {
        }
        final Source source = directAvailable ? new DirectSource() : new ShellSource();
        Repo.get().source = source;
        Repo.get().sourceLabel = source.label();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                List<Paper> result = new ArrayList<>();
                try {
                    result = Scanner.scan(source);
                } catch (Throwable t) {
                    error = BuildInfo.describe(t);
                }
                final String fError = error;
                final List<Paper> fResult = result;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            applyScanResult(fError, fResult);
                        } catch (Throwable t) {
                            busy = false;
                            scanning = false;
                            progress.setVisibility(View.GONE);
                            scanButton.setEnabled(true);
                            listHeader.setText("界面更新失败");
                            emptyView.setText("界面更新失败：\n" + BuildInfo.describe(t));
                            emptyView.setVisibility(View.VISIBLE);
                        }
                    }
                });
            }
        }, "scan").start();
    }

    private void applyScanResult(String error, List<Paper> result) {
        busy = false;
        scanning = false;
        progress.setVisibility(View.GONE);
        scanButton.setEnabled(true);
        if (error != null) {
            listHeader.setText("扫描失败");
            emptyView.setText("扫描失败：\n" + error);
            emptyView.setVisibility(papers.isEmpty() ? View.VISIBLE : View.GONE);
            Repo.get().lastError = error;
            toast("扫描失败：" + firstLine(error));
            return;
        }
        papers.clear();
        papers.addAll(result);
        Repo.get().papers = papers;
        adapter.notifyDataSetChanged();
        listHeader.setText("试卷列表 · 共 " + papers.size() + " 套（最新在上）");
        emptyView.setVisibility(papers.isEmpty() ? View.VISIBLE : View.GONE);
        if (papers.isEmpty()) {
            emptyView.setText("没有找到试卷\n\n先在 e听说 里打开一次听力作业，\n下载完成后再点“扫描本地试卷”");
        }
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    /** 自检：把 Shizuku 状态、shell 是否可用、目录能否列出一次性跑出来，方便排查。 */
    private void runSelfTest() {
        toast("正在自检…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder sb = new StringBuilder();
                sb.append("app=").append(BuildInfo.VERSION)
                        .append(" sdk=").append(android.os.Build.VERSION.SDK_INT)
                        .append(" device=").append(android.os.Build.MODEL).append('\n');
                try {
                    sb.append("shizukuAlive=").append(ShizukuShell.available())
                            .append(" granted=").append(ShizukuShell.granted())
                            .append(" version=").append(ShizukuShell.version()).append('\n');
                } catch (Throwable t) {
                    sb.append("shizukuState=ERROR ").append(BuildInfo.describe(t)).append('\n');
                }
                try {
                    ShizukuShell.Result r = ShizukuShell.exec("echo self-test-ok; id");
                    sb.append("shell rc=").append(r.code).append(" out=")
                            .append(r.out.trim().replace('\n', ' ')).append('\n');
                } catch (Throwable t) {
                    sb.append("shell=ERROR ").append(BuildInfo.describe(t)).append('\n');
                }
                try {
                    ShizukuShell.Result r = ShizukuShell.exec(
                            "cd '" + EtsPaths.RESOURCE + "' 2>/dev/null && ls -1 | head -20 || echo NO_DIR");
                    sb.append("list rc=").append(r.code).append('\n').append(r.out.trim()).append('\n');
                } catch (Throwable t) {
                    sb.append("list=ERROR ").append(BuildInfo.describe(t)).append('\n');
                }
                try {
                    Source src = new ShellSource();
                    int n = src.listDirs().size();
                    sb.append("directories=").append(n).append('\n');
                } catch (Throwable t) {
                    sb.append("listDirs=ERROR ").append(BuildInfo.describe(t)).append('\n');
                }
                final String report = sb.toString();
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        showTextDialog("自检结果", report);
                    }
                });
            }
        }, "selftest").start();
    }

    private void showTextDialog(String title, final String text) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        TextView body = Ui.text(this, text, 11, getColor(R.color.text_primary));
        body.setTextIsSelectable(true);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        scroll.addView(body);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("复制", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("report", text));
                        toast("已复制");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void openPaper(int index) {
        Paper paper = papers.get(index);
        if (paper == null) return;
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra(DetailActivity.EXTRA_INDEX, index);
        startActivity(i);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------- adapter

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

    private final class PaperAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return papers.size();
        }

        @Override
        public Object getItem(int position) {
            return papers.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            try {
                return buildRow(position, convertView);
            } catch (Throwable t) {
                TextView tv = Ui.text(MainActivity.this, "列表渲染失败：" + BuildInfo.describe(t), 12,
                        getColor(R.color.err));
                tv.setPadding(Ui.dp(MainActivity.this, 14), Ui.dp(MainActivity.this, 12),
                        Ui.dp(MainActivity.this, 14), Ui.dp(MainActivity.this, 12));
                return tv;
            }
        }

        private View buildRow(int position, View convertView) {
            LinearLayout wrapper;
            if (convertView instanceof LinearLayout) {
                wrapper = (LinearLayout) convertView;
            } else {
                wrapper = Ui.column(MainActivity.this);
                wrapper.setPadding(0, 0, 0, Ui.dp(MainActivity.this, 10));
                LinearLayout card = Ui.column(MainActivity.this);
                card.setBackground(Ui.round(MainActivity.this, getColor(R.color.card), 14,
                        getColor(R.color.divider), 1));
                card.setPadding(Ui.dp(MainActivity.this, 14), Ui.dp(MainActivity.this, 12),
                        Ui.dp(MainActivity.this, 14), Ui.dp(MainActivity.this, 12));
                wrapper.addView(card, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout item = (LinearLayout) wrapper.getChildAt(0);
            item.removeAllViews();
            Paper p = papers.get(position);

            LinearLayout top = Ui.row(MainActivity.this);
            TextView title = Ui.text(MainActivity.this, p.title, 16, getColor(R.color.text_primary));
            Ui.bold(title);
            top.addView(title, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView time = Ui.text(MainActivity.this, timeFormat.format(new Date(p.timeMs)), 11,
                    getColor(R.color.text_secondary));
            top.addView(time);
            item.addView(top);

            String meta = p.dirs.size() + " 个资源包";
            if (p.loaded && !p.sections.isEmpty()) {
                meta += " · " + p.sections.size() + " 个大题 · " + p.questionCount() + " 题";
            } else if (p.error != null) {
                meta += " · " + p.error;
            } else {
                meta += " · 点击解析答案";
            }
            TextView metaView = Ui.text(MainActivity.this, meta, 12,
                    p.error != null ? getColor(R.color.warn) : getColor(R.color.text_secondary));
            LinearLayout.LayoutParams metaLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            metaLp.topMargin = Ui.dp(MainActivity.this, 6);
            item.addView(metaView, metaLp);
            return wrapper;
        }
    }
}
