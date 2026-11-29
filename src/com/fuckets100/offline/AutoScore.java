package com.fuckets100.offline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * 口语题评分档案与官方评分 XML。
 *
 * 口径与上游 AutoCompleteScoreXml.kt / 后端 scoring.py 一致：
 * 0–5 分制，rec_paper + sentence + word + syll 的层级。
 */
final class AutoScore {

    static final class Profile {
        final double total;
        final double accuracy;
        final double fluency;
        final double integrity;
        final double standard;

        Profile(double total, double accuracy, double fluency, double integrity, double standard) {
            this.total = total;
            this.accuracy = accuracy;
            this.fluency = fluency;
            this.integrity = integrity;
            this.standard = standard;
        }

        Profile clamp() {
            return new Profile(AutoScore.clamp(total), AutoScore.clamp(accuracy),
                    AutoScore.clamp(fluency), AutoScore.clamp(integrity), AutoScore.clamp(standard));
        }
    }

    private AutoScore() {}

    static double clamp(double v) {
        return Math.max(0.0, Math.min(5.0, v));
    }

    static String fmt2(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    /** 未给维度时的机械派生。 */
    static Profile profileForIse(double ise) {
        double total = clamp(ise);
        return new Profile(total,
                Math.min(5.0, total * 0.99),
                Math.min(5.0, total * 0.98),
                Math.min(5.0, total * 0.99),
                Math.min(5.0, total * 0.97));
    }

    static String buildScoreDetail(Profile profile, String category, String choose) {
        Profile p = profile.clamp();
        return "{"
                + "\"total_score\":\"" + fmt2(p.total) + "\","
                + "\"choose\":\"" + escapeJson(choose) + "\","
                + "\"fluency_score\":\"" + fmt2(p.fluency) + "\","
                + "\"accuracy_score\":\"" + fmt2(p.accuracy) + "\","
                + "\"integrity_score\":\"" + fmt2(p.integrity) + "\","
                + "\"standard_score\":\"" + fmt2(p.standard) + "\","
                + "\"category\":\"" + escapeJson(category) + "\","
                + "\"repeat_mode\":\"0\","
                + "\"version\":\"3\","
                + "\"rate_scale\":1"
                + "}";
    }

    static String generateXml(String text, Profile profile, String category, long seed) {
        Profile p = profile.clamp();
        Random rnd = new Random(seed);
        String categoryName = "read_chapter";
        if ("read_sentence".equals(category) || "read_chapter".equals(category)
                || "talk_recite".equals(category) || "talk_free".equals(category)) {
            categoryName = category;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        sb.append("<xml_result><").append(categoryName).append(">");

        double standard = clamp(p.total + (rnd.nextDouble() * 0.2 - 0.1));
        sb.append("<rec_paper")
                .append(" total_score=\"").append(fmt2(p.total)).append("\"")
                .append(" accuracy_score=\"").append(fmt2(p.accuracy)).append("\"")
                .append(" fluency_score=\"").append(fmt2(p.fluency)).append("\"")
                .append(" integrity_score=\"").append(fmt2(p.integrity)).append("\"")
                .append(" standard_score=\"").append(fmt2(standard)).append("\"")
                .append(" stress_score=\"").append(fmt2(p.standard)).append("\"")
                .append(" is_rejected=\"false\" except_info=\"\"")
                .append(" content=\"").append(escapeXml(text)).append("\">");

        List<String> sentences = splitSentences(text);
        for (String sentence : sentences) {
            double sentenceScore = clamp(p.total + (rnd.nextDouble() * 0.3 - 0.15));
            sb.append("<sentence content=\"").append(escapeXml(sentence)).append("\"")
                    .append(" total_score=\"").append(fmt2(sentenceScore)).append("\">");
            for (String word : sentence.split("\\s+")) {
                if (word.isEmpty()) continue;
                double wordScore = clamp(sentenceScore + (rnd.nextDouble() * 0.6 - 0.3));
                sb.append("<word content=\"").append(escapeXml(word)).append("\"")
                        .append(" total_score=\"").append(fmt2(wordScore)).append("\"")
                        .append(" dp_message=\"0\">");
                for (String ph : phonemes(word)) {
                    sb.append("<syll content=\"").append(escapeXml(ph)).append("\"")
                            .append(" score=\"").append(fmt2(clamp(wordScore + (rnd.nextDouble() * 0.4 - 0.2))))
                            .append("\"/>");
                }
                sb.append("</word>");
            }
            sb.append("</sentence>");
        }
        sb.append("</rec_paper></").append(categoryName).append("></xml_result>");
        return sb.toString();
    }

    /** 把总用时按题型权重（选择 10 秒、其他 15 秒）分摊到每道题，保证每题 >=1 秒且总和等于总用时。 */
    static int[] allocateTimes(boolean[] isChoose, int totalSeconds) {
        int n = isChoose.length;
        int[] out = new int[n];
        if (n == 0) return out;
        int[] weights = new int[n];
        int sum = 0;
        for (int i = 0; i < n; i++) {
            weights[i] = isChoose[i] ? 10 : 15;
            sum += weights[i];
        }
        int total = totalSeconds > 0 ? totalSeconds : sum;
        total = Math.max(n, total);

        int used = 0;
        for (int i = 0; i < n; i++) {
            if (i == n - 1) {
                out[i] = Math.max(1, total - used);
            } else {
                out[i] = Math.max(1, (int) Math.round((double) total * weights[i] / sum));
                used += out[i];
            }
        }
        int over = used + out[n - 1] - total;
        if (over > 0) {
            int maxIdx = 0;
            for (int i = 1; i < n; i++) if (out[i] > out[maxIdx]) maxIdx = i;
            out[maxIdx] = Math.max(1, out[maxIdx] - over);
        }
        return out;
    }

    private static List<String> splitSentences(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.split("[.!?]+")) {
            String t = s.trim();
            if (!t.isEmpty()) out.add(t);
        }
        if (out.isEmpty()) out.add(text);
        return out;
    }

    private static String[] PAIRS = {"th", "sh", "ch", "wh", "ph", "ck", "ng", "oo", "ee", "ea",
            "ou", "ow", "ai", "ay", "oi", "oy"};
    private static String[] SYMBOLS = {"θ", "ʃ", "tʃ", "w", "f", "k", "ŋ", "uː", "iː", "iː",
            "aʊ", "aʊ", "eɪ", "eɪ", "ɔɪ", "ɔɪ"};

    private static List<String> phonemes(String word) {
        String cleaned = word.replaceAll("[^a-zA-Z]", "").toLowerCase(Locale.US);
        List<String> out = new ArrayList<>();
        if (cleaned.isEmpty()) {
            out.add("*");
            return out;
        }
        int i = 0;
        while (i < cleaned.length()) {
            String pair = cleaned.substring(i, Math.min(cleaned.length(), i + 2));
            String mapped = null;
            if (pair.length() == 2) {
                for (int k = 0; k < PAIRS.length; k++) {
                    if (PAIRS[k].equals(pair)) {
                        mapped = SYMBOLS[k];
                        break;
                    }
                }
            }
            if (mapped != null) {
                out.add(mapped);
                i += 2;
            } else {
                out.add(String.valueOf(cleaned.charAt(i)));
                i++;
            }
        }
        return out;
    }

    private static String escapeXml(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                case '\n': sb.append("&#10;"); break;
                case '\r': sb.append("&#13;"); break;
                case '\t': sb.append("&#9;"); break;
                default: sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
