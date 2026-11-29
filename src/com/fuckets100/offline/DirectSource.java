package com.fuckets100.offline;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 直接读文件（只在系统允许访问 /Android/data 时可用，例如已 root 或旧系统）。 */
public final class DirectSource implements Source {

    private final File root;

    public DirectSource() {
        this(new File(EtsPaths.RESOURCE));
    }

    public DirectSource(File root) {
        this.root = root;
    }

    @Override
    public List<DirInfo> listDirs() throws IOException {
        File[] files = root.listFiles();
        if (files == null) throw new IOException("无法列出目录：" + root.getAbsolutePath());
        List<DirInfo> out = new ArrayList<>();
        for (File f : files) {
            if (!f.isDirectory()) continue;
            File content = new File(f, "content.json");
            File res = new File(f, "res.json");
            boolean hasContent = content.isFile();
            boolean hasRes = res.isFile();
            if (!hasContent && !hasRes) continue;
            long size = hasContent ? content.length() : 0;
            out.add(new DirInfo(f.getName(), f.lastModified(), size, hasContent, hasRes));
        }
        return out;
    }

    @Override
    public Map<String, String> readPack(String dir) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        File d = new File(root, dir);
        for (String name : new String[]{"content.json", "info.json", "res.json", "content2.json"}) {
            File f = new File(d, name);
            if (f.isFile()) out.put(name, readAll(f));
        }
        return out;
    }

    @Override
    public String read(String dir, String file) throws IOException {
        File f = new File(new File(root, dir), file);
        if (!f.isFile()) return null;
        return readAll(f);
    }

    @Override
    public String label() {
        return "直读文件";
    }

    @Override
    public boolean isShell() {
        return false;
    }

    private static String readAll(File f) throws IOException {
        InputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(64, f.length()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }
}
