package com.tongyongfanyi.config;

import com.tongyongfanyi.local.BundledRuntime;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 「本地引擎」子页：Ollama 进程本身的参数。
 *
 * <p>只包含本地模式用得到的项：运行时来源、设备、并行线程、本地思考、闲置释放。
 * 在线 API 模式用不到这些。修改只写进主页面共享的 draft/dirty，点「完成」统一提交。
 */
public class EngineScreen extends BaseSettingsScreen {
    private static final int FIELD_W = 180;
    private static final int FIELD_H = 20;
    private static final int ROW_GAP = 26;
    private static final int HEADER_GAP = 22;

    private static final List<Integer> THREADS = List.of(1, 2, 3, 4, 6, 8);
    /** CPU 推理线程数：0=自动(交给 Ollama)，其余是可选核心数，设小可给音效/系统留核 */
    private static final List<Integer> CPU_THREADS = List.of(0, 4, 6, 8, 10, 12, 14, 16, 18, 20);
    private static final List<Integer> IDLE_RELEASES = List.of(0, 5, 10, 15, 30, 60);
    /** 上下文长度候选：0=默认(桌面1536/手机512)，其余按 1K 等比递增，按显存能力选 */
    private static final List<Integer> NUM_CTX_OPTIONS = List.of(0, 1024, 2048, 4096, 8192, 16384);

    /** 把 token 数显示成 K，避免界面上一串 16384 这种长数字 */
    private static String ctxLabel(int value) {
        if (value <= 0) {
            return I18n.t("option.default");
        }
        return (value % 1024 == 0 ? value / 1024 : value) + "K";
    }

    private final ModConfig draft;
    private final Set<String> dirty;

    private int col;
    private int rowY;

    public EngineScreen(ModConfig draft, Set<String> dirty, Screen back) {
        super(I18n.c("title.engine"), back);
        this.draft = draft;
        this.dirty = dirty;
    }

    @Override
    protected void rebuild() {
        col = 0;
        rowY = baseY;

        section("section.runtime");
        put(runtimeModeButton(FIELD_H));
        put(deviceButton(FIELD_H));

        List<Integer> threadOptions = withCurrent(THREADS, draft.translationThreads);
        put(CycleButton.<Integer>builder(
                        value -> Component.literal(String.valueOf(value)),
                        draft.translationThreads)
                .withValues(threadOptions)
                .create(0, 0, FIELD_W, FIELD_H, I18n.c("field.local_threads"),
                        (btn, value) -> {
                            draft.translationThreads = value;
                            dirty.add("translationThreads");
                        }));

        put(cpuThreadsDropdown(FIELD_H));

        boolean[] think = {draft.localThinking};
        Button thinkButton = Button.builder(
                        stateText(I18n.t("field.local_thinking"), think[0]), btn -> {
                            think[0] = !think[0];
                            draft.localThinking = think[0];
                            dirty.add("localThinking");
                            btn.setMessage(stateText(I18n.t("field.local_thinking"), think[0]));
                        })
                .bounds(0, 0, FIELD_W, FIELD_H).build();
        thinkButton.setTooltip(Tooltip.create(I18n.c("tip.thinking_slow")));
        put(thinkButton);

        boolean[] visionThink = {draft.localVisionThinking};
        Button visionThinkButton = Button.builder(
                        stateText(I18n.t("field.vision_thinking"), visionThink[0]), btn -> {
                            visionThink[0] = !visionThink[0];
                            draft.localVisionThinking = visionThink[0];
                            dirty.add("localVisionThinking");
                            btn.setMessage(stateText(I18n.t("field.vision_thinking"), visionThink[0]));
                        })
                .bounds(0, 0, FIELD_W, FIELD_H).build();
        visionThinkButton.setTooltip(Tooltip.create(I18n.c("tip.vision_thinking")));
        put(visionThinkButton);

        List<Integer> idleOptions = withCurrent(IDLE_RELEASES, draft.idleReleaseMinutes);
        put(CycleButton.<Integer>builder(
                        value -> Component.literal(value <= 0
                                ? I18n.t("option.off")
                                : I18n.t("unit.minutes", value)),
                        draft.idleReleaseMinutes)
                .withValues(idleOptions)
                .create(0, 0, FIELD_W, FIELD_H, I18n.c("field.idle_release"),
                        (btn, value) -> {
                            draft.idleReleaseMinutes = value;
                            dirty.add("idleReleaseMinutes");
                        }));

        // 老配置里的 3072/6144 等旧档位不再塞进候选（会冒出非 K 整档），
        // CycleButton 的显示初始归到默认；玩家不动就保持原值，动一下才写回新档。
        List<Integer> ctxOptions = NUM_CTX_OPTIONS;
        int ctxInitial = NUM_CTX_OPTIONS.contains(draft.localNumCtx) ? draft.localNumCtx : 0;
        CycleButton<Integer> ctxBtn = CycleButton.<Integer>builder(
                        value -> Component.literal(ctxLabel(value)),
                        ctxInitial)
                .withValues(ctxOptions)
                .withTooltip(v -> Tooltip.create(I18n.c("tip.num_ctx")))
                .create(0, 0, FIELD_W, FIELD_H, I18n.c("field.num_ctx"),
                        (btn, value) -> {
                            draft.localNumCtx = value;
                            dirty.add("localNumCtx");
                        });
        put(ctxBtn);

        baseY = rowY + (col == 0 ? 0 : ROW_GAP);
    }

    /** CPU 线程数下拉框：0 显示「自动」，其余显示具体核心数 */
    private DropdownWidget<Integer> cpuThreadsDropdown(int h) {
        List<Integer> values = withCurrent(CPU_THREADS, draft.localCpuThreads);
        List<String> labels = new java.util.ArrayList<>(values.size());
        for (int v : values) {
            labels.add(v <= 0 ? I18n.t("option.auto") : String.valueOf(v));
        }
        int selected = values.indexOf(draft.localCpuThreads);
        if (selected < 0) {
            selected = 0;
        }
        DropdownWidget<Integer> dropdown = new DropdownWidget<>(0, 0, FIELD_W, h,
                Component.literal(labels.get(selected)), values, labels, selected,
                value -> {
                    draft.localCpuThreads = value;
                    dirty.add("localCpuThreads");
                }, this);
        // 按钮上直接写标题，否则只显示「自动」/数字，玩家认不出这是 CPU 线程数
        dropdown.setButtonPrefix(I18n.t("field.cpu_threads") + "：");
        dropdown.setTooltip(Tooltip.create(I18n.c("tip.cpu_threads")));
        return dropdown;
    }

    private CycleButton<String> deviceButton(int h) {
        boolean gpu = BundledRuntime.gpuAvailable();
        List<String> options = gpu ? List.of("auto", "gpu", "cpu") : List.of("auto", "cpu");
        String current = options.contains(draft.device) ? draft.device : "auto";
        return CycleButton.<String>builder(
                        value -> Component.literal(deviceLabel(value, gpu)), current)
                .withValues(options)
                .create(0, 0, FIELD_W, h, I18n.c("field.device"),
                        (btn, value) -> {
                            draft.device = value;
                            dirty.add("device");
                        });
    }

    private String deviceLabel(String value, boolean gpu) {
        return switch (value) {
            case "gpu" -> I18n.t(gpu ? "device.gpu" : "device.gpu.na");
            case "cpu" -> I18n.t("device.cpu");
            default -> I18n.t(gpu ? "device.auto.gpu" : "device.auto.cpu");
        };
    }

    private CycleButton<String> runtimeModeButton(int h) {
        List<String> options = List.of("auto", "bundled");
        String current = options.contains(draft.runtimeMode) ? draft.runtimeMode : "auto";
        return CycleButton.<String>builder(
                        value -> Component.literal(I18n.t("option.runtime_mode." + value)), current)
                .withValues(options)
                .create(0, 0, FIELD_W, h, I18n.c("field.runtime_mode"),
                        (btn, value) -> {
                            draft.runtimeMode = value;
                            dirty.add("runtimeMode");
                        });
    }

    private static List<Integer> withCurrent(List<Integer> presets, int current) {
        if (presets.contains(current)) {
            return presets;
        }
        List<Integer> values = new ArrayList<>(presets);
        values.add(current);
        Collections.sort(values);
        return values;
    }

    private void section(String key) {
        if (col != 0) {
            col = 0;
            rowY += ROW_GAP;
        }
        sectionHeaders.add(new LabelPos(I18n.t(key), rowY + 4));
        rowY += HEADER_GAP;
    }

    private <T extends AbstractWidget> void put(T w) {
        w.setX(columnX(col));
        w.setY(rowY);
        addRenderableWidget(w);
        if (++col >= columns()) {
            col = 0;
            rowY += ROW_GAP;
        }
    }
}
