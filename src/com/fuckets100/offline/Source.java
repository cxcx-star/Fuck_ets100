package com.fuckets100.offline;

import java.util.List;
import java.util.Map;

/** 读取 e听说 数据的抽象：要么直接读文件，要么通过 Shizuku 的 shell 读。 */
public interface Source {
    List<DirInfo> listDirs() throws Exception;

    /** 一次读出一个资源包里的 content.json / info.json / res.json / content2.json。 */
    Map<String, String> readPack(String dir) throws Exception;

    String read(String dir, String file) throws Exception;

    String label();

    boolean isShell();
}
