package com.fuckets100.offline;

/** 版本与诊断信息。 */
public final class BuildInfo {
    public static final String VERSION = "1.3.0";

    private BuildInfo() {}

    /** 异常的一句话描述，带最上面几层堆栈，便于直接看。 */
    public static String describe(Throwable t) {
        if (t == null) return "未知错误";
        StringBuilder sb = new StringBuilder();
        Throwable c = t;
        int depth = 0;
        while (c != null && depth < 4) {
            if (depth > 0) sb.append("\n    caused by ");
            sb.append(c.getClass().getName());
            if (c.getMessage() != null) sb.append(": ").append(c.getMessage());
            StackTraceElement[] st = c.getStackTrace();
            int shown = 0;
            for (int i = 0; i < st.length && shown < (depth == 0 ? 4 : 3); i++) {
                String s = st[i].toString();
                if (depth > 0 && s.startsWith("java.lang.reflect") ) continue;
                sb.append("\n  at ").append(s);
                shown++;
            }
            c = c.getCause();
            depth++;
        }
        return sb.toString();
    }

    public static String diagnostics(android.content.Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("app=").append(VERSION).append('\n');
        sb.append("sdk=").append(android.os.Build.VERSION.SDK_INT)
                .append(" device=").append(android.os.Build.MODEL).append('\n');
        try {
            sb.append("shizukuAlive=").append(ShizukuShell.available())
                    .append(" granted=").append(ShizukuShell.granted())
                    .append(" version=").append(ShizukuShell.version()).append('\n');
        } catch (Throwable t) {
            sb.append("shizukuState=error ").append(t).append('\n');
        }
        Repo repo = Repo.get();
        sb.append("source=").append(repo.sourceLabel).append('\n');
        sb.append("papers=").append(repo.papers.size()).append('\n');
        String crash = App.readCrash(context);
        if (crash != null) sb.append("\n-- last crash --\n").append(crash);
        return sb.toString();
    }
}
