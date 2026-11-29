package com.six.game; // 如果你的包名是 com.six.game，请改为 package com.six.game;

import com.badlogic.gdx.Game;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.six.game.core.*;

import java.util.ArrayList;
import java.util.List;

public class Main extends Game {
    private static final String FONT_PATH = "font/NotoSansSC-Regular.ttf";
    private static final String FALLBACK_LANGUAGE = "zh";

    private Ui ui;
    private Library library;
    private EventBook events;
    private ArrayList<ScenarioDef> scenarios;
    public GameConfig config;

    @Override
    public void create() {
        ContentLoader loader = new ContentLoader();
        config = loader.loadConfig(ModManager.loadWithMods("data/config.json", "config.json"));

        // 应用 config.json 的窗口标题（窗口已创建，反射调用 LWJGL3 的 setTitle，避免 core 依赖桌面后端）
        if (config.windowTitle != null && !config.windowTitle.isEmpty()) {
            try {
                Object graphics = Gdx.graphics;
                Object window = graphics.getClass().getMethod("getWindow").invoke(graphics);
                window.getClass().getMethod("setTitle", String.class).invoke(window, config.windowTitle);
            } catch (Throwable ignored) { /* 非 LWJGL3 后端时忽略 */ }
        }

        String elementsJson   = ModManager.loadWithMods("data/elements.json", "elements.json");
        String verbsJson      = ModManager.loadWithMods("data/verbs.json", "verbs.json");
        String eventsJson     = ModManager.loadWithMods("data/events.json", "events.json");
        String endingsJson    = ModManager.loadWithMods("data/endings.json", "endings.json");
        String scenariosJson  = ModManager.loadWithMods("data/scenarios.json", "scenarios.json");

        library = loader.loadLibrary(elementsJson);
        loader.loadVerbs(verbsJson, library);
        loader.loadEndings(endingsJson, library);
        events = loader.loadEvents(eventsJson, library);
        loader.validate(library, events);
        scenarios = loader.loadScenarios(scenariosJson, library, events);

        // 启动时把全部校验错误一次性抛出(校验器收集所有错误,不再撞见第一个就停)
        if (!loader.errors.isEmpty()) {
            throw new IllegalStateException("数据校验失败(共 " + loader.errors.size() + " 处):\n" + String.join("\n", loader.errors));
        }

        // 模组脚本（mods/<模组>/scripts/ 下的 .jar 或 .java）：所有数据加载完成后执行
        ModScriptLoader.runScripts(library, events, config);

        String textsJson = ModManager.loadWithMods("data/text_" + config.language + ".json", "text_" + config.language + ".json");
        TextBook texts = loader.loadTexts(textsJson);
        String fontScan = elementsJson + verbsJson + eventsJson + endingsJson + scenariosJson + textsJson;

        if (!FALLBACK_LANGUAGE.equals(config.language)) {
            String fallbackJson = ModManager.loadWithMods("data/text_" + FALLBACK_LANGUAGE + ".json", "text_" + FALLBACK_LANGUAGE + ".json");
            texts = texts.withFallback(loader.loadTexts(fallbackJson));
            fontScan += fallbackJson;
        }

        FileHandle fontFile = Gdx.files.internal(FONT_PATH);

        // 如果 jar 包里没有，尝试去 mods/Origin 里找
        if (!fontFile.exists()) {
            fontFile = Gdx.files.local("mods/Origin/" + FONT_PATH);
        }
        // 如果还没有，尝试在外部的 font 文件夹找
        if (!fontFile.exists()) {
            fontFile = Gdx.files.local(FONT_PATH);
        }
        // 如果实在没有，暴力向上找 assets
        if (!fontFile.exists()) {
            java.io.File current = new java.io.File(System.getProperty("user.dir"));
            for (int i = 0; i < 4; i++) {
                java.io.File test = new java.io.File(current, "assets/" + FONT_PATH);
                if (test.exists()) {
                    fontFile = Gdx.files.absolute(test.getAbsolutePath());
                    break;
                }
                current = current.getParentFile();
                if (current == null) break;
            }
        }

        if (!fontFile.exists()) {
            System.err.println("【致命错误】找遍了宇宙也找不到字体喵！");
        }

        ui = new Ui(fontFile, fontScan, texts);

        // 播放主菜单音乐
        AudioManager.getInstance().playBgm("audio/bgm_menu.ogg");

        showMainMenu();
    }

    public void loadFromData(SaveData data) {
        GameState state = new GameState(library, events);
        state.worldWidth = config.worldWidth;
        state.worldHeight = config.worldHeight;
        state.loadFromSave(data);
        // 传回调
        setScreen(new GameScreen(ui, state, config.speeds, this::showMainMenu));
    }

    // 确保这个方法存在，而且访问修饰符是 public
    public void showMainMenu() {
        setScreen(new StartScreen(ui, scenarios,
            sc -> startNewGame(sc),
            () -> {
                setScreen(new SaveLoadScreen(ui, SaveLoadScreen.Mode.LOAD, null, () -> showMainMenu()));
            }
        ));
    }

    private void startNewGame(ScenarioDef sc) {
        GameState state = new GameState(library, events);
        state.worldWidth = config.worldWidth;
        state.worldHeight = config.worldHeight;
        state.begin(sc);
        // 注意这里：去掉了 null 和旧参数，直接传回调
        setScreen(new GameScreen(ui, state, config.speeds, this::showMainMenu));
    }

    // ---------------------------------------------------------------- F5 热重载

    /** 热重载结果。ok=false 时 errors 列出全部校验/解析错误,现役数据一字未动。 */
    public static class ReloadResult {
        public final boolean ok;
        public final String summary;
        public final List<String> errors;

        ReloadResult(boolean ok, String summary, List<String> errors) {
            this.ok = ok;
            this.summary = summary;
            this.errors = errors;
        }
    }

    /**
     * 游戏内按 F5 触发:重新读取全部数据 JSON(与启动完全同路径,含模组),校验通过后
     * 原地合并进现役定义。config/texts/字体图集不重载(冻结)。
     */
    public ReloadResult reloadContent() {
        ContentLoader loader = new ContentLoader();
        try {
            String elementsJson  = ModManager.loadWithMods("data/elements.json", "elements.json");
            String verbsJson     = ModManager.loadWithMods("data/verbs.json", "verbs.json");
            String eventsJson    = ModManager.loadWithMods("data/events.json", "events.json");
            String endingsJson   = ModManager.loadWithMods("data/endings.json", "endings.json");
            String scenariosJson = ModManager.loadWithMods("data/scenarios.json", "scenarios.json");

            Library freshLib = loader.loadLibrary(elementsJson);
            loader.loadVerbs(verbsJson, freshLib);
            loader.loadEndings(endingsJson, freshLib);
            EventBook freshEvents = loader.loadEvents(eventsJson, freshLib);
            loader.validate(freshLib, freshEvents);
            ArrayList<ScenarioDef> freshScenarios = loader.loadScenarios(scenariosJson, freshLib, freshEvents);

            // 校验失败:一个字节都不应用,把全部错误带回去给日志面板
            if (!loader.errors.isEmpty()) {
                return new ReloadResult(false, null, new ArrayList<>(loader.errors));
            }

            applyContent(freshLib, freshEvents, freshScenarios);

            // 模组脚本可能改过 JSON 定义的元素,重载会覆盖回去;重新执行一遍套上。
            // (脚本自注册的定义不受重载影响;其内部全 try/catch 只记日志,重跑安全)
            ModScriptLoader.runScripts(library, events, config);

            // 语言文字表也随重载刷新(字体图集不变:新增字形的字仍需重启)
            if (ui != null) ui.setTexts(loadTextsBook(loader));

            String summary = "热重载完成: 卡牌 " + library.elements().size()
                + " / 行动 " + library.verbs().size()
                + " / 结局 " + library.endings().size()
                + " / 事件 " + freshEvents.all().size()
                + " / 开局 " + freshScenarios.size()
                + "(新增图片与界面文字立即生效;新字符字形需重启)";
            return new ReloadResult(true, summary, null);
        } catch (Exception e) {
            return new ReloadResult(false, null, List.of("重载失败(现役数据未变更): " + e.getMessage()));
        }
    }

    /** 读取当前语言的文字表(非中文时叠加中文兜底)。启动与热重载共用。 */
    private TextBook loadTextsBook(ContentLoader loader) {
        String textsJson = ModManager.loadWithMods("data/text_" + config.language + ".json", "text_" + config.language + ".json");
        TextBook texts = loader.loadTexts(textsJson);
        if (!FALLBACK_LANGUAGE.equals(config.language)) {
            String fallbackJson = ModManager.loadWithMods("data/text_" + FALLBACK_LANGUAGE + ".json", "text_" + FALLBACK_LANGUAGE + ".json");
            texts = texts.withFallback(loader.loadTexts(fallbackJson));
        }
        return texts;
    }

    /**
     * 静态校验(不应用):完整读取并解析全部数据 JSON,返回全部报错;没有错误返回空列表。
     * 不改动正在运行的游戏数据,供 Mod 管理器的"校验数据"按钮使用。
     */
    public List<String> validateContent() {
        ContentLoader loader = new ContentLoader();
        try {
            String elementsJson  = ModManager.loadWithMods("data/elements.json", "elements.json");
            String verbsJson     = ModManager.loadWithMods("data/verbs.json", "verbs.json");
            String eventsJson    = ModManager.loadWithMods("data/events.json", "events.json");
            String endingsJson   = ModManager.loadWithMods("data/endings.json", "endings.json");
            String scenariosJson = ModManager.loadWithMods("data/scenarios.json", "scenarios.json");
            Library lib = loader.loadLibrary(elementsJson);
            loader.loadVerbs(verbsJson, lib);
            loader.loadEndings(endingsJson, lib);
            EventBook evs = loader.loadEvents(eventsJson, lib);
            loader.validate(lib, evs);
            loader.loadScenarios(scenariosJson, lib, evs);
            return new ArrayList<>(loader.errors);
        } catch (Exception e) {
            List<String> out = new ArrayList<>(loader.errors);
            out.add("解析失败: " + e.getMessage());
            return out;
        }
    }

    /** 把全新解析的定义原地合并进现役对象:已有的 copyFrom(保持引用有效),新增的 add,消失的 remove。 */
    private void applyContent(Library freshLib, EventBook freshEvents, ArrayList<ScenarioDef> freshScenarios) {
        for (Element fe : freshLib.elements()) {
            Element cur = library.find(fe.id);
            if (cur != null) cur.copyFrom(fe);
            else library.add(fe);
        }
        java.util.List<String> stale = new ArrayList<>();
        for (Element e : library.elements()) if (!freshLib.has(e.id)) stale.add(e.id);
        for (String id : stale) library.removeElement(id);

        stale = new ArrayList<>();
        for (VerbDef fv : freshLib.verbs()) {
            VerbDef cur = library.findVerb(fv.id);
            if (cur != null) cur.copyFrom(fv);
            else library.addVerb(fv);
        }
        for (VerbDef v : library.verbs()) if (!freshLib.hasVerb(v.id)) stale.add(v.id);
        for (String id : stale) library.removeVerb(id);

        stale = new ArrayList<>();
        for (EndingDef fe : freshLib.endings()) {
            EndingDef cur = library.findEnding(fe.id);
            if (cur != null) cur.copyFrom(fe);
            else library.addEnding(fe);
        }
        for (EndingDef e : library.endings()) if (!freshLib.hasEnding(e.id)) stale.add(e.id);
        for (String id : stale) library.removeEnding(id);

        stale = new ArrayList<>();
        for (EventDef fe : freshEvents.all()) {
            EventDef cur = events.get(fe.id);
            if (cur != null) cur.copyFrom(fe);
            else events.add(fe);
        }
        for (EventDef e : events.all()) if (!freshEvents.has(e.id)) stale.add(e.id);
        for (String id : stale) events.remove(id);

        // 开局列表原地替换(StartScreen 持有同一个 List 引用)
        scenarios.clear();
        scenarios.addAll(freshScenarios);
    }

    @Override
    public void dispose() {
        if (getScreen() != null) getScreen().dispose();
        if (ui != null) ui.dispose();
        AudioManager.getInstance().dispose(); // 释放音频
    }
}
