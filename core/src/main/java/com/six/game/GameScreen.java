package com.six.game;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.Screen;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Batch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Group;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.scenes.scene2d.utils.DragAndDrop;
import com.badlogic.gdx.scenes.scene2d.utils.DragListener;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Scaling;
import com.badlogic.gdx.utils.ScreenUtils;
import com.badlogic.gdx.utils.viewport.FitViewport;
import com.six.game.core.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class GameScreen implements Screen {
    private static final float STAGE_W = 1280, STAGE_H = 720;
    private static final String KIND_CARD = "card";
    private static final String KIND_SLOT = "slot";
    private static final String KIND_WINDOW = "window";

    // --- 密教式地图小图标布局参数 ---
    private static final float TOKEN = 56f;      // 图标边长
    private static final Color TOKEN_BG = new Color(0.15f, 0.12f, 0.20f, 0.97f);
    private static final Color TOKEN_BG_HOVER = new Color(0.32f, 0.26f, 0.42f, 1f);

    private final Ui ui;
    private final GameState state;
    private final Clock clock = new Clock();

    private InputMultiplexer multiplexer;

    private final Stage worldStage = new Stage(new FitViewport(STAGE_W, STAGE_H));
    private final Stage uiStage = new Stage(new FitViewport(STAGE_W, STAGE_H));

    private final Group worldGroup = new Group();
    private final DragAndDrop dnd = new DragAndDrop();
    private final java.util.HashSet<String> seenIds = new java.util.HashSet<>();
    /** 右侧共享详情面板当前展示的局面(null = 面板收起)。 */
    private Situation selectedSituation;
    private WindowView detailPanel;

    private final InfoPanel infoPanel;
    private final LogPanel logPanel;
    private final Table speedBar = new Table();
    private final Label pausedLabel;
    private final Table dockTip;        // 地图小图标悬停提示(uiStage 顶层,跨坐标换算)
    private final Label dockTipLabel;
    private final Vector2 tmp = new Vector2();
    /** CS 式圆形进度环渲染器(TokenActor.draw 里临时切出 batch 绘制,懒创建)。 */
    private ShapeRenderer ringSr;

    private String selKind;
    private String selId;
    private float infoX, infoY;
    private String lastInfoTitle, lastInfoBody;

    private boolean dirty = true;
    private int lastSignature;
    private float grabX = CardActor.W / 2f, grabY = CardActor.H / 2f;

    private final Runnable onExitToMenu;

    public GameScreen(Ui ui, GameState state, float[] speeds, Runnable onExitToMenu) {
        this.ui = ui;
        this.state = state;
        this.onExitToMenu = onExitToMenu;

        this.infoPanel = new InfoPanel(ui);
        this.logPanel = new LogPanel(ui);
        this.pausedLabel = new Label(ui.texts.get("ui.paused", "已暂停"), ui.labelStyle(Color.SALMON));
        this.pausedLabel.setVisible(false);

        buildSpeedBar(speeds);
        dnd.setKeepWithinStage(false);

        worldGroup.setSize(state.worldWidth, state.worldHeight);
        worldGroup.addActor(new WorldBackground(ui, state.worldWidth, state.worldHeight));
        worldGroup.setPosition((STAGE_W - state.worldWidth) / 2f, (STAGE_H - state.worldHeight) / 2f);
        worldStage.addActor(worldGroup);

        Table uiRoot = new Table();
        uiRoot.setFillParent(true);
        uiRoot.add(speedBar).expandX().right().pad(8).row();
        uiRoot.add().expand().row();
        uiRoot.add(logPanel).width(LogPanel.W).left().bottom().pad(8); // 左下角:给右侧详情面板让位
        uiStage.addActor(uiRoot);
        uiStage.addActor(infoPanel);
        infoPanel.setVisible(false);

        setupWorldInput();

        multiplexer = new InputMultiplexer(uiStage, worldStage);
        Gdx.input.setInputProcessor(multiplexer);

        state.addListener((situation, event) -> {
            String key = "event." + event.id + ".result";
            if (ui.texts.has(key)) logPanel.add(ui.texts.get(key), ui);
            state.chronicle.addRecord(state.totalTime, ui.texts.get("ui.log_settle", "结算事件: ") + ui.texts.get("event." + event.id + ".name", event.id));
        });

        // 全局按键监听
        uiStage.addListener(new InputListener() {
            @Override
            public boolean keyDown(InputEvent event, int keycode) {
                if (keycode == Input.Keys.SPACE) {
                    if (state.disabledFeatures.contains("pause")) return true; // 被 disable("pause") 禁用
                    clock.paused = !clock.paused;
                    pausedLabel.setVisible(clock.paused);
                    return true;
                }
                if (keycode == Input.Keys.ESCAPE) {
                    openSystemMenu();
                    return true;
                }
                if (keycode == Input.Keys.F5) {
                    handleReload();
                    return true;
                }
                return false;
            }
        });

        // --- 左上角系统菜单按钮 ---
        Table topLeftTable = new Table();
        topLeftTable.setFillParent(true);
        topLeftTable.top().left().pad(8);

        TextButton modMenuBtn = new TextButton(ui.texts.get("ui.menu_btn", "☰ 系统菜单"), ui.buttonStyle());
        modMenuBtn.addListener(new ClickListener(Input.Buttons.LEFT) {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                openSystemMenu();
            }
        });

        topLeftTable.add(modMenuBtn).size(110, 34);
        uiStage.addActor(topLeftTable);

        // --- 密教式 UI:地图小图标 + 点开展开面板 + 悬停提示 ---
        dockTip = new Table();
        dockTipLabel = new Label("", ui.labelStyle(Color.GOLD));
        dockTip.add(dockTipLabel).pad(4, 8, 4, 8);
        dockTip.setBackground(ui.rect(new Color(0.10f, 0.08f, 0.14f, 0.95f)));
        dockTip.setTouchable(Touchable.disabled);
        dockTip.setVisible(false);
        uiStage.addActor(dockTip);

        if (state.situations.isEmpty()) {
            spawnInitialEvents();
        }
        String currentBgm = AudioManager.getInstance().getCurrentBgmPath();
        if (currentBgm == null || currentBgm.isEmpty() || currentBgm.equals("audio/bgm_menu.ogg")) {
            AudioManager.getInstance().playBgm("audio/bgm_game.ogg");
        }
    }

    // 👇 核心防御 1：坐标消毒剂
    private float sanitizeCoord(float val, float maxBound) {
        if (Float.isNaN(val) || Float.isInfinite(val)) return maxBound / 2f;
        // 如果超出世界地图边界 2000 像素，直接拉回中心
        if (val < -2000f || val > maxBound + 2000f) return maxBound / 2f;
        return val;
    }

    private void spawnInitialEvents() {
        float centerX = worldStage.getCamera().position.x;
        float centerY = worldStage.getCamera().position.y;

        EventDef genEvent = state.events.get("delta");
        if (genEvent != null) {
            Situation s = state.openEventWindow(genEvent, null, centerX + 300, centerY + 100);
            s.start();
        }

        EventDef timeEvent = state.events.get("time_A");
        if (timeEvent != null) {
            Situation s = state.openEventWindow(timeEvent, null, centerX + 300, centerY - 200);
            s.start();
        }

        state.chronicle.addRecord(0, ui.texts.get("ui.arrived", "已至。"));
    }

    /** 打开密教式系统菜单(独立全屏界面,风格同 ModEditorScreen)。 */
    private void openSystemMenu() {
        hideInfo();
        ((com.badlogic.gdx.Game) Gdx.app.getApplicationListener()).setScreen(
            new SystemMenuScreen(ui, state, this, onExitToMenu));
    }

    /**
     * F5 热重载:重读全部数据 JSON,校验通过才原地应用;失败则数据一字未动。
     * 结果与清理摘要写入左下角日志;成功后强制全量重建 UI,所有 actor 读到新定义。
     */
    private void handleReload() {
        Main.ReloadResult r = ((Main) Gdx.app.getApplicationListener()).reloadContent();
        if (!r.ok) {
            logPanel.add("【热重载失败】现役数据未变更:", ui);
            for (String e : r.errors) logPanel.add("· " + e, ui);
            return;
        }
        List<String> notes = state.purgeRemovedContent();
        dirty = true;
        logPanel.add(r.summary, ui);
        for (String n : notes) logPanel.add("· " + n, ui);
    }

    /** 供 Mod 管理器重载成功后调用:强制下一帧全量重建 UI。 */
    public void markDirtyForRebuild() {
        dirty = true;
    }

    private void buildSpeedBar(float[] speeds) {
        speedBar.add(pausedLabel).padRight(14);
        ButtonGroup<TextButton> group = new ButtonGroup<>();
        for (float s : speeds) {
            final float speed = s;
            TextButton b = new TextButton(speedLabel(speed), ui.buttonStyle());
            group.add(b);
            b.addListener(new ChangeListener() {
                @Override
                public void changed(ChangeEvent event, Actor actor) {
                    if (state.disabledFeatures.contains("speed")) return; // 被 disable("speed") 禁用
                    if (b.isChecked()) {
                        clock.speed = speed;
                        state.speedScale = speed; // set_speed 动作改的就是这个全局倍率
                    }
                }
            });
            speedBar.add(b).size(70, 34).padLeft(4);
            if (speed == state.speedScale) b.setChecked(true); // 与 set_speed 动作保持同步
        }
    }

    private static String speedLabel(float s) {
        return (s == (int) s ? String.valueOf((int) s) : String.valueOf(s)) + "x";
    }

    private void setupWorldInput() {
        worldStage.getRoot().addListener(new InputListener() {
            private float lastStageX, lastStageY;
            private boolean draggingView;

            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
                if (button == Input.Buttons.LEFT && (event.getTarget() == worldStage.getRoot() || event.getTarget() instanceof WorldBackground)) {
                    hideInfo();
                    // 密教式:点空白处收起右侧详情面板
                    if (selectedSituation != null) {
                        selectedSituation = null;
                        refreshDetailPanel();
                    }
                    return true;
                }
                if (button == Input.Buttons.RIGHT) {
                    if (event.getTarget() instanceof CardActor || event.getTarget() instanceof SlotActor) return false;
                    lastStageX = event.getStageX();
                    lastStageY = event.getStageY();
                    draggingView = true;
                    return true;
                }
                return false;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer) {
                if (draggingView) {
                    float dx = event.getStageX() - lastStageX;
                    float dy = event.getStageY() - lastStageY;
                    worldGroup.moveBy(dx, dy);
                    lastStageX = event.getStageX();
                    lastStageY = event.getStageY();
                }
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, int button) {
                draggingView = false;
            }

            @Override
            public boolean scrolled(InputEvent event, float x, float y, float amountX, float amountY) {
                OrthographicCamera cam = (OrthographicCamera) worldStage.getCamera();
                cam.zoom = Math.max(0.5f, Math.min(2.0f, cam.zoom + amountY * 0.1f));
                cam.update();
                return true;
            }
        });
    }

    private void rebuild() {
        dnd.clear();

        for (int i = worldGroup.getChildren().size - 1; i >= 0; i--) {
            Actor a = worldGroup.getChildren().get(i);
            if (!(a instanceof WorldBackground)) a.remove();
        }

        // 新出现的局面:事件窗自动顶到右侧共享面板,行动窗收成地图小图标
        for (Situation s : state.situations) {
            if (seenIds.add(s.situationId) && s.eventWindow) selectedSituation = s;
        }

        java.util.Set<ElementInstance> slotCards = new java.util.HashSet<>();
        for (Situation s : state.situations) {
            for (Slot slot : s.slots) {
                if (slot.content != null) slotCards.add(slot.content);
            }
        }

        buildTokens();

        for (ElementInstance c : state.cards) {
            if (slotCards.contains(c)) continue;
            CardActor a = new CardActor(ui, c);
            // 👇 核心防御 2：每次渲染前消毒卡牌坐标
            if (!Float.isNaN(c.x)) a.setPosition(sanitizeCoord(c.x, state.worldWidth), sanitizeCoord(c.y, state.worldHeight));
            addSource(a);
            addSelectOnClick(a);
            addCardRightClick(a);
            worldGroup.addActor(a);
        }

        refreshDetailPanel();
    }

    // ---------- 地图小图标(与卡牌同在世界层) ----------

    private void buildTokens() {
        for (Situation s : state.situations) {
            TokenActor t = new TokenActor(s);
            t.setPosition(sanitizeCoord(s.x, state.worldWidth), sanitizeCoord(s.y, state.worldHeight));
            worldGroup.addActor(t);

            final Situation fs = s;
            dnd.addTarget(new DragAndDrop.Target(t) {
                @Override
                public boolean drag(DragAndDrop.Source source, DragAndDrop.Payload payload, float x, float y, int pointer) {
                    return firstPlaceableSlot(fs, (ElementInstance) payload.getObject()) >= 0;
                }

                @Override
                public void drop(DragAndDrop.Source source, DragAndDrop.Payload payload, float x, float y, int pointer) {
                    ElementInstance card = (ElementInstance) payload.getObject();
                    int idx = firstPlaceableSlot(fs, card);
                    if (idx >= 0) {
                        detach(card);
                        fs.placeCard(idx, card);
                        selectedSituation = fs; // 密教式:把牌丢到图标上,面板当场展开
                        dirty = true;
                    }
                }
            });
        }
    }

    private int firstPlaceableSlot(Situation s, ElementInstance card) {
        if (card == null || card.locked) return -1;
        for (int i = 0; i < s.slots.size(); i++) {
            if (s.canPlace(i, card)) return i;
        }
        return -1;
    }

    // ---------- 右侧共享详情面板(密教式:固定右缘 ~29% 宽,点图标替换,点空白收起) ----------

    private void refreshDetailPanel() {
        if (detailPanel != null) {
            detailPanel.remove();
            detailPanel = null;
        }
        if (selectedSituation == null || !state.situations.contains(selectedSituation)) {
            selectedSituation = null;
            return;
        }
        WindowView v = new WindowView(ui, selectedSituation);
        v.align(Align.top); // 内容顶对齐:面板拉满整屏高时,下方留白
        v.setSize(v.getWidth(), STAGE_H - 52f); // 整屏高,顶部让出 52px 给右上角倍速栏,事件标题不再被遮挡
        addWindowClick(v);
        // 挂在世界层根节点(不在 worldGroup 里),由 render() 每帧锚定到屏幕右缘
        worldStage.addActor(v);
        detailPanel = v;

        for (SlotActor sa : v.slotActors) {
            addSlotTarget(sa);
            addSelectOnClick(sa);
            addSlotHover(sa);
            if (sa.cardActor != null) {
                addSource(sa.cardActor);
                addSelectOnClick(sa.cardActor);
                addCardRightClick(sa.cardActor);
            }
        }
    }

    /** 点击地图小图标:已选中则收起,否则切换到该局面(共享面板替换内容)。 */
    private void toggleSituation(Situation s) {
        selectedSituation = (selectedSituation == s) ? null : s;
        refreshDetailPanel();
    }

    /** 行动/事件窗图标:verbs.json/events.json 的 icon 字段(或文本键 slot/event.<id>.icon),没有返回 null。 */
    private Texture situationIcon(Situation s) {
        String path = null;
        if (s.eventWindow) {
            if (s.selected != null) {
                String key = "event." + s.selected.id + ".icon";
                if (ui.texts.has(key)) path = ui.texts.get(key, "");
                else if (s.selected.icon != null && !s.selected.icon.isEmpty()) path = s.selected.icon;
            }
        } else if (s.verbId != null) {
            String key = "slot." + s.verbId + ".icon";
            if (ui.texts.has(key)) path = ui.texts.get(key, "");
            else if (state.library.hasVerb(s.verbId)) {
                VerbDef v = state.library.verb(s.verbId);
                if (v.icon != null && !v.icon.isEmpty()) path = v.icon;
            }
        }
        return (path == null || path.isEmpty()) ? null : ui.texture(path);
    }

    private String situationTitle(Situation s) {
        if (s.eventWindow && s.selected != null) {
            return ui.texts.get("event." + s.selected.id + ".name", s.selected.id);
        }
        if (s.verbId != null) {
            return ui.texts.get("slot." + s.verbId + ".name", s.verbId);
        }
        return s.situationId;
    }

    // ---------- 悬停提示(地图小图标 + 面板槽位通用) ----------

    /** 世界层 actor 的悬停提示(坐标从世界层跨到 uiStage 显示)。 */
    private void showWorldTip(Actor a, String text) {
        dockTipLabel.setText(text);
        dockTip.pack();
        tmp.set(a.getWidth() + 6f, a.getHeight() / 2f - dockTip.getHeight() / 2f);
        a.localToStageCoordinates(tmp);            // actor → 世界 Stage 坐标
        worldStage.stageToScreenCoordinates(tmp);  // → 屏幕像素
        uiStage.screenToStageCoordinates(tmp);     // → uiStage 逻辑坐标
        dockTip.setPosition(
            Math.min(tmp.x, STAGE_W - dockTip.getWidth() - 4f),
            Math.max(4f, Math.min(tmp.y, STAGE_H - dockTip.getHeight() - 4f)));
        dockTip.setVisible(true);
        dockTip.toFront();
    }

    private void showDockTip(TokenActor t) {
        showWorldTip(t, situationTitle(t.s));
    }

    private void hideDockTip() {
        dockTip.setVisible(false);
    }

    /** 槽位悬停提示:名称 + 默认描述 + 接受条件(描述可用于剧情演出)。 */
    private String slotTipText(SlotActor sa) {
        Slot slot = sa.situation.slots.get(sa.index);
        boolean carrier = sa.situation.isSeed(sa.index);
        String nameKey = carrier ? "slot.carrier" : "slot." + slot.defId;
        StringBuilder sb = new StringBuilder(ui.texts.get(nameKey + ".name", slot.defId));
        if (ui.texts.has(nameKey + ".desc")) {
            sb.append('\n').append(ui.texts.get(nameKey + ".desc", ""));
        }
        if (carrier && !sa.situation.eventWindow) {
            sb.append('\n').append(ui.texts.get("ui.seed_hint", "放入卡牌开始"));
        } else if (!carrier) {
            if (!slot.accepts.isEmpty()) {
                sb.append('\n').append(ui.texts.get("ui.accepts", "接受")).append(": ").append(aspectList(slot.accepts));
            } else {
                sb.append('\n').append(ui.texts.get("ui.accepts_any", "接受任何卡牌"));
            }
        }
        return sb.toString();
    }

    private void addSlotHover(SlotActor sa) {
        sa.addListener(new InputListener() {
            @Override
            public void enter(InputEvent event, float x, float y, int pointer, Actor fromActor) {
                showWorldTip(sa, slotTipText(sa));
            }

            @Override
            public void exit(InputEvent event, float x, float y, int pointer, Actor toActor) {
                if (toActor == null || !toActor.isDescendantOf(sa)) hideDockTip();
            }
        });
    }

    // ---------- 图标本体 ----------

    private class TokenActor extends Table {
        final Situation s;

        TokenActor(Situation s) {
            this.s = s;
            setSize(TOKEN, TOKEN);
            setBackground(ui.rect(TOKEN_BG));
            setTouchable(Touchable.enabled);

            // 槽里有牌就展示牌面;没有就用 verbs.json/events.json 定义的小图标;
            // 都没有就展示完整名称,字号自动缩放到塞进小方块
            ElementInstance seed = s.slots.isEmpty() ? null : s.slots.get(0).content;
            Texture tex = (seed != null && seed.def.image != null && !seed.def.image.isEmpty())
                ? ui.texture(seed.def.image) : null;
            if (tex == null) tex = situationIcon(s);
            if (tex != null) {
                Image img = new Image(tex);
                img.setScaling(Scaling.fit);
                add(img).size(TOKEN - 10, TOKEN - 18).pad(5).row();
            } else {
                Label l = new Label(situationTitle(s), ui.labelStyle(Color.GOLD));
                l.setTouchable(Touchable.disabled);
                float avail = TOKEN - 12f;
                float w = l.getPrefWidth();
                if (w > avail && w > 0f) l.setFontScale(Math.max(0.3f, avail / w));
                add(l).expand().center().row();
            }

            addListener(new InputListener() {
                @Override
                public void enter(InputEvent event, float x, float y, int pointer, Actor fromActor) {
                    setBackground(ui.rect(TOKEN_BG_HOVER));
                    showDockTip(TokenActor.this);
                }

                @Override
                public void exit(InputEvent event, float x, float y, int pointer, Actor toActor) {
                    if (toActor == null || !toActor.isDescendantOf(TokenActor.this)) {
                        setBackground(ui.rect(TOKEN_BG));
                        hideDockTip();
                    }
                }
            });
            addListener(new ClickListener(Input.Buttons.LEFT) {
                @Override
                public void clicked(InputEvent event, float x, float y) {
                    toggleSituation(s);
                }
            });
            // 图标可在地图上拖动(移动后写回 s.x/s.y,随存档保存)
            addListener(new DragListener() {
                private float gx, gy;

                @Override
                public void dragStart(InputEvent event, float x, float y, int pointer) {
                    gx = x;
                    gy = y;
                }

                @Override
                public void drag(InputEvent event, float x, float y, int pointer) {
                    moveBy(x - gx, y - gy);
                    s.x = getX();
                    s.y = getY();
                }
            });
        }

        @Override
        public void act(float delta) {
            super.act(delta);
        }

        /** CS 式圆形进度环:运行中的事件在图标外圈画金色进度(临时切出 batch,用 ShapeRenderer 画弧)。 */
        @Override
        public void draw(Batch batch, float parentAlpha) {
            super.draw(batch, parentAlpha);
            if (!s.isRunning() || s.running.time <= 0) return;
            float frac = Math.min(1f, Math.max(0f, s.timer / s.running.time));
            batch.end();
            if (ringSr == null) ringSr = new ShapeRenderer();
            Gdx.gl.glEnable(GL20.GL_BLEND);
            ringSr.setProjectionMatrix(worldStage.getCamera().combined);
            tmp.set(getWidth() / 2f, getHeight() / 2f);
            localToStageCoordinates(tmp);
            float cx = tmp.x, cy = tmp.y;
            float inner = TOKEN * 0.5f, th = 5f; // 环带悬在 token 外圈,不遮挡图标/文字
            int seg = 48;
            ringSr.begin(ShapeRenderer.ShapeType.Filled); // annulus 手工拼三角形,Filled=GL_TRIANGLES
            // 轨道环带(半透明黑) → 进度环带(金色,自正上方顺时针)
            ringSr.setColor(0f, 0f, 0f, 0.55f * parentAlpha);
            annulus(ringSr, cx, cy, inner, inner + th, seg, 0f, 360f);
            ringSr.setColor(0.85f, 0.68f, 0.25f, 0.95f * parentAlpha);
            annulus(ringSr, cx, cy, inner, inner + th * frac, seg, -90f, 360f * frac);
            ringSr.end();
            Gdx.gl.glDisable(GL20.GL_BLEND);
            batch.begin();
        }
    }

    /** 用三角形近似画一个环带(内半径 inner,外半径 outer,自 startDeg 顺时针 sweepDeg 度)。不触碰圆心,不会盖住图标。 */
    private static void annulus(ShapeRenderer sr, float cx, float cy, float inner, float outer, int seg, float startDeg, float sweepDeg) {
        if (outer - inner < 0.01f) return;
        for (int i = 0; i < seg; i++) {
            float a0 = (float) Math.toRadians(startDeg + sweepDeg * i / seg);
            float a1 = (float) Math.toRadians(startDeg + sweepDeg * (i + 1) / seg);
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            sr.triangle(cx + c0 * inner, cy + s0 * inner, cx + c0 * outer, cy + s0 * outer, cx + c1 * outer, cy + s1 * outer);
            sr.triangle(cx + c0 * inner, cy + s0 * inner, cx + c1 * outer, cy + s1 * outer, cx + c1 * inner, cy + s1 * inner);
        }
    }

    // ---------- 拖拽 ----------

    private void addSource(CardActor actor) {
        dnd.addSource(new DragAndDrop.Source(actor) {
            @Override
            public DragAndDrop.Payload dragStart(InputEvent event, float x, float y, int pointer) {
                if (actor.card.locked) return null;
                // 👇 核心防御 3：防呆抓取坐标
                grabX = Float.isNaN(x) ? CardActor.W / 2f : x;
                grabY = Float.isNaN(y) ? CardActor.H / 2f : y;
                hideInfo();
                DragAndDrop.Payload p = new DragAndDrop.Payload();
                p.setObject(actor.card);
                p.setDragActor(new CardActor(ui, actor.card));
                actor.setVisible(false);
                return p;
            }

            @Override
            public void dragStop(InputEvent event, float x, float y, int pointer, DragAndDrop.Payload payload, DragAndDrop.Target target) {
                actor.setVisible(true);
                ElementInstance card = (ElementInstance) payload.getObject();

                if (target == null) {
                    detach(card);
                    Vector2 stagePos = new Vector2(event.getStageX(), event.getStageY());
                    worldGroup.stageToLocalCoordinates(stagePos);

                    // 👇 核心防御 4：落地坐标消毒
                    float rawX = stagePos.x - grabX;
                    float rawY = stagePos.y - grabY;

                    card.x = sanitizeCoord(rawX, state.worldWidth);
                    card.y = sanitizeCoord(rawY, state.worldHeight);
                    dirty = true;
                }
            }
        });
    }

    private void addSlotTarget(SlotActor sa) {
        dnd.addTarget(new DragAndDrop.Target(sa) {
            @Override
            public boolean drag(DragAndDrop.Source source, DragAndDrop.Payload payload, float x, float y, int pointer) {
                ElementInstance card = (ElementInstance) payload.getObject();
                if (sa.situation.slots.get(0).content == card) return false;
                return sa.situation.canPlace(sa.index, card);
            }

            @Override
            public void drop(DragAndDrop.Source source, DragAndDrop.Payload payload, float x, float y, int pointer) {
                ElementInstance card = (ElementInstance) payload.getObject();
                detach(card);
                sa.situation.placeCard(sa.index, card);
                dirty = true;
            }
        });
    }

    private void addCardRightClick(CardActor actor) {
        actor.addListener(new ClickListener(Input.Buttons.RIGHT) {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                if (state.isInAnySlot(actor.card)) {
                    detach(actor.card);
                    Vector2 stagePos = new Vector2(event.getStageX(), event.getStageY());
                    worldGroup.stageToLocalCoordinates(stagePos);
                    actor.card.x = sanitizeCoord(stagePos.x, state.worldWidth);
                    actor.card.y = sanitizeCoord(stagePos.y, state.worldHeight);
                    dirty = true;
                }
                event.stop();
            }
        });
    }

    private void detach(ElementInstance card) {
        for (Situation s : state.situations) {
            for (int i = 0; i < s.slots.size(); i++) {
                if (s.slots.get(i).content == card) {
                    s.takeCard(i);
                    return;
                }
            }
        }
    }

    private void addSelectOnClick(CardActor actor) {
        actor.addListener(new ClickListener(Input.Buttons.LEFT) {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                select(KIND_CARD, actor.card.instanceId, event);
            }
        });
    }

    private void addSelectOnClick(SlotActor actor) {
        actor.addListener(new ClickListener(Input.Buttons.LEFT) {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                if (event.getTarget() != actor) return;
                select(KIND_SLOT, actor.situation.slots.get(actor.index).id, event);
            }
        });
    }

    private void addWindowClick(WindowView view) {
        view.header.addListener(new ClickListener(Input.Buttons.LEFT) {
            @Override
            public void clicked(InputEvent event, float x, float y) {
                select(KIND_WINDOW, view.situation.situationId, event);
            }
        });
    }

    private void select(String kind, String id, InputEvent event) {
        selKind = kind;
        selId = id;
        infoX = event.getStageX();
        infoY = event.getStageY();
        lastInfoTitle = null;
        infoPanel.toFront();
    }

    private void hideInfo() {
        selKind = null;
        selId = null;
        infoPanel.setVisible(false);
    }

    private void refreshInfo() {
        if (selKind == null) return;
        String[] info;
        switch (selKind) {
            case KIND_CARD: info = cardInfo(selId); break;
            case KIND_SLOT: info = slotInfo(selId); break;
            default: info = windowInfo(selId); break;
        }
        if (info == null) { hideInfo(); return; }
        if (!info[0].equals(lastInfoTitle) || !info[1].equals(lastInfoBody)) {
            infoPanel.show(info[0], info[1]);
            infoPanel.place(infoX, infoY, STAGE_W, STAGE_H);
            lastInfoTitle = info[0];
            lastInfoBody = info[1];
        }
        infoPanel.setVisible(true);
    }

    private String[] cardInfo(String instanceId) {
        ElementInstance c = findCard(instanceId);
        if (c == null) return null;
        String title = ui.texts.get("element." + c.def.id + ".name", c.def.id);
        StringBuilder body = new StringBuilder(ui.texts.get("element." + c.def.id + ".desc", ""));

        Map<String, Integer> currentAspects = c.visibleAspects();
        if (!currentAspects.isEmpty()) {
            body.append("\n\n").append(ui.texts.get("ui.aspects", "词条")).append(": ").append(aspectList(currentAspects));
        }

        if (c.def.lifetime > 0) {
            body.append("\n").append(ui.texts.get("ui.lifetime", "寿命")).append(": ")
                .append((int) Math.ceil(Math.max(0f, c.remaining))).append(" ").append(ui.texts.get("ui.seconds", "秒"));
        }

        return new String[] { title, body.toString() };
    }

    private String[] slotInfo(String slotId) {
        Slot s = findSlot(slotId);
        if (s == null) return null;
        String title = ui.texts.get("slot." + s.defId + ".name", s.defId);
        StringBuilder body = new StringBuilder(ui.texts.get("slot." + s.defId + ".desc", ""));

        body.append("\n\n");
        if (state.library.hasVerb(s.defId)) {
            body.append(ui.texts.get("ui.seed_hint", "放入卡牌开始"));
        } else if (s.accepts.isEmpty()) {
            body.append(ui.texts.get("ui.accepts_any", "接受任何卡牌"));
        } else {
            body.append(ui.texts.get("ui.accepts", "接受")).append(": ").append(aspectList(s.accepts));
        }
        return new String[] { title, body.toString() };
    }

    private String[] windowInfo(String situationId) {
        Situation s = findSituation(situationId);
        if (s == null) return null;
        EventDef e = s.running != null ? s.running : s.selected;
        if (e == null) return new String[] { ui.texts.get("slot." + s.verbId + ".name", s.verbId), "" };
        return new String[] { ui.texts.get("event." + e.id + ".name", e.id), ui.texts.get("event." + e.id + ".desc", "") };
    }

    private String aspectList(Map<String, Integer> aspects) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : new TreeMap<>(aspects).entrySet()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(ui.texts.get("aspect." + e.getKey() + ".name", e.getKey())).append(" x").append(e.getValue());
        }
        return sb.toString();
    }

    private ElementInstance findCard(String instanceId) {
        for (ElementInstance c : state.cards) if (c.instanceId.equals(instanceId)) return c;
        return null;
    }

    private Slot findSlot(String slotId) {
        for (Situation s : state.situations)
            for (Slot slot : s.slots)
                if (slot.id.equals(slotId)) return slot;
        return null;
    }

    private Situation findSituation(String situationId) {
        for (Situation s : state.situations) if (s.situationId.equals(situationId)) return s;
        return null;
    }

    @Override
    public void render(float delta) {
        clock.update(delta, state);

        if (state.ending != null) {
            EndingDef def = state.library.ending(state.ending);
            ((com.badlogic.gdx.Game) Gdx.app.getApplicationListener()).setScreen(new EndingScreen(ui, state, def));
            return;
        }

        // 👇 核心防御 5：拖拽中绝对不重建！
        if (!dnd.isDragging() && (dirty || signature() != lastSignature)) {
            rebuild();
            lastSignature = signature();
            dirty = false;
        }
        refreshInfo();

        // 右侧详情面板:整屏高、右缘贴边;setTransform 把面板在世界里放大 z 倍,相机绘制时再 ÷z
        // → 屏幕尺寸恒定,缩放平移完全无关(等效于"独立窗口依附右侧")
        // (改 Table 尺寸没用——布局不会缩放内容;上一版写反成 1/z,越缩放偏差越大,正是"还是会缩放"的根因)
        if (detailPanel != null) {
            OrthographicCamera cam = (OrthographicCamera) worldStage.getCamera();
            float z = cam.zoom;
            float w = detailPanel.getWidth();
            detailPanel.setTransform(true);
            detailPanel.setOrigin(w, 0f); // 右下角为锚点
            detailPanel.setScale(z);      // 世界尺寸 ×z,相机绘制 ÷z → 屏幕尺寸恒定
            // 世界坐标中映射到"屏幕右下角"的那个点(锚点固定于此,面板向左上展开)
            detailPanel.setPosition(
                cam.position.x + (STAGE_W / 2f) * z - w,
                cam.position.y - (STAGE_H / 2f) * z);
        }

        if (dnd.isDragging()) {
            Actor a = dnd.getDragActor();
            if (a != null) {
                // 虚影挂到 worldStage 顶层(源/目标已全部回到世界系,缩放下判定一致)
                if (a.getStage() == null) worldStage.addActor(a);
                tmp.set(Gdx.input.getX(), Gdx.input.getY());
                worldStage.screenToStageCoordinates(tmp);

                // 👇 核心防御 6：虚影跟随鼠标时也要消毒
                float targetX = sanitizeCoord(tmp.x - grabX, STAGE_W);
                float targetY = sanitizeCoord(tmp.y - grabY, STAGE_H);
                a.setPosition(targetX, targetY);
            }
        }

        ScreenUtils.clear(0.06f, 0.05f, 0.08f, 1f);
        worldStage.act(delta);
        worldStage.draw();
        uiStage.act(delta);
        uiStage.draw();
    }

    private int signature() {
        int h = state.cards.size();
        for (ElementInstance c : state.cards) h = 31 * h + c.instanceId.hashCode() + (c.locked ? 1 : 0);
        for (Situation s : state.situations) {
            h = 31 * h + (s.isRunning() ? 1 : 0);
            h = 31 * h + s.slots.size();
            h = 31 * h + (s.selected == null ? 0 : s.selected.id.hashCode());
            for (Slot slot : s.slots) h = 31 * h + (slot.content == null ? 0 : slot.content.instanceId.hashCode());
        }
        return h;
    }

    @Override
    public void show() {
        if (multiplexer != null) {
            Gdx.input.setInputProcessor(multiplexer);
        }
    }
    @Override public void resize(int width, int height) {
        worldStage.getViewport().update(width, height, true);
        uiStage.getViewport().update(width, height, true);
    }
    @Override public void pause() {}
    @Override public void resume() {}
    @Override public void hide() {}
    @Override public void dispose() { worldStage.dispose(); uiStage.dispose(); if (ringSr != null) ringSr.dispose(); }
}
