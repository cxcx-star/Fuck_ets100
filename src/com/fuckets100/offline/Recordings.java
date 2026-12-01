package com.fuckets100.offline;

import android.content.Context;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** 每道题的自定义作答录音，按 homeworkId + 题目序号存盘。 */
public final class Recordings {

    private Recordings() {}

    public static File dir(Context c, String homeworkId) {
        File d = new File(c.getFilesDir(), "rec/" + safe(homeworkId));
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static File find(Context c, String homeworkId, int index) {
        File d = dir(c, homeworkId);
        String prefix = index + ".";
        File[] files = d.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.getName().startsWith(prefix) && f.length() > 1024) return f;
        }
        Question q = Repo.get().questionAt(homeworkId, index);
        if (q != null && q.recordFile != null && q.recordFile.isFile() && q.recordFile.length() > 1024) {
            return q.recordFile;
        }
        return null;
    }

    public static void setFile(Context c, String homeworkId, int index, File file) {
        Question q = Repo.get().questionAt(homeworkId, index);
        if (q != null) q.recordFile = file;
    }

    public static File path(Context c, String homeworkId, int index, String ext) {
        return new File(dir(c, homeworkId), index + "." + ext);
    }

    public static void delete(Context c, String homeworkId, int index) {
        File d = dir(c, homeworkId);
        String prefix = index + ".";
        File[] files = d.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().startsWith(prefix)) f.delete();
        }
    }

    public static Map<Integer, File> load(Context c, String homeworkId) {
        Map<Integer, File> map = new HashMap<>();
        File d = dir(c, homeworkId);
        File[] files = d.listFiles();
        if (files == null) return map;
        for (File f : files) {
            String name = f.getName();
            int dot = name.indexOf('.');
            if (dot <= 0) continue;
            try {
                int index = Integer.parseInt(name.substring(0, dot));
                if (f.length() > 1024) map.put(index, f);
            } catch (NumberFormatException ignored) {
            }
        }
        return map;
    }

    public static String extOf(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : "wav";
    }

    private static String safe(String s) {
        return s == null ? "unknown" : s.replaceAll("[^0-9A-Za-z_-]", "_");
    }
}
