package com.six.game;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Screen;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.ui.Label;
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.utils.ScreenUtils;
import com.badlogic.gdx.utils.viewport.FitViewport;

import java.util.ArrayList;
import java.util.List;

/**
 * Mod 管理器:列出 mods/ 下的模组、一键热重载游戏数据(同游戏内 F5)、
 * 以及"不应用"的静态校验(把所有报错一次性列出来)。风格同 SystemMenuScreen。
 */
public class ModManagerScreen implements Screen {
    private final Stage stage = new Stage(new FitViewport(1280, 720));
    private final Ui ui;
    private final Runnable onBack;
    private final Label result;
    private final ScrollPane resultScroll;

    public ModManagerScreen(Ui ui, Runnable onBack) {
        this.ui = ui;
        this.onBack = onBack;

        Table root = new Table();
        root.setFillParent(true);
        root.setBackground(ui.rect(new Color(0.12f, 0.14f, 0.18f, 1f)));
        stage.addActor(root);

        Table window = new Table();
        window.setBackground(ui.rect(new Color(0.2f, 0.16f, 0.26f, 1f)));
        window.pad(28);

        window.add(new Label(ui.texts.get("ui.mod_manager_title", "🛠️ Mod 管理"), ui.labelStyle(Color.GOLD))).padBottom(18).row();

        // 模组列表
        Table list = new Table();
        List<String> mods = listMods();
        if (mods.isEmpty()) {
            list.add(new Label(ui.texts.get("ui.mod_manager_empty", "(没有找到 mods 文件夹或里面没有模组)"), ui.labelStyle(Color.GRAY))).left().row();
        } else {
            list.add(new Label(ui.texts.get("ui.mod_manager_found", "已装模组:"), ui.labelStyle(Color.WHITE))).left().padBottom(6).row();
            for (String m : mods) {
                list.add(new Label("· " + m, ui.labelStyle(Color.LIGHT_GRAY))).left().row();
            }
        }
        ScrollPane listScroll = new ScrollPane(list);
        listScroll.setFadeScrollBars(false);
        window.add(listScroll).width(640).maxHeight(150).padBottom(14).row();

        // 操作按钮
        Table btnRow = new Table();
        btnRow.add(menuBtn(ui.texts.get("ui.mod_reload", "🔥 热重载游戏数据"), this::doReload)).width(210).height(48).padRight(10);
        btnRow.add(menuBtn(ui.texts.get("ui.mod_validate", "✅ 校验数据(不应用)"), this::doValidate)).width(210).height(48).padRight(10);
        btnRow.add(menuBtn(ui.texts.get("ui.mod_open_folder", "📂 打开 Mod 文件夹"), this::openFolder)).width(190).height(48);
        window.add(btnRow).padBottom(10).row();
        window.add(menuBtn(ui.texts.get("ui.mod_advanced", "🧰 打开高级制作器(Mod 编辑器)"), this::openEditor)).width(610).height(48).padBottom(8).row();
        window.add(menuBtn(ui.texts.get("ui.back", "返回"), onBack)).width(300).height(48).row();

        root.add(window).row();

        // 结果输出区
        result = new Label("", ui.labelStyle(new Color(0.85f, 0.85f, 0.75f, 1f)));
        result.setWrap(true);
        Table resultTable = new Table();
        resultTable.add(result).width(760).pad(10).top().left();
        resultScroll = new ScrollPane(resultTable);
        resultScroll.setFadeScrollBars(false);
        window.add(resultScroll).width(780).height(180).padTop(6);

        // ESC 返回
        stage.addListener(new InputListener() {
            @Override
            public boolean keyDown(InputEvent event, int keycode) {
                if (keycode == com.badlogic.gdx.Input.Keys.ESCAPE) {
                    onBack.run();
                    return true;
                }
                return false;
            }
        });
    }

    private TextButton menuBtn(String text, Runnable action) {
        TextButton b = new TextButton(text, ui.buttonStyle());
        b.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeEvent event, Actor actor) {
                action.run();
            }
        });
        return b;
    }

    /** 列出 mods/ 下的模组文件夹名。 */
    private List<String> listMods() {
        List<String> names = new ArrayList<>();
        try {
            com.badlogic.gdx.files.FileHandle dir = Gdx.files.local("mods");
            if (dir.isDirectory()) {
                for (com.badlogic.gdx.files.FileHandle f : dir.list()) {
                    if (f.isDirectory()) names.add(f.name());
                }
            }
        } catch (Throwable ignored) {
        }
        return names;
    }

    /** 热重载(与游戏内 F5 相同的管线):成功应用并刷新 UI,失败则一字不应用。 */
    private void doReload() {
        Main main = (Main) Gdx.app.getApplicationListener();
        Main.ReloadResult r = main.reloadContent();
        StringBuilder sb = new StringBuilder();
        if (r.ok) {
            sb.append(r.summary).append("\n");
            GameScreen gs = currentGameScreen();
            if (gs != null) gs.markDirtyForRebuild();
        } else {
            sb.append(ui.texts.get("ui.mod_reload_failed", "【热重载失败】现役数据未变更:")).append("\n");
            for (String e : r.errors) sb.append("· ").append(e).append("\n");
        }
        result.setText(sb.toString());
        resultScroll.setScrollY(0f);
    }

    /** 静态校验:完整解析全部 JSON 并汇总报错,但不改动正在运行的游戏。 */
    private void doValidate() {
        Main main = (Main) Gdx.app.getApplicationListener();
        List<String> errors = main.validateContent();
        StringBuilder sb = new StringBuilder();
        if (errors.isEmpty()) {
            sb.append(ui.texts.get("ui.mod_validate_ok", "校验通过:没有发现错误喵。")).append("\n");
        } else {
            sb.append(ui.texts.get("ui.mod_validate_fail", "发现 " + errors.size() + " 处错误:")).append("\n");
            for (String e : errors) sb.append("· ").append(e).append("\n");
        }
        result.setText(sb.toString());
        resultScroll.setScrollY(0f);
    }

    private void openFolder() {
        try {
            com.badlogic.gdx.files.FileHandle mods = Gdx.files.local("mods");
            if (!mods.exists()) Gdx.files.local("mods").mkdirs();
            java.awt.Desktop.getDesktop().open(mods.file());
        } catch (Throwable t) {
            result.setText("[打开失败] " + t.getMessage());
        }
    }

    private void openEditor() {
        ((com.badlogic.gdx.Game) Gdx.app.getApplicationListener()).setScreen(new ModEditorScreen(ui));
    }

    private GameScreen currentGameScreen() {
        com.badlogic.gdx.Screen s = ((com.badlogic.gdx.Game) Gdx.app.getApplicationListener()).getScreen();
        return s instanceof GameScreen ? (GameScreen) s : null;
    }

    @Override
    public void show() {
        Gdx.input.setInputProcessor(stage);
    }

    @Override
    public void render(float delta) {
        ScreenUtils.clear(0.06f, 0.05f, 0.08f, 1f);
        stage.act(delta);
        stage.draw();
    }

    @Override
    public void resize(int width, int height) {
        stage.getViewport().update(width, height);
    }

    @Override
    public void pause() {
    }

    @Override
    public void resume() {
    }

    @Override
    public void hide() {
        Gdx.input.setInputProcessor(null);
    }

    @Override
    public void dispose() {
        stage.dispose();
    }
}
