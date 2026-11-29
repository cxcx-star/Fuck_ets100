package com.fuckets100.offline;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

import java.security.MessageDigest;
import java.util.Locale;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.exception.ZipException;

/**
 * ETS100 资源包：ZIP 尾部 336 字节里带 MSTCHINA/EPLAT 标记，中间 128 字节是密钥种子。
 * 密码 = MD5(seed) 的 32 位大写 HEX + MD5(上一次结果 ASCII) 的 32 位大写 HEX。
 */
public final class CloudZip {

    private static final int FOOTER_SIZE = 336;

    private CloudZip() {}

    public static byte[] readFooter(File file) throws IOException {
        long len = file.length();
        if (len < FOOTER_SIZE) throw new IOException("资源包太小（" + len + " 字节），可能下载不完整");
        byte[] tail = new byte[FOOTER_SIZE];
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            raf.seek(len - FOOTER_SIZE);
            raf.readFully(tail);
        } finally {
            raf.close();
        }
        return tail;
    }

    public static String password(File file) throws IOException {
        byte[] tail = readFooter(file);
        String sig1 = new String(tail, 0, 8, "US-ASCII");
        String sig2 = new String(tail, 144, 5, "US-ASCII");
        if (!"MSTCHINA".equals(sig1) && !"EPLAT".equals(sig2)) {
            throw new IOException("资源包签名不正确（不是 e听说 的资源包，或被改坏了）");
        }
        byte[] seed = new byte[128];
        System.arraycopy(tail, 16, seed, 0, 128);
        String first = md5Upper(seed);
        String second = md5Upper(first.getBytes("US-ASCII"));
        return first + second;
    }

    public static void extract(File zip, File dir) throws Exception {
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建解压目录");
        ZipFile zf = new ZipFile(zip);
        if (zf.isEncrypted()) {
            zf.setPassword(password(zip).toCharArray());
        }
        try {
            zf.extractAll(dir.getAbsolutePath());
        } catch (ZipException e) {
            throw new IOException("解压失败：" + e.getMessage(), e);
        }
    }

    static String md5Upper(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02X", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    /** 在解压目录里找 content.json（有的包外面还套了一层目录）。 */
    public static File findContentJson(File dir) {
        List<File> found = new ArrayList<>();
        collect(dir, found, 0);
        if (found.isEmpty()) return null;
        for (File f : found) {
            if ("content.json".equals(f.getName())) return f;
        }
        return found.get(0);
    }

    private static void collect(File dir, List<File> out, int depth) {
        if (depth > 3) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) collect(f, out, depth + 1);
            else if (f.getName().endsWith(".json")) out.add(f);
        }
    }
}
