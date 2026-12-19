package com.tongyongfanyi.config;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 「翻译内容」子页：翻哪些类型的文字、以及智能过滤的阈值。
 *
 * <p>从主设置页拆出来的一整组开关。这里的修改只写进主页面共享的 {@code draft/dirty}，
 * 点主页面「完成」才统一提交 —— 和后端、优先级子页行为一致。
 */
public class ScopeScreen extends BaseSettingsScreen {
    private static final int FIELD_W = 180;
    private static final int FIELD_H = 20;
    private static final int ROW_GAP = 26;
    private static final int HEADER_GAP = 22;

    private final ModConfig draft;
    private final Set<String> dirty;

    private int col;
    private int rowY;

    /** 最短翻译字数的候选：0/1/2/3/4/6，0 表示不限制 */
    private static final List<Integer> MIN_LEN = List.of(0, 1, 2, 3, 4, 6);

    public ScopeScreen(ModConfig draft, Set<String> dirty, Screen back) {
        super(I18n.c("title.scope"), back);
        this.draft = draft;
        this.dirty = dirty;
    }

    @Override
    protected void rebuild() {
        col = 0;
        rowY = baseY;

        section("section.scope");
        row(toggle(I18n.t("toggle.smart"), draft.smartTranslate, on -> {
            draft.smartTranslate = on;
            dirty.add("smartTranslate");
        }));
        row(toggle(I18n.t("toggle.chat"),
                draft.translateGameMessages && draft.translateChatMessages, on -> {
            draft.translateGameMessages = on;
            draft.translateChatMessages = on;
            dirty.add("translateGameMessages");
            dirty.add("translateChatMessages");
        }));
        row(toggle(I18n.t("toggle.tooltip"), draft.translateItemTooltips, on -> {
            draft.translateItemTooltips = on;
            dirty.add("translateItemTooltips");
        }));
        row(toggle(I18n.t("toggle.speaker"), draft.keepSpeakerNames, on -> {
            draft.keepSpeakerNames = on;
            dirty.add("keepSpeakerNames");
        }));
        row(toggle(I18n.t("toggle.singleword"), draft.translateSingleWords, on -> {
            draft.translateSingleWords = on;
            dirty.add("translateSingleWords");
        }));
        row(toggle(I18n.t("toggle.screentext"), draft.translateScreenText, on -> {
            draft.translateScreenText = on;
            dirty.add("translateScreenText");
        }));
        row(toggle(I18n.t("toggle.sign"), draft.translateSignText, on -> {
            draft.translateSignText = on;
            dirty.add("translateSignText");
        }));
        row(toggle(I18n.t("toggle.book"), draft.translateBookText, on -> {
            draft.translateBookText = on;
            dirty.add("translateBookText");
        }));
        row(toggle(I18n.t("toggle.merge_line"), draft.mergeWholeLine, on -> {
            draft.mergeWholeLine = on;
            dirty.add("mergeWholeLine");
        }));

        section("section.filter");
        row(toggle(I18n.t("field.skip_chinese"), draft.skipIfContainsChinese, on -> {
            draft.skipIfContainsChinese = on;
            dirty.add("skipIfContainsChinese");
        }));
        List<Integer> lens = MIN_LEN.contains(draft.minLength)
                ? MIN_LEN : withCurrent(draft.minLength);
        row(CycleButton.<Integer>builder(
                        value -> Component.literal(value <= 0
                                ? I18n.t("option.off")
                                : I18n.t("unit.chars", value)),
                        draft.minLength)
                .withValues(lens)
                .create(0, 0, FIELD_W, FIELD_H, I18n.c("field.min_length"),
                        (btn, value) -> {
                            draft.minLength = value;
                            dirty.add("minLength");
                        }));
        baseY = rowY;
    }

    private static List<Integer> withCurrent(int current) {
        List<Integer> values = new ArrayList<>(MIN_LEN);
        values.add(current);
        values.sort(Integer::compareTo);
        return values;
    }

    private void section(String key) {
        sectionHeaders.add(new LabelPos(I18n.t(key), rowY + 4));
        rowY += HEADER_GAP;
    }

    /** 单列铺一行 */
    private <T extends AbstractWidget> void row(T w) {
        w.setX(contentX());
        w.setY(rowY);
        addRenderableWidget(w);
        rowY += ROW_GAP;
    }
}
