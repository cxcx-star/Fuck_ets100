package com.fuckets100.offline;

import java.util.ArrayList;
import java.util.List;

/** 进程内共享的扫描结果。 */
public final class Repo {

    private static final Repo INSTANCE = new Repo();

    public static Repo get() {
        return INSTANCE;
    }

    public Source source;
    public List<DirInfo> dirs = new ArrayList<>();
    public List<Paper> papers = new ArrayList<>();
    public List<Paper> cloudPapers = new ArrayList<>();
    public String sourceLabel = "";
    public String lastError = "";

    private Repo() {}

    public Paper cloudPaperAt(int index) {
        if (index < 0 || index >= cloudPapers.size()) return null;
        return cloudPapers.get(index);
    }

    public Paper paperAt(int index) {
        if (index < 0 || index >= papers.size()) return null;
        return papers.get(index);
    }
}
