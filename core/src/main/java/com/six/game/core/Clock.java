package com.six.game.core;

public class Clock {
    /** 倍速,如 0.75 / 1 / 1.5 / 2。 */
    public float speed = 1f;
    public boolean paused;

    /** 实际时间流速:暂停时为 0,否则取全局倍率(state.speedScale,set_speed 动作可改)。 */
    public float scale(GameState state) {
        return paused ? 0f : state.speedScale;
    }

    public void update(float rawDelta, GameState state) {
        float d = rawDelta * scale(state);
        if (d <= 0) return;
        state.tick(d);
    }
}
