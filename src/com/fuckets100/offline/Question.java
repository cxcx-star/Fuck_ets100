package com.fuckets100.offline;

import java.util.ArrayList;
import java.util.List;

/** 一道题：题干 + 答案（或原文）。 */
public final class Question {
    public int no;
    public String text = "";
    /** 参考答案列表，第一条为主答案，其余为可接受的其他说法。 */
    public final List<String> answers = new ArrayList<>();
    /** 选择题选项。 */
    public final List<Option> options = new ArrayList<>();
    /** 选择题正确答案的字母，例如 "C"；非选择题为空。 */
    public String correct = "";
    /** 朗读/转述原文（可为空）。 */
    public String original = "";
    /** 备注，例如信息转述的主题。 */
    public String note = "";
    /** 逐题合成/录制的音频（提交时作为作答音频上传）。 */
    public java.io.File recordFile;
    /** 逐题分数（0–5 ISE），<0 表示不单独设置，按整体分数统一分配。 */
    public double scoreOverride = -1;

    public String primaryAnswer() {
        return answers.isEmpty() ? "" : answers.get(0);
    }

    /** 合成语音（无录音时）用的文本：朗读用原文，问答用题干+答案，选择用正确选项文本。 */
    public String ttsText() {
        if (!original.isEmpty()) return original;
        if (!options.isEmpty()) {
            for (Option o : options) {
                if (o.label.equalsIgnoreCase(correct)) return o.text;
            }
            return text;
        }
        String a = primaryAnswer();
        if (a.isEmpty()) return text;
        if (text.isEmpty()) return a;
        if (Parser.containsChinese(text)) return text + " 参考答案：" + a;
        return text + " " + a;
    }

    public String plainAnswer() {
        if (!answers.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String a : answers) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(a);
            }
            return sb.toString();
        }
        if (!options.isEmpty()) return correct;
        return "";
    }
}
