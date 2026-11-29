package com.fuckets100.offline;

/** 选择题的一个选项。 */
public final class Option {
    public final String label;
    public final String text;

    public Option(String label, String text) {
        this.label = label == null ? "" : label;
        this.text = text == null ? "" : text;
    }
}
