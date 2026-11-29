package com.six.game.core;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** 静态定义的仓库:卡牌、行动、结局。保持文件里的顺序。 */
public class Library {
    private final Map<String, Element> elements = new LinkedHashMap<>();
    private final Map<String, VerbDef> verbs = new LinkedHashMap<>();
    private final Map<String, EndingDef> endings = new LinkedHashMap<>();

    public void add(Element e) {
        elements.put(e.id, e);
    }

    public boolean has(String id) {
        return elements.containsKey(id);
    }

    public Element element(String id) {
        Element e = elements.get(id);
        if (e == null) throw new IllegalArgumentException("未知卡牌: " + id);
        return e;
    }

    public Collection<Element> elements() {
        return elements.values();
    }

    public void addVerb(VerbDef v) {
        verbs.put(v.id, v);
    }

    public boolean hasVerb(String id) {
        return verbs.containsKey(id);
    }

    public VerbDef verb(String id) {
        VerbDef v = verbs.get(id);
        if (v == null) throw new IllegalArgumentException("未知行动: " + id);
        return v;
    }

    public Collection<VerbDef> verbs() {
        return verbs.values();
    }

    public void addEnding(EndingDef e) {
        endings.put(e.id, e);
    }

    public boolean hasEnding(String id) {
        return endings.containsKey(id);
    }

    public EndingDef ending(String id) {
        EndingDef e = endings.get(id);
        if (e == null) throw new IllegalArgumentException("未知结局: " + id);
        return e;
    }

    public Collection<EndingDef> endings() {
        return endings.values();
    }

    // ---------------------------------------------------------------- 热重载支持(查找不抛错 + 增删)

    public Element find(String id) {
        return elements.get(id);
    }

    public VerbDef findVerb(String id) {
        return verbs.get(id);
    }

    public EndingDef findEnding(String id) {
        return endings.get(id);
    }

    public Element removeElement(String id) {
        return elements.remove(id);
    }

    public VerbDef removeVerb(String id) {
        return verbs.remove(id);
    }

    public EndingDef removeEnding(String id) {
        return endings.remove(id);
    }
}
