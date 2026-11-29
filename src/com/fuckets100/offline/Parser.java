package com.fuckets100.offline;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ETS100 content.json 解析器（纯 Java，无网络、无原生库）。
 *
 * 规则来自仓库 ets读取/ets100答案解析方法.md 与 本地模式读取逻辑.md：
 * 按 structure_type 提取题干/答案/选项/原文，按地区决定题型标题与顺序。
 */
final class Parser {

    static final String REGION_GD_HIGH = "广东高中";
    static final String REGION_GD_JUNIOR = "广东初中";
    static final String REGION_BJ_JUNIOR = "北京初中";
    static final String REGION_BJ_HIGH = "北京高中";
    static final String REGION_GENERIC = "通用练习";

    static final String T_ROLE = "collector.role";
    static final String T_PICTURE = "collector.picture";
    static final String T_READ = "collector.read";
    static final String T_3Q5A = "collector.3q5a";
    static final String T_CHOOSE = "collector.choose";
    static final String T_FILL = "collector.fill";
    static final String T_DIALOGUE = "collector.dialogue";

    private static final String[] ORDER_GD_HIGH = {"模仿朗读", "3问5答"};
    private static final String[] ORDER_GD_JUNIOR = {"模仿朗读", "听选信息", "回答问题", "信息转述", "询问信息"};
    private static final String[] ORDER_BJ_JUNIOR = {"听后选择", "听后回答", "听后转述", "短文朗读"};
    private static final String[] ORDER_BJ_HIGH = {"听后选择", "听后记录", "听后转述", "回答问题", "短文朗读"};

    private Parser() {}

    // ---------------------------------------------------------------- packs

    static final class Pack {
        DirInfo dir;
        JSONObject content;
        JSONObject infoObj;
        JSONObject infoJson;
        JSONObject res;
        /** 云端的 real_id（优先于 content.json 的 stid）。 */
        String entityId = "";
        String type = "";
        long stid;
        int index;

        boolean ok() {
            return content != null && infoObj != null;
        }
    }

    static final class Part {
        String title = "";
        String type = "";
        int order = Integer.MAX_VALUE;
        final List<Question> questions = new ArrayList<>();
        String original = "";
        String entityId = "";
    }

    static final class TplEntry {
        int st = -1;
        String title = "";
        String collect = "";
        int order = Integer.MAX_VALUE;
        final List<Integer> numbers = new ArrayList<>();
    }

    /** 答案解析入口：packs 已是同一组（同一套试卷）的资源包。 */
    static void parse(Paper paper, List<Pack> packs, List<TplEntry> template) {
        sortByStid(packs);
        if (packs.isEmpty()) {
            paper.error = "没有可解析的资源包";
            return;
        }
        String region = detectRegion(packs);
        if (!region.equals(paper.region) && paper.title.startsWith(paper.region)) {
            paper.title = region + paper.title.substring(paper.region.length());
        }
        paper.region = region;

        List<TplEntry> matched = matchTemplate(packs, template);

        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < packs.size(); i++) {
            Pack pk = packs.get(i);
            if (!pk.ok()) continue;
            TplEntry tpl = null;
            if (matched != null) {
                int idx = orderOfPack(packs, pk);
                if (idx >= 0 && idx < matched.size()) tpl = matched.get(idx);
            }
            Part part = buildPart(pk, region, tpl);
            if (part == null) continue;
            parts.add(part);
        }

        assemble(paper, parts, region, true);
        paper.loaded = true;
        applyPaperScore(paper, packs);
        if (paper.sections.isEmpty()) paper.error = "未解析到题目，可能是暂不支持的新题型";
    }

    /** 同一套试卷里，resource 文件夹按 stid 从小到大才是官方题目顺序。 */
    private static void sortByStid(List<Pack> packs) {
        boolean usable = true;
        for (Pack p : packs) {
            if (!p.ok() || p.stid <= 0) {
                usable = false;
                break;
            }
        }
        if (usable) {
            Collections.sort(packs, new Comparator<Pack>() {
                @Override
                public int compare(Pack a, Pack b) {
                    return Long.compare(a.stid, b.stid);
                }
            });
            return;
        }
        // 没有 stid 时退回“按下载时间从早到晚”，下载顺序 通常就是 st1..stN
        Collections.sort(packs, new Comparator<Pack>() {
            @Override
            public int compare(Pack a, Pack b) {
                return Long.compare(a.dir == null ? 0 : a.dir.mtime, b.dir == null ? 0 : b.dir.mtime);
            }
        });
    }

    /** res.json 里的 set_score 是官方卷面分，自动完成按它算得分率。 */
    private static void applyPaperScore(Paper paper, List<Pack> packs) {
        for (Pack pk : packs) {
            if (pk.res == null) continue;
            String score = pk.res.optString("set_score", "").trim();
            if (score.isEmpty()) continue;
            try {
                double v = Double.parseDouble(score);
                if (v > 0) {
                    paper.totalScore = v;
                    return;
                }
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private static int orderOfPack(List<Pack> packs, Pack pk) {
        for (int i = 0; i < packs.size(); i++) if (packs.get(i) == pk) return i;
        return -1;
    }

    /** 云端模式：每个 zip 直接对应一个题型，标题用接口里的 group_name。 */
    static void parseCloud(Paper paper, List<Pack> packs, List<String> titles) {
        paper.region = "云端";
        List<Part> parts = new ArrayList<>();
        for (int i = 0; i < packs.size(); i++) {
            Pack pk = packs.get(i);
            if (!pk.ok()) continue;
            Part part = buildPart(pk, REGION_GENERIC, null);
            if (part == null) continue;
            if (titles != null && i < titles.size()) {
                String t = titles.get(i);
                if (t != null && !t.trim().isEmpty()) part.title = t.trim();
            }
            part.order = i;
            parts.add(part);
        }
        // 云端模式不合并同标题的大题：每个 zip 自带 real_id，合并会把它们混成一个 entity
        assemble(paper, parts, REGION_GENERIC, false);
        paper.loaded = true;
        applyPaperScore(paper, packs);
        if (paper.sections.isEmpty()) paper.error = "没有解析到题目";
    }

    // --------------------------------------------------------------- region

    static String detectRegion(List<Pack> packs) {
        boolean bjFill = false, bjDialogue = false, hasChoose = false;
        int role = 0, picture = 0;
        boolean gdHigh = false;
        for (Pack pk : packs) {
            if (!pk.ok()) continue;
            switch (pk.type) {
                case T_CHOOSE:
                    if (arrayLength(pk.infoObj, "xtlist") > 0) hasChoose = true;
                    break;
                case T_FILL:
                    if (arrayLength(pk.infoObj, "std") > 0) bjFill = true;
                    break;
                case T_DIALOGUE:
                    if (arrayLength(pk.infoObj, "question") > 0) bjDialogue = true;
                    break;
                case T_ROLE:
                    role++;
                    break;
                case T_PICTURE:
                    picture++;
                    break;
                case T_3Q5A:
                    gdHigh = true;
                    break;
                default:
                    break;
            }
        }
        int count = packs.size();
        if (bjFill || bjDialogue) return REGION_BJ_HIGH;
        if (gdHigh) return REGION_GD_HIGH;
        if (role > 0 && picture > 0 && !hasChoose && count <= 7) return REGION_GD_JUNIOR;
        if (hasChoose) return REGION_BJ_JUNIOR;
        return REGION_GENERIC;
    }

    /** 没解析内容之前，先用资源包数量猜一个地区，用于列表展示。 */
    static String guessRegion(int folderCount) {
        switch (folderCount) {
            case 3: return REGION_GD_HIGH;
            case 7: return REGION_GD_JUNIOR;
            case 10: return REGION_BJ_JUNIOR;
            case 13: return REGION_BJ_HIGH;
            default: return REGION_GENERIC;
        }
    }

    // ------------------------------------------------------------- template

    /** 从 res.json 读出模板顺序（题型标题、题号）。 */
    static List<TplEntry> readTemplate(JSONObject res) {
        if (res == null) return null;
        JSONArray types = res.optJSONArray("exam_type_list");
        if (types == null || types.length() == 0) return null;
        List<TplEntry> out = new ArrayList<>();
        for (int i = 0; i < types.length(); i++) {
            JSONObject t = types.optJSONObject(i);
            if (t == null) continue;
            String title = t.optString("exam_type_name", "").trim();
            String collect = t.optString("exam_type_collect", "").trim();
            int typeOrder = parseInt(t.optString("exam_type_order", ""), i + 1);
            JSONArray list = t.optJSONArray("exam_list");
            if (list == null) continue;
            for (int j = 0; j < list.length(); j++) {
                JSONObject e = list.optJSONObject(j);
                if (e == null) continue;
                TplEntry te = new TplEntry();
                te.title = title;
                te.collect = collect;
                te.st = extractSt(e.optString("exam_id", ""));
                te.order = typeOrder * 1000 + j;
                JSONArray infos = e.optJSONArray("exam_info");
                if (infos != null) {
                    for (int k = 0; k < infos.length(); k++) {
                        JSONObject info = infos.optJSONObject(k);
                        if (info == null) continue;
                        String id = info.optString("id", "");
                        if (!id.startsWith("ets_th")) continue;
                        Integer n = firstInt(info.optString("value", ""));
                        if (n != null) te.numbers.add(n);
                    }
                }
                out.add(te);
            }
        }
        if (out.isEmpty()) return null;
        Collections.sort(out, new Comparator<TplEntry>() {
            @Override
            public int compare(TplEntry a, TplEntry b) {
                int c = Integer.compare(a.st < 0 ? Integer.MAX_VALUE : a.st, b.st < 0 ? Integer.MAX_VALUE : b.st);
                return c != 0 ? c : Integer.compare(a.order, b.order);
            }
        });
        return out;
    }

    /**
     * 把模板条目分配给各个资源包：按 stid 从小到大，依次对上 st 升序且 collect 一致的条目。
     * 模板与本题组的题型不兼容时返回 null，完全走兜底。
     */
    static List<TplEntry> matchTemplate(List<Pack> packs, List<TplEntry> template) {
        if (template == null || template.isEmpty()) return null;
        Map<String, Integer> need = new LinkedHashMap<>();
        for (Pack pk : packs) {
            if (!pk.ok()) continue;
            Integer n = need.get(pk.type);
            need.put(pk.type, n == null ? 1 : n + 1);
        }
        Map<String, Integer> have = new LinkedHashMap<>();
        for (TplEntry e : template) {
            Integer n = have.get(e.collect);
            have.put(e.collect, n == null ? 1 : n + 1);
        }
        for (Map.Entry<String, Integer> en : need.entrySet()) {
            Integer h = have.get(en.getKey());
            if (h == null || h < en.getValue()) return null;
        }
        List<TplEntry> result = new ArrayList<>();
        List<TplEntry> used = new ArrayList<>();
        for (Pack pk : packs) {
            TplEntry found = null;
            if (pk.ok()) {
                for (TplEntry e : template) {
                    if (used.contains(e)) continue;
                    if (!e.collect.equals(pk.type)) continue;
                    found = e;
                    break;
                }
            }
            if (found != null) used.add(found);
            result.add(found);
        }
        return result;
    }

    // ---------------------------------------------------------------- parts

    private static Part buildPart(Pack pk, String region, TplEntry tpl) {
        Part part = new Part();
        part.type = pk.type;
        part.title = tpl != null && !tpl.title.isEmpty() ? tpl.title : defaultTitle(pk, region);
        part.order = tpl != null ? tpl.order : orderForTitle(region, part.title);
        part.original = originalText(pk.infoObj);
        if (pk.entityId != null && !pk.entityId.isEmpty()) part.entityId = pk.entityId;
        else if (pk.stid > 0) part.entityId = String.valueOf(pk.stid);

        List<Question> qs;
        switch (pk.type) {
            case T_CHOOSE:
                qs = buildChoose(pk);
                break;
            case T_FILL:
                qs = buildFill(pk);
                break;
            case T_PICTURE:
                qs = buildPicture(pk);
                break;
            case T_READ:
                qs = new ArrayList<>();
                break;
            case T_ROLE:
            case T_3Q5A:
            case T_DIALOGUE:
                qs = buildQa(pk);
                break;
            default:
                qs = buildGeneric(pk);
                break;
        }
        if (qs.isEmpty() && part.original.isEmpty()) return null;
        if (tpl != null && !tpl.numbers.isEmpty()) {
            for (int i = 0; i < qs.size(); i++) {
                Question q = qs.get(i);
                if (i < tpl.numbers.size()) q.no = tpl.numbers.get(i);
            }
        }
        part.questions.addAll(qs);
        return part;
    }

    private static List<Question> buildQa(Pack pk) {
        List<Question> out = new ArrayList<>();
        JSONArray arr = pk.infoObj.optJSONArray("question");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject q = arr.optJSONObject(i);
            if (q == null) continue;
            String rawAsk = q.optString("ask", "");
            String ask = clean(stripEtsTags(rawAsk));
            List<String> lines = splitLines(ask);

            Question qu = new Question();
            int optAt = -1;
            for (int k = 1; k < lines.size(); k++) {
                String line = lines.get(k).trim();
                if (line.startsWith("(") || line.startsWith("（")) {
                    optAt = k;
                    break;
                }
            }
            if (optAt > 0) {
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < optAt; k++) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(lines.get(k));
                }
                qu.text = sb.toString();
                String inside = join(lines.subList(optAt, lines.size()), " ").trim();
                inside = trimParens(inside);
                List<String> opts = splitOnSlash(inside);
                if (opts.size() >= 2) {
                    for (int k = 0; k < opts.size(); k++) {
                        String text = opts.get(k).trim();
                        if (text.isEmpty()) continue;
                        qu.options.add(new Option(String.valueOf((char) ('A' + k)), text));
                    }
                }
            } else {
                qu.text = ask;
            }
            qu.no = parseInt(q.optString("xh", ""), 0);
            for (String a : stdValues(q)) qu.answers.add(a);
            out.add(qu);
        }
        return out;
    }

    private static List<Question> buildChoose(Pack pk) {
        List<Question> out = new ArrayList<>();
        JSONArray arr = pk.infoObj.optJSONArray("xtlist");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject xt = arr.optJSONObject(i);
            if (xt == null) continue;
            Question qu = new Question();
            qu.text = clean(stripEtsTags(xt.optString("xt_nr", "")));
            qu.no = parseInt(xt.optString("xt_xh", ""), 0);
            qu.correct = xt.optString("answer", "").trim().toUpperCase(Locale.ROOT);
            JSONArray opts = xt.optJSONArray("xxlist");
            if (opts != null) {
                for (int k = 0; k < opts.length(); k++) {
                    JSONObject o = opts.optJSONObject(k);
                    if (o == null) continue;
                    String label = o.optString("xx_mc", "").trim();
                    if (label.isEmpty()) label = String.valueOf((char) ('A' + k));
                    qu.options.add(new Option(label, clean(o.optString("xx_nr", ""))));
                }
            }
            out.add(qu);
        }
        return out;
    }

    private static List<Question> buildFill(Pack pk) {
        List<Question> out = new ArrayList<>();
        JSONArray arr = pk.infoObj.optJSONArray("std");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject s = arr.optJSONObject(i);
            if (s == null) continue;
            String value = cleanAnswer(s.optString("value", ""));
            if (value.isEmpty()) continue;
            Question qu = new Question();
            int n = parseInt(s.optString("xth", ""), 0);
            qu.no = n;
            qu.text = n > 0 ? ("第 " + n + " 题") : "";
            qu.answers.add(value);
            out.add(qu);
        }
        return out;
    }

    private static List<Question> buildPicture(Pack pk) {
        List<Question> out = new ArrayList<>();
        JSONArray arr = pk.infoObj.optJSONArray("std");
        Question qu = new Question();
        qu.text = clean(pk.infoObj.optString("topic", ""));
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                if (s == null) continue;
                String value = cleanAnswer(stringValue(s.opt("value")));
                if (!value.isEmpty()) qu.answers.add(value);
            }
        }
        qu.note = "信息转述参考范文";
        if (qu.answers.isEmpty() && qu.text.isEmpty()) return out;
        out.add(qu);
        return out;
    }

    private static List<Question> buildGeneric(Pack pk) {
        JSONObject info = pk.infoObj;
        if (info.optJSONArray("question") != null) return buildQa(pk);
        if (info.optJSONArray("xtlist") != null) return buildChoose(pk);
        if (info.optJSONArray("std") != null) return buildFill(pk);
        return new ArrayList<>();
    }

    private static List<String> stdValues(JSONObject q) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        JSONArray std = q.optJSONArray("std");
        if (std != null) {
            for (int i = 0; i < std.length(); i++) {
                JSONObject s = std.optJSONObject(i);
                if (s == null) continue;
                String v = cleanAnswer(s.optString("value", ""));
                if (!v.isEmpty()) out.add(v);
            }
        }
        return new ArrayList<>(out);
    }

    // ------------------------------------------------------------ assembling

    private static void assemble(Paper paper, List<Part> parts, String region, boolean mergeSameTitle) {
        Collections.sort(parts, new Comparator<Part>() {
            @Override
            public int compare(Part a, Part b) {
                int c = Integer.compare(a.order, b.order);
                return c != 0 ? c : a.title.compareTo(b.title);
            }
        });

        Map<String, Section> merged = new LinkedHashMap<>();
        int separate = 0;
        for (Part p : parts) {
            String key = p.title;
            if (!mergeSameTitle || !isQuestionType(p.type)) key = p.title + "#" + (separate++);
            Section s = merged.get(key);
            if (s == null) {
                s = new Section();
                s.title = p.title;
                s.typeName = p.title;
                s.structureType = p.type;
                s.order = p.order;
                s.entityId = p.entityId;
                merged.put(key, s);
            }
            s.questions.addAll(p.questions);
            if (s.original.isEmpty() && p.original != null && !p.original.isEmpty()) s.original = p.original;
        }

        List<Section> sections = new ArrayList<>(merged.values());
        Collections.sort(sections, new Comparator<Section>() {
            @Override
            public int compare(Section a, Section b) {
                int c = Integer.compare(a.order, b.order);
                if (c != 0) return c;
                return Integer.compare(regionIndex(region, a.title), regionIndex(region, b.title));
            }
        });

        for (Section s : sections) {
            Collections.sort(s.questions, new Comparator<Question>() {
                @Override
                public int compare(Question a, Question b) {
                    int c = Integer.compare(a.no, b.no);
                    return c;
                }
            });
        }
        renumber(sections);
        paper.sections.clear();
        paper.sections.addAll(sections);
    }

    /**
     * 题号整理：
     * 1) 同一大题内部题号重复（例如三个资源包都从 1 开始）时，按包顺序重排成连续号；
     * 2) 题号缺失或与前面撞号时，取下一个可用号；
     * 3) 官方独有题号（例如听后记录的 15、16）原样保留。
     */
    private static void renumber(List<Section> sections) {
        java.util.HashSet<Integer> used = new java.util.HashSet<>();
        int running = 1;
        for (Section s : sections) {
            java.util.HashSet<Integer> seen = new java.util.HashSet<>();
            boolean duplicate = false;
            for (Question q : s.questions) {
                if (q.no > 0 && !seen.add(q.no)) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) {
                for (Question q : s.questions) {
                    while (used.contains(running)) running++;
                    q.no = running;
                    used.add(running);
                    running++;
                }
                continue;
            }
            for (Question q : s.questions) {
                if (q.no <= 0 || used.contains(q.no)) {
                    q.no = 0;
                } else {
                    used.add(q.no);
                    running = Math.max(running, q.no + 1);
                }
            }
            for (Question q : s.questions) {
                if (q.no <= 0) {
                    while (used.contains(running)) running++;
                    q.no = running;
                    used.add(running);
                    running++;
                }
            }
            Collections.sort(s.questions, new Comparator<Question>() {
                @Override
                public int compare(Question a, Question b) {
                    return Integer.compare(a.no, b.no);
                }
            });
        }
    }

    private static boolean isQuestionType(String type) {
        return T_ROLE.equals(type) || T_3Q5A.equals(type) || T_DIALOGUE.equals(type)
                || T_CHOOSE.equals(type) || T_FILL.equals(type);
    }

    private static int regionIndex(String region, String title) {
        String[] order = null;
        if (REGION_GD_HIGH.equals(region)) order = ORDER_GD_HIGH;
        else if (REGION_GD_JUNIOR.equals(region)) order = ORDER_GD_JUNIOR;
        else if (REGION_BJ_JUNIOR.equals(region)) order = ORDER_BJ_JUNIOR;
        else if (REGION_BJ_HIGH.equals(region)) order = ORDER_BJ_HIGH;
        if (order == null) return Integer.MAX_VALUE;
        for (int i = 0; i < order.length; i++) if (order[i].equals(title)) return i;
        return Integer.MAX_VALUE;
    }

    private static int orderForTitle(String region, String title) {
        String[] order;
        if (REGION_GD_HIGH.equals(region)) order = ORDER_GD_HIGH;
        else if (REGION_GD_JUNIOR.equals(region)) order = ORDER_GD_JUNIOR;
        else if (REGION_BJ_JUNIOR.equals(region)) order = ORDER_BJ_JUNIOR;
        else if (REGION_BJ_HIGH.equals(region)) order = ORDER_BJ_HIGH;
        else return 5000;
        for (int i = 0; i < order.length; i++) if (order[i].equals(title)) return 1000 + i;
        return 5000;
    }

    private static String defaultTitle(Pack pk, String region) {
        return defaultTitleForType(region, pk.type, pk);
    }

    private static String defaultTitleForType(String region, String type, Pack pk) {
        switch (type) {
            case T_READ:
                return REGION_GD_HIGH.equals(region) || REGION_GD_JUNIOR.equals(region) ? "模仿朗读" : "短文朗读";
            case T_3Q5A:
                return "3问5答";
            case T_CHOOSE:
                return "听后选择";
            case T_FILL:
                return "听后记录";
            case T_DIALOGUE:
                return "回答问题";
            case T_PICTURE:
                return REGION_GD_HIGH.equals(region) || REGION_GD_JUNIOR.equals(region) ? "信息转述" : "听后转述";
            case T_ROLE:
                if (REGION_BJ_JUNIOR.equals(region) || REGION_BJ_HIGH.equals(region)) return "听后回答";
                if (REGION_GD_JUNIOR.equals(region)) return guangdongJuniorRoleTitle(pk);
                return "回答问题";
            default:
                return "练习";
        }
    }

    /** 广东初中的三种题型共用 collector.role，按文档给的兜底规则区分。 */
    private static String guangdongJuniorRoleTitle(Pack pk) {
        if (pk == null || pk.infoObj == null) return "听选信息";
        JSONArray qs = pk.infoObj.optJSONArray("question");
        if (qs == null || qs.length() == 0) return "听选信息";
        JSONObject q = qs.optJSONObject(0);
        if (q == null) return "听选信息";
        String ask = q.optString("ask", "");
        String audio = q.optString("askaudio", "");
        boolean hasBr = ask.toLowerCase(Locale.ROOT).contains("<br");
        if (hasBr && !audio.isEmpty()) return "听选信息";
        if (!audio.isEmpty()) return "回答问题";
        if (containsChinese(ask)) return "询问信息";
        return "听选信息";
    }

    // ------------------------------------------------------------ text utils

    // 这里刻意不用 java.util.regex：个别 ART 版本上正则初始化可能抛异常，
    // 一旦 Parser 的 <clinit> 失败，整个类之后都加载不了（NoClassDefFoundError）。

    static String stripEtsTags(String s) {
        if (s == null) return "";
        int n = s.length();
        int i = 0;
        while (i < n && Character.isWhitespace(s.charAt(i))) i++;
        if (!s.regionMatches(true, i, "ets_", 0, 4)) return s;
        int j = i + 4;
        while (j < n) {
            char c = s.charAt(j);
            if (Character.isLetterOrDigit(c) || c == '_') j++;
            else break;
        }
        int k = j;
        while (k > i + 4 && Character.isDigit(s.charAt(k - 1))) k--;
        if (k == j) return s;
        int tail = j;
        while (tail < n && Character.isWhitespace(s.charAt(tail))) tail++;
        return s.substring(tail);
    }

    static String clean(String s) {
        return cleanText(s, false);
    }

    static String cleanAnswer(String s) {
        return cleanText(s, true);
    }

    static String cleanText(String s, boolean splitPipes) {
        if (s == null || s.isEmpty()) return "";
        String t = splitPipes ? s.replace("|", "\n") : s;
        t = stripTags(t);
        t = t.replace("\u200B", "").replace("\u00A0", " ");
        t = t.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
        return join(splitLines(t), "\n");
    }

    /** 把 HTML 标签换成换行或删掉（等价于原先的 </p><p> / <br> / 任意标签 三条正则）。 */
    private static String stripTags(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c != '<') {
                sb.append(c);
                i++;
                continue;
            }
            int close = s.indexOf('>', i + 1);
            if (close < 0 || close - i > 64) {
                sb.append(c);
                i++;
                continue;
            }
            String tag = s.substring(i + 1, close).trim().toLowerCase(Locale.ROOT);
            if (tag.endsWith("/")) tag = tag.substring(0, tag.length() - 1).trim();
            boolean lineBreak = tag.equals("p") || tag.equals("/p") || tag.equals("br")
                    || tag.equals("/br") || tag.startsWith("p ") || tag.startsWith("p\t")
                    || tag.startsWith("/p ");
            if (lineBreak) sb.append('\n');
            i = close + 1;
        }
        return sb.toString();
    }

    private static String originalText(JSONObject info) {
        if (info == null) return "";
        return clean(info.optString("value", ""));
    }

    static List<String> splitLines(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        int start = 0;
        int n = s.length();
        for (int i = 0; i <= n; i++) {
            if (i == n || s.charAt(i) == '\n') {
                String t = s.substring(start, i).trim();
                if (!t.isEmpty()) out.add(t);
                start = i + 1;
            }
        }
        return out;
    }

    private static List<String> splitOnSlash(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        StringBuilder cur = new StringBuilder();
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            boolean sep = c == '/' && i > 0 && i + 1 < n
                    && Character.isWhitespace(s.charAt(i - 1))
                    && Character.isWhitespace(s.charAt(i + 1));
            if (sep) {
                out.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString().trim());
        return out;
    }

    static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    static boolean containsChinese(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff') return true;
        }
        return false;
    }

    private static String trimParens(String s) {
        String t = s.trim();
        if (t.startsWith("(") || t.startsWith("（")) t = t.substring(1).trim();
        if (t.endsWith(")") || t.endsWith("）")) t = t.substring(0, t.length() - 1).trim();
        return t;
    }

    static int parseInt(String s, int def) {
        Integer v = firstInt(s);
        return v == null ? def : v;
    }

    private static Integer firstInt(String s) {
        if (s == null) return null;
        int n = s.length();
        int i = 0;
        while (i < n && !Character.isDigit(s.charAt(i))) i++;
        if (i >= n) return null;
        int j = i;
        while (j < n && Character.isDigit(s.charAt(j))) j++;
        try {
            return Integer.parseInt(s.substring(i, j));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static int extractSt(String id) {
        if (id == null) return -1;
        int open = id.indexOf("{{");
        if (open < 0) return -1;
        int close = id.indexOf("}}", open + 2);
        if (close < 0) return -1;
        String inner = id.substring(open + 2, close).trim().toLowerCase(Locale.ROOT);
        if (!inner.startsWith("st")) return -1;
        return parseInt(inner.substring(2), -1);
    }

    private static String stringValue(Object v) {
        if (v == null) return "";
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) {
                Object o = a.opt(i);
                String t = o == null ? "" : String.valueOf(o).trim();
                if (t.isEmpty()) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(t);
            }
            return sb.toString();
        }
        return String.valueOf(v);
    }

    private static int arrayLength(JSONObject o, String key) {
        if (o == null) return 0;
        JSONArray a = o.optJSONArray(key);
        return a == null ? 0 : a.length();
    }
}
