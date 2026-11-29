package com.fuckets100.offline;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** 扫描 resource 目录、按下载时间分组、并按需解析某一组试卷。 */
public final class Scanner {

    /** 相邻两个资源包的修改时间差在这个范围内，视为同一套试卷。 */
    private static final long GROUP_THRESHOLD_MS = 2500L;

    private Scanner() {}

    public static List<Paper> scan(Source src) throws Exception {
        List<DirInfo> all = src.listDirs();
        List<DirInfo> content = new ArrayList<>();
        for (DirInfo d : all) {
            if (d.hasContent) content.add(d);
        }
        if (content.isEmpty()) {
            throw new IOException("在 resource/ 里没找到试卷（没有 content.json），请先在 e听说 里下载一次作业");
        }
        Collections.sort(content, new Comparator<DirInfo>() {
            @Override
            public int compare(DirInfo a, DirInfo b) {
                return Long.compare(b.mtime, a.mtime);
            }
        });
        List<List<DirInfo>> groups = groupByTime(content);
        int total = groups.size();
        List<Paper> papers = new ArrayList<>();
        for (int i = 0; i < groups.size(); i++) {
            List<DirInfo> group = groups.get(i);
            Paper p = new Paper();
            p.timeMs = group.get(0).mtime;
            p.region = guessRegion(group.size());
            p.title = p.region + " #" + (total - i);
            for (DirInfo d : group) p.dirs.add(d.name);
            papers.add(p);
        }
        Repo.get().dirs = all;
        return papers;
    }

    /** 用资源包数量猜地区，只用于列表展示（不碰 Parser，避免解析器类初始化失败连带列表）。 */
    private static String guessRegion(int folderCount) {
        switch (folderCount) {
            case 3: return "广东高中";
            case 7: return "广东初中";
            case 10: return "北京初中";
            case 13: return "北京高中";
            default: return "通用练习";
        }
    }

    private static List<List<DirInfo>> groupByTime(List<DirInfo> sorted) {
        List<List<DirInfo>> groups = new ArrayList<>();
        List<DirInfo> current = null;
        for (DirInfo d : sorted) {
            if (current == null
                    || Math.abs(current.get(current.size() - 1).mtime - d.mtime) > GROUP_THRESHOLD_MS) {
                current = new ArrayList<>();
                groups.add(current);
            }
            current.add(d);
        }
        return groups;
    }

    /** 解析一套试卷的全部资源包。 */
    public static void load(Paper paper, Source src) throws Exception {
        List<Parser.Pack> packs = new ArrayList<>();
        java.util.Map<String, DirInfo> byName = new java.util.HashMap<>();
        for (DirInfo d : Repo.get().dirs) byName.put(d.name, d);
        for (int i = 0; i < paper.dirs.size(); i++) {
            String dir = paper.dirs.get(i);
            Parser.Pack pack = new Parser.Pack();
            pack.index = i;
            pack.dir = byName.get(dir);
            Map<String, String> files;
            try {
                files = src.readPack(dir);
            } catch (Exception e) {
                continue;
            }
            String content = files.get("content.json");
            if (content == null) continue;
            try {
                pack.content = new JSONObject(content);
            } catch (Exception e) {
                continue;
            }
            pack.infoObj = pack.content.optJSONObject("info");
            pack.type = pack.content.optString("structure_type", "");
            String info = files.get("info.json");
            if (info != null) {
                try {
                    pack.infoJson = new JSONObject(info);
                } catch (Exception ignored) {
                }
            }
            String res = files.get("res.json");
            if (res != null) {
                try {
                    pack.res = new JSONObject(res);
                } catch (Exception ignored) {
                }
            }
            pack.stid = readStid(pack.infoObj);
            if (pack.stid <= 0) pack.stid = readStid(pack.infoJson);
            packs.add(pack);
        }
        if (packs.isEmpty()) {
            paper.error = "这套试卷的资源包读不出来（content.json 缺失或损坏）";
            return;
        }
        List<Parser.TplEntry> template = findTemplate(packs, src, paper.timeMs);
        Parser.parse(paper, packs, template);
    }

    private static long readStid(JSONObject info) {
        if (info == null) return 0;
        Object v = info.opt("stid");
        if (v == null) return 0;
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /** 优先用同组资源包里的 res.json，其次找时间最接近的“纯配置包”。 */
    private static List<Parser.TplEntry> findTemplate(List<Parser.Pack> packs, Source src, long groupTime) {
        JSONObject res = null;
        for (Parser.Pack p : packs) {
            if (p.res != null) {
                res = p.res;
                break;
            }
        }
        if (res == null) {
            DirInfo best = null;
            long bestDelta = Long.MAX_VALUE;
            for (DirInfo d : Repo.get().dirs) {
                if (!d.hasRes || d.hasContent) continue;
                long delta = Math.abs(d.mtime - groupTime);
                if (delta <= 180000L && delta < bestDelta) {
                    best = d;
                    bestDelta = delta;
                }
            }
            if (best != null) {
                try {
                    String text = src.read(best.name, "res.json");
                    if (text != null) res = new JSONObject(text);
                } catch (Exception ignored) {
                }
            }
        }
        return Parser.readTemplate(res);
    }
}
