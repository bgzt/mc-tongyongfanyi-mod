package com.tongyongfanyi.config;

/**
 * 需要参与全局快捷键联动的设置页都要实现这个接口。
 *
 * <p>客户端在两处按界面类型判断：录键时不能抢快捷键（{@link #isCapturingKey()}），
 * 以及按切换键时同步「显示原文」按钮文字（{@link #syncShowOriginalFromHotkey(boolean)}）。
 * 以前只判断 {@code SettingsScreen} 单一类型；快捷键拆到独立子页后改为判断本接口，
 * 避免「在子页改键时快捷键误触发」或「在子页按切换键按钮不同步」。
 */
public interface HotkeyAwareScreen {
    /** 是否正在录制某个键；为 true 时全局快捷键让位给按键录制 */
    boolean isCapturingKey();

    /** 游戏内按下「显示原文」切换键时调用，子页据此把按钮文字同步成真实状态 */
    void syncShowOriginalFromHotkey(boolean showingOriginal);
}
