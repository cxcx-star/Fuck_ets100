package com.fuckets100.offline;

/** resource/ 下的一个资源包目录。 */
public final class DirInfo {
    public final String name;
    public final long mtime;
    public final long size;
    public final boolean hasContent;
    public final boolean hasRes;

    public DirInfo(String name, long mtime, long size, boolean hasContent, boolean hasRes) {
        this.name = name;
        this.mtime = mtime;
        this.size = size;
        this.hasContent = hasContent;
        this.hasRes = hasRes;
    }
}
