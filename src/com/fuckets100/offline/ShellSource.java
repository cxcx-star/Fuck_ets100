package com.fuckets100.offline;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 通过 Shizuku 的 sh 读取 e听说 目录。 */
public final class ShellSource implements Source {

    private static final String BASE = EtsPaths.RESOURCE;

    @Override
    public List<DirInfo> listDirs() throws Exception {
        String cmd = ""
                + "cd " + q(BASE) + " || exit 9; "
                + "for d in */; do n=${d%/}; c=0; r=0; "
                + "[ -f \"$n/content.json\" ] && c=1; "
                + "[ -f \"$n/res.json\" ] && r=1; "
                + "if [ \"$c\" = 1 ] || [ \"$r\" = 1 ]; then "
                + "printf 'D|%s|%s|%s|%s|%s\\n' "
                + "\"$(stat -c %Y \"$n\" 2>/dev/null)\" "
                + "\"$(stat -c %s \"$n\" 2>/dev/null)\" \"$c\" \"$r\" \"$n\"; "
                + "fi; done";
        ShizukuShell.Result res = ShizukuShell.exec(cmd);
        if (res.code == 9) throw new IOException("读不到 " + BASE + "，请确认 e听说 已下载过听力作业");
        List<DirInfo> out = new ArrayList<>();
        for (String line : res.out.split("\n")) {
            line = line.trim();
            if (!line.startsWith("D|")) continue;
            String[] parts = line.split("\\|", 6);
            if (parts.length < 6) continue;
            try {
                long mtime = Long.parseLong(parts[1].trim());
                long size = Long.parseLong(parts[2].trim());
                boolean hasContent = "1".equals(parts[3].trim());
                boolean hasRes = "1".equals(parts[4].trim());
                out.add(new DirInfo(parts[5], mtime, size, hasContent, hasRes));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    @Override
    public Map<String, String> readPack(String dir) throws Exception {
        StringBuilder script = new StringBuilder();
        script.append("cd ").append(q(BASE + "/" + dir)).append(" || exit 9; ");
        script.append("for f in content.json info.json res.json content2.json; do ");
        script.append("if [ -f \"$f\" ]; then echo \"@@@FILE:$f\"; cat \"$f\"; echo; fi; done");
        ShizukuShell.Result res = ShizukuShell.exec(script.toString());
        if (res.code == 9) return new LinkedHashMap<>();
        Map<String, String> out = new LinkedHashMap<>();
        String current = null;
        StringBuilder buf = new StringBuilder();
        for (String line : res.out.split("\n", -1)) {
            if (line.startsWith("@@@FILE:")) {
                if (current != null) out.put(current, buf.toString());
                current = line.substring("@@@FILE:".length()).trim();
                buf.setLength(0);
            } else if (current != null) {
                buf.append(line).append('\n');
            }
        }
        if (current != null) out.put(current, buf.toString());
        return out;
    }

    @Override
    public String read(String dir, String file) throws Exception {
        String script = "cd " + q(BASE + "/" + dir) + " || exit 9; "
                + "[ -f " + q(file) + " ] || exit 3; cat " + q(file);
        ShizukuShell.Result res = ShizukuShell.exec(script);
        if (res.code == 3 || res.code == 9) return null;
        return res.out;
    }

    @Override
    public String label() {
        return "Shizuku";
    }

    @Override
    public boolean isShell() {
        return true;
    }

    private static String q(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }
}
