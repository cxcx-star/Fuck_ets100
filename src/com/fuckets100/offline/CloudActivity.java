package com.fuckets100.offline;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 云端模式：登录 e听说 账号，拉作业列表，下载并解析资源包。 */
public class CloudActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());

    static final class Item {
        CloudApi.Homework homework;
        Paper paper;
        int progress = -1;
        int index = -1;
        String error;

        Item(CloudApi.Homework hw) {
            this.homework = hw;
        }

        String statusLabel() {
            switch (homework.status == null ? "" : homework.status) {
                case "0": return "待完成";
                case "2": return "已完成";
                case "3": return "已过期";
                default: return "作业";
            }
        }
    }

    private static final List<Item> ITEMS = new ArrayList<>();
    private static String baseUrl = CloudApi.CDN_BASE;

    private final List<Item> visible = new ArrayList<>();
    private final List<Button> filterButtons = new ArrayList<>();
    private final List<String> filterKeys = new ArrayList<>();
    private String filter = "all";

    private LinearLayout loginCard;
    private LinearLayout contentCard;
    private EditText phoneInput;
    private EditText passwordInput;
    private android.widget.CheckBox rememberBox;
    private TextView statusText;
    private TextView listHeader;
    private TextView emptyText;
    private ProgressBar progressBar;
    private ListView listView;
    private ItemAdapter adapter;
    private boolean busy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(buildUi());
        String savedPhone = CloudAuth.phone(this);
        String savedPassword = CloudAuth.password(this);
        if (!savedPhone.isEmpty()) phoneInput.setText(savedPhone);
        if (!savedPassword.isEmpty()) {
            passwordInput.setText(savedPassword);
            rememberBox.setChecked(true);
        }
        refreshUi();
        if (CloudAuth.loggedIn(this) && ITEMS.isEmpty()) loadHomework(false);
    }

    // ------------------------------------------------------------------ UI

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

        TextView title = Ui.text(this, "云端读取", 17, getColor(R.color.text_primary));
        Ui.bold(title);
        top.addView(title, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button logout = Ui.button(this, "退出登录", getColor(R.color.divider), getColor(R.color.text_primary));
        logout.setTextSize(12);
        logout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmLogout();
            }
        });
        top.addView(logout);
        root.addView(top);

        statusText = Ui.text(this, "", 11, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams stLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = Ui.dp(this, 3);
        stLp.bottomMargin = Ui.dp(this, 10);
        root.addView(statusText, stLp);

        // 登录卡片
        loginCard = Ui.card(this);
        TextView loginTitle = Ui.text(this, "登录 e听说 账号", 15, getColor(R.color.text_primary));
        Ui.bold(loginTitle);
        loginCard.addView(loginTitle);

        TextView loginHint = Ui.text(this,
                "用你自己的账号向 api.ets100.com 请求作业资源，密码只用于本次登录，不会保存在手机上。",
                11, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams lhLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lhLp.topMargin = Ui.dp(this, 6);
        loginCard.addView(loginHint, lhLp);

        phoneInput = input("手机号", InputType.TYPE_CLASS_PHONE);
        LinearLayout.LayoutParams plp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(this, 12);
        loginCard.addView(phoneInput, plp);

        passwordInput = input("密码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout.LayoutParams pwp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pwp.topMargin = Ui.dp(this, 8);
        loginCard.addView(passwordInput, pwp);

        rememberBox = new android.widget.CheckBox(this);
        rememberBox.setText("记住密码（被官方客户端顶号后自动重新登录）");
        rememberBox.setTextSize(11);
        rememberBox.setTextColor(getColor(R.color.text_secondary));
        LinearLayout.LayoutParams rlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = Ui.dp(this, 6);
        loginCard.addView(rememberBox, rlp);

        Button login = Ui.button(this, "登录并读取作业", getColor(R.color.accent), Color.WHITE);
        LinearLayout.LayoutParams lgLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lgLp.topMargin = Ui.dp(this, 12);
        login.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmAndLogin();
            }
        });
        loginCard.addView(login, lgLp);

        TextView warn = Ui.text(this,
                "注意：同一账号只允许一台设备在线，登录可能把官方客户端挤下线；不要在考试/录音提交时使用。",
                11, getColor(R.color.warn));
        LinearLayout.LayoutParams wLp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wLp.topMargin = Ui.dp(this, 10);
        loginCard.addView(warn, wLp);
        root.addView(loginCard);

        // 已登录后的操作卡片
        contentCard = Ui.card(this);
        LinearLayout btns = Ui.row(this);
        Button refresh = Ui.button(this, "刷新作业列表", getColor(R.color.accent), Color.WHITE);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadHomework(true);
            }
        });
        btns.addView(refresh);
        Button clear = Ui.button(this, "清理缓存", getColor(R.color.divider), getColor(R.color.text_primary));
        LinearLayout.LayoutParams clp = Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(this, 8);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearCache();
            }
        });
        btns.addView(clear, clp);
        contentCard.addView(btns);

        LinearLayout filters = Ui.row(this);
        LinearLayout.LayoutParams flp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = Ui.dp(this, 10);
        addFilterChip(filters, "全部", "all");
        addFilterChip(filters, "待完成", "0");
        addFilterChip(filters, "已完成", "2");
        addFilterChip(filters, "已过期", "3");
        contentCard.addView(filters, flp);

        TextView tip = Ui.text(this, "点作业名下载并解析；点「自动完成」会把整套作业逐题提交到云端（会记分）。", 11,
                getColor(R.color.text_secondary));
        LinearLayout.LayoutParams tlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(this, 8);
        contentCard.addView(tip, tlp);
        root.addView(contentCard);

        listHeader = Ui.text(this, "云端作业", 12, getColor(R.color.text_secondary));
        LinearLayout.LayoutParams lh2 = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lh2.topMargin = Ui.dp(this, 14);
        lh2.bottomMargin = Ui.dp(this, 6);
        root.addView(listHeader, lh2);

        FrameLayout wrap = new FrameLayout(this);
        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setClipToPadding(false);
        listView.setPadding(0, 0, 0, Ui.dp(this, 16));
        adapter = new ItemAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                openItem(position);
            }
        });
        wrap.addView(listView);

        emptyText = Ui.text(this, "登录后会显示账号下的作业", 13, getColor(R.color.text_secondary));
        emptyText.setGravity(Gravity.CENTER);
        wrap.addView(emptyText, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(wrap, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        progressBar = new ProgressBar(this);
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    private EditText input(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(getColor(R.color.text_secondary));
        e.setTextColor(getColor(R.color.text_primary));
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setBackground(Ui.round(this, getColor(R.color.bg), 10, getColor(R.color.divider), 1));
        e.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        return e;
    }

    private void refreshUi() {
        boolean logged = CloudAuth.loggedIn(this);
        loginCard.setVisibility(logged ? View.GONE : View.VISIBLE);
        contentCard.setVisibility(logged ? View.VISIBLE : View.GONE);
        statusText.setText(logged
                ? ("已登录 " + mask(CloudAuth.phone(this)) + " · 只与 api.ets100.com 通信")
                : "未登录 · 需要 e听说 账号才能走云端");
        emptyText.setText(logged
                ? (ITEMS.isEmpty() ? "点上方「刷新作业列表」获取作业" : "这个分类下没有作业")
                : "登录后会显示账号下的作业");
        applyFilter();
    }

    private void addFilterChip(LinearLayout parent, String label, final String key) {
        Button b = Ui.button(this, label, getColor(R.color.divider), getColor(R.color.text_primary));
        b.setTextSize(12);
        b.setPadding(Ui.dp(this, 12), Ui.dp(this, 5), Ui.dp(this, 12), Ui.dp(this, 5));
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                filter = key;
                applyFilter();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        parent.addView(b, lp);
        filterButtons.add(b);
        filterKeys.add(key);
    }

    private void applyFilter() {
        visible.clear();
        for (Item it : ITEMS) {
            if ("all".equals(filter) || filter.equals(it.homework.status)) visible.add(it);
        }
        for (int i = 0; i < filterButtons.size(); i++) {
            Button b = filterButtons.get(i);
            boolean on = filterKeys.get(i).equals(filter);
            b.setBackground(Ui.round(this, on ? getColor(R.color.accent) : getColor(R.color.divider), 12, 0, 0));
            b.setTextColor(on ? Color.WHITE : getColor(R.color.text_primary));
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        if (emptyText != null) {
            emptyText.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (listHeader != null) {
            listHeader.setText(ITEMS.isEmpty() ? "云端作业"
                    : "云端作业 · 共 " + ITEMS.size() + " 个（当前显示 " + visible.size() + "）");
        }
    }

    private String mask(String phone) {
        if (phone == null || phone.length() < 7) return phone == null ? "" : phone;
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    // -------------------------------------------------------------- 登录

    private void confirmAndLogin() {
        new AlertDialog.Builder(this)
                .setTitle("使用云端模式")
                .setMessage("登录会把同一账号的官方客户端挤下线（顶号）。请确认当前没有在 e听说 里录音或提交作业。\n\n"
                        + "密码只发送给 api.ets100.com，不会保存在本机。")
                .setNegativeButton("取消", null)
                .setPositiveButton("继续登录", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        doLogin();
                    }
                })
                .show();
    }

    private void doLogin() {
        if (busy) return;
        final String phone = phoneInput.getText().toString().trim();
        final String password = passwordInput.getText().toString();
        if (phone.isEmpty() || password.isEmpty()) {
            toast("请输入手机号和密码");
            return;
        }
        busy = true;
        progressBar.setVisibility(View.VISIBLE);
        statusText.setText("正在登录…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    String deviceCode = CloudAuth.deviceCode(CloudActivity.this);
                    String token = CloudApi.login(phone, password, deviceCode);
                    String parentId = CloudApi.parentAccountId(token);
                    if (parentId == null || parentId.isEmpty()) throw new Exception("账号下没有找到学生信息");
                    CloudAuth.setPhone(CloudActivity.this, phone);
                    CloudAuth.setToken(CloudActivity.this, token);
                    CloudAuth.setParentId(CloudActivity.this, parentId);
                } catch (Exception e) {
                    error = message(e);
                }
                final String fError = error;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        progressBar.setVisibility(View.GONE);
                        passwordInput.setText("");
                        if (fError != null) {
                            statusText.setText("登录失败");
                            toast(fError);
                            refreshUi();
                            return;
                        }
                        if (rememberBox.isChecked()) {
                            CloudAuth.savePassword(CloudActivity.this, password);
                        } else {
                            CloudAuth.clearPassword(CloudActivity.this);
                        }
                        refreshUi();
                        loadHomework(false);
                    }
                });
            }
        }, "cloud-login").start();
    }

    // ------------------------------------------------------------ 作业列表

    private void loadHomework(final boolean manual) {
        if (busy) return;
        if (!CloudAuth.loggedIn(this)) {
            refreshUi();
            return;
        }
        busy = true;
        progressBar.setVisibility(View.VISIBLE);
        if (manual) listHeader.setText("正在获取作业列表…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    CloudApi.HomeworkList list = fetchList();
                    ITEMS.clear();
                    baseUrl = list.baseUrl;
                    for (int i = 0; i < list.items.size(); i++) {
                        Item it = new Item(list.items.get(i));
                        it.index = i;
                        ITEMS.add(it);
                    }
                } catch (Exception e) {
                    error = message(e);
                }
                final String fError = error;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        progressBar.setVisibility(View.GONE);
                        listHeader.setText("云端作业 · " + ITEMS.size() + " 个");
                        if (fError != null) {
                            toast(fError);
                            statusText.setText("登录可能已失效，可「退出登录」后重新登录");
                        }
                        refreshUi();
                        emptyText.setVisibility(ITEMS.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                });
            }
        }, "cloud-list").start();
    }

    /** 列表接口：先确保 token 可用（被顶号时用保存的密码自动重登），再拉三类作业。 */
    private CloudApi.HomeworkList fetchList() throws Exception {
        String token = CloudSession.ensureToken(this);
        String parentId = CloudAuth.parentId(this);
        try {
            return CloudApi.homeworkList(token, parentId);
        } catch (CloudApi.ApiException e) {
            if (!CloudSession.isExpired(e)) throw e;
            String fresh = CloudSession.relogin(this);
            if (fresh == null) throw e;
            return CloudApi.homeworkList(fresh, CloudAuth.parentId(this));
        }
    }

    // -------------------------------------------------------------- 下载

    private void openItem(int position) {
        if (position < 0 || position >= visible.size()) return;
        Item item = visible.get(position);
        if (item.paper != null) {
            openDetail(item);
            return;
        }
        if (busy) {
            toast("正在处理上一个任务");
            return;
        }
        downloadAndParse(item);
    }

    private void downloadAndParse(final Item item) {
        if (item.homework.contents.isEmpty()) {
            toast("这个作业没有可下载的题型资源");
            return;
        }
        busy = true;
        item.error = null;
        item.progress = 0;
        adapter.notifyDataSetChanged();
        progressBar.setVisibility(View.VISIBLE);

        new Thread(new Runnable() {
            @Override
            public void run() {
                String error = null;
                try {
                    Paper paper = buildPaper(item);
                    item.paper = paper;
                    item.progress = 100;
                } catch (Exception e) {
                    error = message(e);
                    item.error = error;
                    item.progress = -1;
                }
                final String fError = error;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        busy = false;
                        progressBar.setVisibility(View.GONE);
                        adapter.notifyDataSetChanged();
                        if (fError != null) {
                            toast("解析失败：" + fError);
                            return;
                        }
                        openDetail(item);
                    }
                });
            }
        }, "cloud-download").start();
    }

    private Paper buildPaper(Item item) throws Exception {
        File cache = new File(getCacheDir(), "cloud");
        if (!cache.exists() && !cache.mkdirs()) throw new Exception("无法创建缓存目录");

        List<Parser.Pack> packs = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        int total = item.homework.contents.size();
        for (int i = 0; i < total; i++) {
            CloudApi.Content content = item.homework.contents.get(i);
            CloudApi.log("content[" + i + "] group=" + content.groupName + " real_id=" + content.realId);
            String url = CloudApi.zipUrl(baseUrl, content.url);
            String fileName = CloudApi.fileNameOf(url);
            File zip = new File(cache, fileName);
            File dir = new File(cache, fileName + ".d");

            if (!zip.isFile() || zip.length() == 0) {
                final int base = i * 100 / total;
                CloudApi.download(url, zip, new CloudApi.Progress() {
                    @Override
                    public void onProgress(long done, long totalBytes) {
                        if (totalBytes > 0) {
                            final int pct = base + (int) (done * 100 / totalBytes / total);
                            if (pct != item.progress) {
                                item.progress = pct;
                                ui.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        adapter.notifyDataSetChanged();
                                    }
                                });
                            }
                        }
                    }
                });
            }

            File jsonFile = dir.isDirectory() ? CloudZip.findContentJson(dir) : null;
            if (jsonFile == null) {
                deleteRecursively(dir);
                CloudZip.extract(zip, dir);
                jsonFile = CloudZip.findContentJson(dir);
            }
            if (jsonFile == null) continue;

            JSONObject json = new JSONObject(readText(jsonFile));
            Parser.Pack pack = new Parser.Pack();
            pack.content = json;
            pack.infoObj = json.optJSONObject("info");
            pack.type = json.optString("structure_type", "");
            if (pack.infoObj != null) {
                String stid = pack.infoObj.optString("stid", "").trim();
                if (stid.isEmpty()) stid = pack.infoObj.optString("real_id", "").trim();
                try {
                    pack.stid = Long.parseLong(stid);
                } catch (Exception ignored) {
                    pack.stid = 0;
                }
            }
            pack.dir = null;
            pack.entityId = content.realId;
            packs.add(pack);
            titles.add(content.groupName);
        }
        if (packs.isEmpty()) throw new Exception("资源包里没有找到 content.json");

        Paper paper = new Paper();
        paper.title = item.homework.name;
        paper.region = "云端";
        paper.timeMs = System.currentTimeMillis();
        Parser.parseCloud(paper, packs, titles);
        if (paper.sections.isEmpty()) throw new Exception(paper.error == null ? "没有解析到题目" : paper.error);
        return paper;
    }

    private void openDetail(Item item) {
        int index = item.index >= 0 ? item.index : ITEMS.indexOf(item);
        List<Paper> store = Repo.get().cloudPapers;
        while (store.size() <= index) store.add(null);
        store.set(index, item.paper);
        Intent i = new Intent(this, DetailActivity.class);
        i.putExtra(DetailActivity.EXTRA_INDEX, index);
        i.putExtra(DetailActivity.EXTRA_CLOUD, true);
        startActivity(i);
    }

    // ---------------------------------------------------------- 自动完成

    static CloudApi.Homework homeworkAt(int index) {
        if (index < 0 || index >= ITEMS.size()) return null;
        return ITEMS.get(index).homework;
    }

    // -------------------------------------------------------------- 杂项

    private void clearCache() {
        File cache = new File(getCacheDir(), "cloud");
        deleteRecursively(cache);
        for (Item item : ITEMS) {
            item.paper = null;
            item.progress = -1;
            item.error = null;
        }
        Repo.get().cloudPapers.clear();
        adapter.notifyDataSetChanged();
        toast("已清理云端缓存");
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出登录")
                .setMessage("只是清除本机保存的 token，不影响你的 e听说 账号。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        CloudAuth.logout(CloudActivity.this);
                        ITEMS.clear();
                        Repo.get().cloudPapers.clear();
                        refreshUi();
                        listHeader.setText("云端作业");
                    }
                })
                .show();
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursively(c);
        }
        f.delete();
    }

    private static String readText(File f) throws Exception {
        InputStream in = new FileInputStream(f);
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

    private static String message(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------- adapter

    private final class ItemAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return visible.size();
        }

        @Override
        public Object getItem(int position) {
            return visible.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout wrapper;
            if (convertView instanceof LinearLayout) {
                wrapper = (LinearLayout) convertView;
            } else {
                wrapper = Ui.column(CloudActivity.this);
                wrapper.setPadding(0, 0, 0, Ui.dp(CloudActivity.this, 10));
                LinearLayout card = Ui.column(CloudActivity.this);
                card.setBackground(Ui.round(CloudActivity.this, getColor(R.color.card), 14,
                        getColor(R.color.divider), 1));
                card.setPadding(Ui.dp(CloudActivity.this, 14), Ui.dp(CloudActivity.this, 12),
                        Ui.dp(CloudActivity.this, 14), Ui.dp(CloudActivity.this, 12));
                wrapper.addView(card, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout card = (LinearLayout) wrapper.getChildAt(0);
            card.removeAllViews();

            Item item = visible.get(position);
            LinearLayout top = Ui.row(CloudActivity.this);
            TextView name = Ui.text(CloudActivity.this, item.homework.name, 15, getColor(R.color.text_primary));
            Ui.bold(name);
            top.addView(name, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView state = Ui.text(CloudActivity.this, stateText(item), 11,
                    item.error != null ? getColor(R.color.err)
                            : (item.paper != null ? getColor(R.color.ok) : getColor(R.color.text_secondary)));
            top.addView(state);
            card.addView(top);

            StringBuilder groups = new StringBuilder();
            for (CloudApi.Content c : item.homework.contents) {
                if (groups.length() > 0) groups.append(" · ");
                groups.append(c.groupName.isEmpty() ? "未命名题型" : c.groupName);
            }
            TextView meta = Ui.text(CloudActivity.this,
                    item.statusLabel() + " · " + item.homework.contents.size() + " 个题型"
                            + (groups.length() > 0 ? "：" + groups : ""),
                    11, getColor(R.color.text_secondary));
            LinearLayout.LayoutParams mlp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = Ui.dp(CloudActivity.this, 6);
            card.addView(meta, mlp);

            if (item.paper != null) {
                TextView parsed = Ui.text(CloudActivity.this,
                        "已解析 " + item.paper.sections.size() + " 个大题 · " + item.paper.questionCount() + " 题",
                        11, getColor(R.color.text_secondary));
                LinearLayout.LayoutParams plp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                plp.topMargin = Ui.dp(CloudActivity.this, 4);
                card.addView(parsed, plp);
            }
            final int pos = position;
            Button view = Ui.button(CloudActivity.this, "查看答案", getColor(R.color.accent), Color.WHITE);
            view.setTextSize(12);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = Ui.dp(CloudActivity.this, 8);
            view.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (pos >= 0 && pos < visible.size()) openItem(pos);
                }
            });
            card.addView(view, alp);

            if (item.error != null) {
                TextView err = Ui.text(CloudActivity.this, "失败：" + item.error, 11, getColor(R.color.err));
                LinearLayout.LayoutParams elp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                elp.topMargin = Ui.dp(CloudActivity.this, 4);
                card.addView(err, elp);
            }
            return wrapper;
        }
    }

    private String stateText(Item item) {
        if (item.progress >= 0 && item.progress < 100) return "下载中 " + item.progress + "%";
        if (item.error != null) return "失败";
        if (item.paper != null) return "已解析";
        return "点击下载";
    }
}
