package com.fuckets100.offline;

import java.util.ArrayList;
import java.util.List;

/** 一个大题（题型），例如“听后选择”。 */
public final class Section {
    public String title = "";
    public String typeName = "";
    public String structureType = "";
    public final List<Question> questions = new ArrayList<>();
    /** 整段听力/朗读原文。 */
    public String original = "";
    /** 官方资源包 id（content.json info.stid），自动完成时作为 entity_id。 */
    public String entityId = "";
    int order = Integer.MAX_VALUE;
}
