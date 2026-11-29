package com.fuckets100.offline;

import java.util.ArrayList;
import java.util.List;

/** 一套试卷（一组同时下载的 resource 资源包）。 */
public final class Paper {
    public String title = "";
    public String region = "";
    public long timeMs;
    public final List<String> dirs = new ArrayList<>();
    public final List<Section> sections = new ArrayList<>();
    public boolean loaded;
    public String error;
    /** 官方卷面总分（res.json 的 set_score），拿不到时为 0。 */
    public double totalScore;

    public int questionCount() {
        int n = 0;
        for (Section s : sections) n += s.questions.size();
        return n;
    }
}
