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

    private final java.util.Map<String, java.util.List<Question>> questionIndex = new java.util.HashMap<>();

    /** 根据详情页的渲染顺序（含朗读大题）建立“题号 -> 题目”索引。 */
    public void indexQuestions(String homeworkId, Paper paper) {
        java.util.List<Question> list = new java.util.ArrayList<>();
        for (Section s : paper.sections) {
            if (s.questions.isEmpty()) {
                // 与 AutoComplete.flatten 完全对齐：只有“有原文且拿到 entity”的朗读大题才占一个题号
                if (s.original != null && !s.original.isEmpty()
                        && s.entityId != null && !s.entityId.isEmpty()) {
                    Question q = new Question();
                    q.text = "";
                    q.original = s.original;
                    list.add(q);
                }
            } else {
                list.addAll(s.questions);
            }
        }
        questionIndex.put(homeworkId, list);
    }

    public java.util.List<Question> questionsOf(String homeworkId) {
        java.util.List<Question> l = questionIndex.get(homeworkId);
        return l == null ? new java.util.ArrayList<Question>() : l;
    }

    public Question questionAt(String homeworkId, int index) {
        java.util.List<Question> l = questionIndex.get(homeworkId);
        if (l == null || index < 0 || index >= l.size()) return null;
        return l.get(index);
    }

    public Paper paperAt(int index) {
        if (index < 0 || index >= papers.size()) return null;
        return papers.get(index);
    }
}
