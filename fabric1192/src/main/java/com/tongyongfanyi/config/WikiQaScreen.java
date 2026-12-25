package com.tongyongfanyi.config;








import com.mojang.blaze3d.vertex.PoseStack;
import com.tongyongfanyi.compat.Gfx;
import com.tongyongfanyi.compat.CharacterEvent;
import com.tongyongfanyi.compat.KeyEvent;
import com.tongyongfanyi.compat.MouseButtonEvent;
import com.tongyongfanyi.compat.FyButton;
import com.tongyongfanyi.compat.Tooltips;
import com.tongyongfanyi.TongyongfanyiClient;
import com.tongyongfanyi.translate.TranslationManager;
import com.tongyongfanyi.translate.TranslationHelper;
import com.tongyongfanyi.translate.Glossary;
import com.tongyongfanyi.wiki.WikiQaEngine;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import com.tongyongfanyi.compat.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Wiki 问答的侧边聊天框：像聊天栏一样从屏幕一侧弹出，游戏画面照常可见、可继续操作。
 *
 * <p>不是独立设置页——打开后只有一个贴在边缘的小面板，输入框自动聚焦在面板顶部，
 * 直接打字回车就能提问，答案显示在下方可滚动区域。只有点右上角"×"才关闭面板；
 * Esc / B 键都不关闭（B 只切鼠标控制权，Esc 退回浮层或交回底层界面）。
 * 停靠角、边距、宽度、高度都能在设置子页里改。
 *
 * <p>26.2 注意事项：
 * <ul>
 *   <li>覆写 {@link #extractBackground} 只画极淡遮罩，保证游戏画面仍可见；</li>
 *   <li>回答文字包在 {@code beginSelfDraw/endSelfDraw} 里，防止英文专名被屏幕翻译钩子翻回中文；</li>
 *   <li>鼠标用 {@link MouseButtonEvent}，键盘用 {@link KeyEvent}。</li>
 * </ul>
 *
 * <p><b>联网边界</b>：打开不联网；只有回车/点提问才调用引擎（引擎内部才发请求）。
 */
public class WikiQaScreen extends Screen {
    /**
     * 当前面板实例（三态共用同一份对话数据）：
     * null=完全关闭；非 null 且不是当前 screen=浮层态（HUD 只读绘制、不抢光标、游戏照常操作）；
     * 非 null 且是当前 screen=交互态（光标出现、可打字点按钮）。
     */
    private static WikiQaScreen active;
    public static WikiQaScreen active() {
        return active;
    }
    /**
     * 浮层态之下被"寄生"的界面（物品栏等；世界内为 null）。
     * 浮层→交互时记下它，交互→浮层时恢复，避免把玩家原来的界面弄丢。
     */
    private static Screen floatingBackScreen;

    /**
     * 唯一允许彻底关闭面板的标志：只有玩家点右上角 × 才置 true。
     * Esc / 快捷键 / 系统 onClose 一律不销毁面板（只退回浮层或忽略），
     * 避免"按一下键面板就没了"这类反复出现的关闭 bug。
     */
    private boolean closeRequested;

    /** 打开/关闭面板。切换时不销毁实例，对话历史保留。 */
    public static void setActive(WikiQaScreen s) {
        active = s;
        if (s == null) {
            floatingInputFocused = false;
            floatingBackScreen = null;
        }
    }
    /** 当前实例是否正作为 Screen 打开（交互态）。改名避开 ContainerEventHandler.isFocused()。 */
    public static boolean isInteractive() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return active != null && mc != null && mc.gui != null && mc.screen == active;
    }

    /**
     * 可交互浮层：面板已打开、但当前是别的 Screen（物品栏等）——像 JEI 那样浮在界面之上，
     * 底层界面照常操作，点面板区域才由面板接管。
     */
    public static boolean isFloating() {
        return active != null && !isInteractive();
    }

    /** 浮层态下输入框是否持有键盘焦点（点面板输入框才置 true，点面板外/Esc 释放） */
    private static boolean floatingInputFocused;
    public static boolean hasFloatingFocus() {
        return floatingInputFocused && isFloating();
    }

    /**
     * 输入框是否正在持有键盘焦点（交互态看 EditBox，浮层态看我们自己的焦点标记）。
     * 供全局快捷键判断「玩家正在面板里打字」用：此时所有快捷键都该让开，
     * 让字母正常打进输入框，而不是触发截图/重译等动作。
     */
    public static boolean isTextInputFocused() {
        WikiQaScreen s = active;
        if (s == null || s.input == null) {
            return false;
        }
        return isInteractive() ? s.input.isFocused() : hasFloatingFocus();
    }

    /** 供快捷键/浮层点击设置焦点；同步到 EditBox 以便光标正常显示 */
    public static void setFloatingInputFocused(boolean focus) {
        floatingInputFocused = focus;
        WikiQaScreen s = active;
        if (s != null && s.input != null) {
            s.input.setFocus(focus);
        }
    }

    /**
     * 浮层态 → 交互态：让面板成为当前 Screen，光标进面板、可打字点按钮。
     * 由 Wiki 快捷键在"面板已存在但处于浮层态"时调用（B 只切控制权，永不关面板）。
     * 记下当前底层界面，之后退回浮层时恢复，避免把物品栏等界面弄丢。
     */
    public static void enterInteractive() {
        WikiQaScreen s = active;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (s == null || mc == null) {
            return;
        }
        if (mc.gui != null) {
            floatingBackScreen = mc.screen == s ? floatingBackScreen : mc.screen;
        }
        setFloatingInputFocused(false);
        // 用 setScreenAndShow：问答面板开关需立即显示光标，之前试过 gui.setScreen 光标不到位
        mc.setScreen(s);
    }

    /**
     * 交互态 → 浮层态：关掉 Screen、光标回游戏，但面板继续画在 HUD 上，对话不销毁。
     * 恢复进交互态之前记录的底层界面（世界内为 null）。
     */
    public static void backToFloatingPublic() {
        WikiQaScreen s = active;
        if (s == null) {
            return;
        }
        setFloatingInputFocused(false);
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null) {
            mc.setScreen(floatingBackScreen);
        }
    }

    private static final int LINE_H = 10;
    private static final int PAD = 5;
    private static final int TITLE_H = 12;
    private static final int INPUT_H = 16;
    private static final int BTN_W = 26;
    private static final int THINK_W = 20;
    private static final int ROW_GAP = 2;
    private static final int BTN_H = 14;
    /** 答案区右侧滚动条宽度 + 与文字的间隔 */
    private static final int SB_W = 5;
    private static final int SB_GAP = 3;
    /** 右上角关闭按钮边长（标题栏右端，唯一关闭入口） */
    private static final int CLOSE_SZ = 14;

    private final Screen parent;
    private final WikiQaEngine engine;
    private final com.tongyongfanyi.wiki.VisionEngine vision;
    private final com.tongyongfanyi.translate.TranslationManager manager;
    private final ModConfig config;

    private EditBox input;
    private Button askButton;
    private Button thinkButton;
    private Button visionButton;
    private Button copyButton;
    private Button clearButton;
    private FyButton closeButton;
    private net.minecraft.client.gui.components.CycleButton<String> modeButton;
    /** 回答引擎切换：本地模型 / 在线 API（强模型直接整理答案） */
    private net.minecraft.client.gui.components.CycleButton<String> engineButton;

    /** 面板矩形（每次 init 按配置算一次，渲染/点击共用） */
    private int panelX, panelY, panelW, panelH;
    /** 上次 layoutPanel 时的窗口尺寸：浮层每帧绘制时避免重复布局覆盖拖拽中的坐标 */
    private int laidOutW = -1, laidOutH = -1;
    /** 工具栏（第二行起）实际占用行数与底边 y，随面板宽度自动换行变化 */
    private int toolbarRows = 1, toolbarBottom;

    /** 一轮对话：玩家的问题 + 该问题的答案行。逐轮追加，不互相覆盖。 */
    private static final class Turn {
        final String question;
        final List<FormattedCharSequence> answer = new ArrayList<>();
        /** answer 折行时用的答案区宽度；宽度变了必须重折，否则缩放窗口后文字挤在旧宽度里 */
        int answerWrapW = -1;
        /** 答案纯文本字数（用于历史裁剪上限统计） */
        int answerChars;
        /** 该轮答案的来源标题与链接（答案末尾渲染成可点击行） */
        final List<String> sourceTitles = new ArrayList<>();
        final List<String> sourceUrls = new ArrayList<>();
        /** 该轮关联的本地世界坐标（识图识别到的 NPC 真实位置），渲染成可点击行 → 本地光柱 */
        double[] coord;
        /** 答案原文（模型输出，含英文专名） */
        String rawAnswer = "";
        /** 整段走翻译流程(en→zh)得到的中文译文；null=还没翻完/失败，此时回退显示原文 */
        volatile String translatedAnswer = null;
        Turn(String question) {
            this.question = question;
        }
        int chars() {
            return question.length() + answerChars;
        }
    }

    /** 历史持久化条目（Gson 序列化用） */
    private static final class HistoryEntry {
        String question;
        String answer;
        List<String> titles = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        HistoryEntry() {
        }
        HistoryEntry(Turn t) {
            question = t.question;
            answer = t.rawAnswer;
            titles.addAll(t.sourceTitles);
            urls.addAll(t.sourceUrls);
        }
    }

    /** 完整对话历史（静态共享：关闭再打开不丢；跨游戏重启从磁盘恢复；只有「清除」按钮会清空） */
    private static final List<Turn> turns = new ArrayList<>();
    private static boolean historyLoaded = false;
    private static final com.google.gson.Gson HISTORY_GSON =
            new com.google.gson.GsonBuilder().setPrettyPrinting().create();

    /** 历史文件路径：config/tongyongfanyi/wiki_history.json */
    private static Path historyPath() {
        return net.fabricmc.loader.api.FabricLoader.getInstance()
                .getConfigDir().resolve("tongyongfanyi").resolve("wiki_history.json");
    }

    /** 从磁盘恢复历史（只在首次访问时加载一次） */
    private static synchronized void ensureHistoryLoaded() {
        if (historyLoaded) {
            return;
        }
        historyLoaded = true;
        try {
            Path p = historyPath();
            if (!Files.exists(p)) {
                return;
            }
            HistoryEntry[] arr = HISTORY_GSON.fromJson(Files.readString(p), HistoryEntry[].class);
            if (arr == null) {
                return;
            }
            for (HistoryEntry e : arr) {
                if (e == null || e.question == null) {
                    continue;
                }
                Turn t = new Turn(e.question);
                if (e.answer != null && !e.answer.isBlank()) {
                    t.rawAnswer = e.answer;
                    t.answerChars = e.answer.length();
                    // 不预折行：渲染时按面板实际宽度动态折（见 flatConversation）
                }
                if (e.titles != null) {
                    t.sourceTitles.addAll(e.titles);
                }
                if (e.urls != null) {
                    t.sourceUrls.addAll(e.urls);
                }
                turns.add(t);
            }
        } catch (Exception ignored) {
            // 历史文件损坏就当没有，不影响问答
        }
    }

    /** 保存历史到磁盘（问答完成后 / 清除时调用） */
    private static synchronized void saveHistory() {
        try {
            Path p = historyPath();
            Files.createDirectories(p.getParent());
            List<HistoryEntry> list = new ArrayList<>();
            for (Turn t : turns) {
                list.add(new HistoryEntry(t));
            }
            Files.writeString(p, HISTORY_GSON.toJson(list));
        } catch (Exception ignored) {
            // 保存失败不影响问答
        }
    }

    /** 最近一次 flatConversation 渲染中：行号 → 来源链接 URL（点击命中用） */
    private final Map<Integer, String> lineLinks = new HashMap<>();
    /** 最近一次 flatConversation 渲染中：行号 → 该行纯文本（复制/选中用） */
    private final Map<Integer, String> lineTexts = new HashMap<>();
    // ---- 答案文字选中 + 右键菜单 ----
    /** 选区：起始/结束都用"行号+字符列"表示；-1 表示未选 */
    private int selRow = -1, selCol = -1;      // 拖拽起点（锚点）
    private int selEndRow = -1, selEndCol = -1; // 拖拽终点
    private boolean selectingText;
    /** 右键菜单：是否打开、菜单左上角坐标 */
    private boolean contextMenuOpen;
    private int contextMenuX, contextMenuY;
    private volatile String status = "";
    private volatile boolean busy;
    private volatile boolean asked;
    private final AtomicBoolean asking = new AtomicBoolean(false);
    private int scroll = 0;
    private boolean warnDismissed;
    /** 打开后立即用悬停物品信息查询（物品问答快捷键触发） */
    private String itemQueryOnOpen;
    /** 悬停物品名（tooltip 第一行原文）；随 itemQueryOnOpen 一起消费 */
    private String itemNameOnOpen = "";
    /** 当前问答围绕的物品上下文：后续追问自动带上，玩家不用重复输入物品名 */
    private String itemContext = "";
    /** 最近一次识图识别到的画面内容：后续短追问（如"这是谁"）自动带上 */
    private String visionContext = "";

    // ---- 框选截图的「先预览、确认后再提问」流程 ----
    /** 待确认的框选截图（base64 PNG，无 data 前缀）；非 null 表示当前正在展示预览 */
    private String pendingCaptureBase64;
    /** 预览图像素（fill 像素块画缩略图用；不用 DynamicTexture/blit——26.x 上渲染成棕色块） */
    private com.mojang.blaze3d.platform.NativeImage pendingCaptureImage;
    private int pendingCaptureW, pendingCaptureH;

    /**
     * 由「物品问答」快捷键调用：打开面板后立即用悬停气泡里的文字发起查询。
     * {@code itemName} 是 tooltip 第一行的物品名原文，{@code itemText} 是整块 tooltip 各行原文。
     * 不解析物品名/前缀——原样交给模型，但物品名会单独标出来（之前的链路把首行弄丢了，
     * 0.8B 只拿描述里的地名当搜索词，搜出别的条目）。
     */
    public void itemQueryOnOpen(String itemName, String itemText) {
        this.itemNameOnOpen = itemName == null ? "" : itemName.trim();
        this.itemQueryOnOpen = itemText == null ? "" : itemText.trim();
    }

    public WikiQaScreen(Screen parent, TranslationManager manager, ModConfig config) {
        super(Component.literal(I18n.t("wikiqa.title")));
        this.parent = parent;
        this.config = config;
        this.engine = new WikiQaEngine(manager);
        this.manager = manager;
        this.vision = new com.tongyongfanyi.wiki.VisionEngine(manager);
        this.warnDismissed = config.wikiQaWarnDismissed;
    }

    /** 最近一次问题 / 纯文本答案：切语言或重建时保住内容 */
    private static String lastQuestion = "";
    private static String plainAnswer = "";

    /** 按窗口尺寸算面板矩形；init（交互态）和 HUD 绘制（浮层态）共用。 */
    private void layoutPanel(int w, int h) {
        panelW = Math.max(240, Math.min(config.wikiQaWidth, w - 16));
        double ratio = config.wikiQaHeightRatio;
        if (ratio < 0.3 || ratio > 0.9) {
            ratio = 0.52;
        }
        panelH = Math.max(180, (int) (h * ratio));
        panelH = Math.min(panelH, h - 16);

        // 优先用玩家拖拽定位的绝对坐标；按当初录制的分辨率比例缩放到当前窗口
        if (config.wikiQaPosX >= 0 && config.wikiQaPosY >= 0
                && config.wikiQaPosScreenW > 0 && config.wikiQaPosScreenH > 0) {
            panelX = (int) Math.round((double) config.wikiQaPosX * w / config.wikiQaPosScreenW);
            panelY = (int) Math.round((double) config.wikiQaPosY * h / config.wikiQaPosScreenH);
        } else {
            int margin = Math.max(2, Math.min(config.wikiQaMargin, 40));
            int corner = config.wikiQaCorner < 0 || config.wikiQaCorner > 3 ? 1 : config.wikiQaCorner;
            boolean right = (corner == 1 || corner == 3);
            boolean bottom = (corner >= 2);
            panelX = right ? w - panelW - margin : margin;
            panelY = bottom ? h - panelH - margin : margin;
        }
        panelX = Math.max(2, Math.min(panelX, w - panelW - 2));
        panelY = Math.max(2, Math.min(panelY, h - panelH - 2));
    }

    @Override
    protected void init() {
        super.init();
        ensureHistoryLoaded();  // 首次打开从磁盘恢复问答历史
        laidOutW = -1;  // 强制按当前配置重新布局（窗口尺寸可能没变但配置改过）
        layoutPanel(width, height);
        laidOutW = width;
        laidOutH = height;

        int top = panelY + PAD + TITLE_H + ROW_GAP;
        int innerW = panelW - PAD * 2;

        // 顶行：输入框 + 提问按钮 + 思考模式开关（纯请求参数，不重载模型）
        input = new EditBox(font, panelX + PAD, top,
                innerW - BTN_W - THINK_W - ROW_GAP * 2, INPUT_H,
                Component.literal(I18n.t("wikiqa.input_hint")));
        input.setMaxLength(200);
        // 清掉上次输入：提问后输入框应空着等下一句，不残留上一句
        input.setValue("");
        addRenderableWidget(input);

        askButton = FyButton.builder(I18n.c("wikiqa.ask"), btn -> submitFromButton())
                .bounds(panelX + panelW - PAD - THINK_W - ROW_GAP - BTN_W, top, BTN_W, INPUT_H).build();
        addRenderableWidget(askButton);

        thinkButton = FyButton.builder(Component.literal(thinkLabel()), btn -> {
            // 三态循环：关 → 标准 → 深度 → 关。纯请求参数，不重载模型。
            String cur = thinkLevel();
            config.wikiQaThinkLevel = "off".equals(cur) ? "standard"
                    : "standard".equals(cur) ? "deep" : "off";
            TongyongfanyiClient.getInstance().getConfigManager().save(config);
            btn.setMessage(Component.literal(thinkLabel()));
            Tooltips.set(btn, Tooltip.create(I18n.c("wikiqa.think.tip")));
        }).bounds(panelX + panelW - PAD - THINK_W, top, THINK_W, INPUT_H).build();
        Tooltips.set(thinkButton, Tooltip.create(I18n.c("wikiqa.think.tip")));
        addRenderableWidget(thinkButton);

        // 工具栏：识图 / 清空 / 复制 / 模式 / 回答引擎 / 关闭。
        // 先创建（坐标随便给，紧接着由 layoutToolbar 按面板宽度统一排布 + 自动换行）。
        // 走框选截图（Windows 式拖拽画框 → 识别 → 问答），而不是全屏自动截图。
        // 全屏识图仍保留在「识图快捷键」与问题文字意图两条路径上，这里只改按钮入口。
        visionButton = FyButton.builder(I18n.c("wikiqa.vision"), btn -> startRegionCapture())
                .bounds(panelX + PAD, top, 36, 16).build();
        Tooltips.set(visionButton, Tooltip.create(I18n.c("wikiqa.vision.tip")));
        addRenderableWidget(visionButton);

        // 清除按钮：唯一会清空对话上下文的地方
        clearButton = FyButton.builder(I18n.c("wikiqa.clear"), btn -> clearConversation())
                .bounds(panelX + PAD, top, 36, 16).build();
        addRenderableWidget(clearButton);

        copyButton = FyButton.builder(I18n.c("wikiqa.copy.short"), btn -> {
            if (minecraft != null && minecraft.keyboardHandler != null) {
                minecraft.keyboardHandler.setClipboard(plainAnswer);
            }
        }).bounds(panelX + PAD, top, 36, 16).build();
        addRenderableWidget(copyButton);

        // 问答模式切换（Hypixel / 通用）
        String curMode = modeValue();
        modeButton = net.minecraft.client.gui.components.CycleButton.<String>builder(v -> Component.literal(I18n.t("wikiqa.mode." + v)))
                .withValues(List.of("hypixel", "minecraft")).withInitialValue(curMode)
                .create(panelX + PAD, top, 44, 16, Component.empty(),
                        (btn, value) -> {
                            config.wikiQaMode = value;
                            TongyongfanyiClient.getInstance().getConfigManager().save(config);
                            com.tongyongfanyi.wiki.WikiFetcher.setMode(value);
                        });
        Tooltips.set(modeButton, Tooltip.create(I18n.c("wikiqa.mode.tip")));
        addRenderableWidget(modeButton);

        // 回答引擎切换：本地模型（离线、慢、免密钥）/ 在线 API（快、强、需密钥）
        engineButton = net.minecraft.client.gui.components.CycleButton.<String>builder(v -> Component.literal(I18n.t("wikiqa.engine." + v)))
                .withValues(List.of("local", "api")).withInitialValue(engineValue())
                .create(panelX + PAD, top, 40, 16, Component.empty(),
                        (btn, value) -> {
                            config.wikiQaEngine = value;
                            TongyongfanyiClient.getInstance().getConfigManager().save(config);
                            btn.setMessage(Component.literal(I18n.t("wikiqa.engine." + value)));
                        });
        Tooltips.set(engineButton, Tooltip.create(I18n.c("wikiqa.engine.tip")));
        addRenderableWidget(engineButton);

        // 关闭按钮固定在面板右上角（标题栏右端），是唯一能彻底关闭面板的入口。
        closeButton = FyButton.builder(Component.literal("×"), btn -> requestClose())
                .bounds(panelX + panelW - PAD - CLOSE_SZ, panelY + 1, CLOSE_SZ, CLOSE_SZ).build();
        Tooltips.set(closeButton, Tooltip.create(I18n.c("wikiqa.close.tip")));
        addRenderableWidget(closeButton);

        // 计算工具栏行数 + 排布全部控件（含自动换行）
        relayoutWidgets();

        // 不设置初始焦点（Screen 默认就没有焦点控件）：打开面板后 WASD 不会被输入框吃掉。
        // 切勿调用 setInitialFocus(null)——26.2 该 API 不接受 null，会 NPE 崩溃。
        // 想打字时点一下输入框即可聚焦；输入框失焦时回车也能提交。

        consumePendingOpenActions();
    }

    /** 执行「打开即物品查询」的待办（交互态 init 与浮层初始化共用） */
    private void consumePendingOpenActions() {
        if (itemQueryOnOpen != null && !itemQueryOnOpen.isEmpty()) {
            final String q = itemQueryOnOpen;
            final String name = itemNameOnOpen == null ? "" : itemNameOnOpen;
            itemQueryOnOpen = null;
            itemNameOnOpen = "";
            if (minecraft != null) {
                minecraft.execute(() -> startItemQuery(name, q));
            }
        }
    }

    /** 用悬停物品信息发起首次查询，并把这段记为后续追问的上下文 */
    private void startItemQuery(String itemName, String itemInfo) {
        itemContext = itemInfo;
        String name = itemName == null ? "" : itemName.trim();
        if (input != null) {
            // 输入框保留物品信息，玩家可在后面直接追问（如"… 怎么合成"）
            input.setValue(name.isEmpty() ? "关于这个物品「" + itemInfo + "」："
                    : "关于「" + name + "」：");
        }
        // 把物品名单独标成「物品名：」行：阶段1 的小模型经常只盯着描述里的地名/机器名，
        // 把第一行物品名丢掉；WikiQaEngine 也会读这个标记把物品名强制放进首搜索词。
        String question = (name.isEmpty() ? "" : "物品名：" + name + "\n")
                + "请介绍这个《我的世界》物品/方块，并说明它的用途和获取方式：\n" + itemInfo;
        askQuestion(question);
    }

    /** 回车提交：只问答，不做意图识图（输入法打字时误触回车不该触发截图） */
    private void submit() {
        submitInternal(false);
    }

    /**
     * 点「提问」按钮提交：问题里带"这个NPC/看屏幕"等意图时先截图识别再问答。
     * 意图检测只放在显式点按钮这条路径，避免打字中途误触发截图。
     */
    private void submitFromButton() {
        submitInternal(true);
    }

    private void submitInternal(boolean allowVisionIntent) {
        String q = input == null ? "" : input.getValue().trim();
        if (busy) {
            // 上一轮还在跑：给明确提示，不要静默无反应
            status = I18n.t("wikiqa.status_busy");
            return;
        }
        // 有截图附件：图 + 文字一起提交（文字可为空，只提交图）
        if (hasCapturePreview()) {
            submitWithCapture(q);
            return;
        }
        if (q.isEmpty()) {
            return;
        }
        // 只有点「提问」按钮时，问题文字里的识图意图（"这个NPC/看屏幕"等）才触发截图。
        // 回车路径（allowVisionIntent=false）永不因文字自动截图。
        if (allowVisionIntent && wantsVision(q) && manager != null && manager.visionUsable()) {
            autoVisionThenAsk(q);
            return;
        }
        // 短指代追问（"这是谁"/"它干嘛的"）：把最近一次识图/物品上下文拼进去，
        // 否则模型只看到"这是谁"，没有任何名词，提炼不出搜索词。
        if (isShortReference(q)) {
            String ctx = !visionContext.isBlank() ? visionContext : itemContext;
            if (!ctx.isBlank()) {
                String enriched = q + "（指的是刚才画面/物品里的：" + ctx + "）";
                askQuestion(enriched);
                return;
            }
        }
        askQuestion(q);
    }

    /** 问题是否表达了「让我先看屏幕/面前」的意图 */
    private static boolean wantsVision(String q) {
        if (q == null) {
            return false;
        }
        String s = q.toLowerCase(java.util.Locale.ROOT);
        String[] hints = {"屏幕", "面前", "眼前", "画面", "截图", "识图", "这个npc", "这个怪",
                "面前的", "看到的", "现在这个", "看一眼", "看一下", "当前画面", "screenshot",
                "on screen", "in front", "what am i looking", "this npc", "this mob"};
        for (String h : hints) {
            if (s.contains(h)) {
                return true;
            }
        }
        return false;
    }

    /** 先识图，成功后把识别到的名字拼进问题再走正常问答 */
    private void autoVisionThenAsk(String originalQuestion) {
        busy = true;
        updateButtons();
        status = I18n.t("wikiqa.autovision");
        vision.recognize(msg -> status = msg, result -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                busy = false;
                updateButtons();
                return;
            }
            mc.execute(() -> {
                busy = false;
                String terms = result.searchTerms() == null ? "" : String.join(" ", result.searchTerms());
                if (!terms.isBlank()) {
                    visionContext = terms;
                    String enriched = originalQuestion + "（画面里是：" + terms + "）";
                    lastQuestion = enriched;
                    status = I18n.t("wikiqa.autovision_done") + "：" + terms;
                    askQuestion(enriched);
                } else {
                    status = I18n.t("wikiqa.vision_nothing");
                    askQuestion(originalQuestion);
                }
            });
        });
    }

    /** 是不是"这是谁/这是什么/它干嘛"这类依赖上下文的短追问 */
    private static boolean isShortReference(String q) {
        if (q == null || q.length() > 20) {
            return false;
        }
        String s = q.toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s?？!！。，,]+", "");
        String[] refs = {"这是谁", "这是什么", "这是啥", "这个是谁", "这是什么东西", "它干嘛",
                "他有啥用", "这人", "这怪物", "这个npc", "whoisthis", "whatisthis", "whatisit"};
        for (String r : refs) {
            if (s.contains(r)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 框选截图：打开遮罩让玩家框一块区域 → 把截图显示成预览让玩家过目 →
     * 玩家点「确认识别」才识别并搜 Wiki；截错了点「删除」重截。
     * 不再框完就直接回答。
     */
    public void startRegionCapture() {
        if (busy) {
            status = I18n.t("wikiqa.status_busy");
            return;
        }
        if (manager == null || !manager.visionUsable()) {
            status = I18n.t("wikiqa.vision.need_ocr");
            return;
        }
        busy = true;
        updateButtons();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            busy = false;
            updateButtons();
            return;
        }
        Screen back = isFloating() ? null : this;
        java.util.function.Consumer<String> onCaptured = base64 -> {
            if (base64 == null) {
                // 玩家取消：不提问，恢复可用
                busy = false;
                asking.set(false);
                updateButtons();
                return;
            }
            // 只解码生成预览纹理，不识别、不提问（纹理必须主线程建）
            mc.execute(() -> showCapturePreview(base64));
        };
        // 实时遮罩框选（1.6.23 验证正常的流程）：打开遮罩 → 玩家框选 → 松开时
        // 在下一帧 GUI 渲染完（endFrame）抓含 UI 的一帧 → 裁剪框选区。
        mc.setScreen(new com.tongyongfanyi.wiki.RegionCaptureScreen(back, onCaptured));
    }

    /** 把框选截图解码成像素图、显示成预览（主线程调用） */
    private void showCapturePreview(String base64) {
        busy = false;
        asking.set(false);
        releaseCapturePreview();
        try {
            byte[] png = java.util.Base64.getDecoder().decode(base64);
            com.mojang.blaze3d.platform.NativeImage img =
                    com.mojang.blaze3d.platform.NativeImage.read(new java.io.ByteArrayInputStream(png));
            pendingCaptureW = img.getWidth();
            pendingCaptureH = img.getHeight();
            pendingCaptureBase64 = base64;
            pendingCaptureImage = img;
            status = I18n.t("wikiqa.capture.ready");
        } catch (Exception e) {
            releaseCapturePreview();
            status = I18n.t("wikiqa.capture.fail");
        }
        scroll = 0;
        updateButtons();
    }

    /** 释放预览像素图（重复框选 / 删除 / 关闭面板时调用） */
    private void releaseCapturePreview() {
        if (pendingCaptureImage != null) {
            try {
                pendingCaptureImage.close();
            } catch (Exception ignored) {
            }
            pendingCaptureImage = null;
        }
        pendingCaptureBase64 = null;
        pendingCaptureW = 0;
        pendingCaptureH = 0;
    }

    private boolean hasCapturePreview() {
        return pendingCaptureBase64 != null && pendingCaptureImage != null;
    }

    /** 删除预览：丢弃这张截图，玩家可重新框选 */
    private void discardCapture() {
        releaseCapturePreview();
        status = I18n.t("wikiqa.capture.discarded");
        updateButtons();
    }

    /**
     * 有截图附件时点「提问/搜索」：把这张图交给视觉识别，识别出的画面内容和玩家刚打的文字
     * 合并成一个问题一起提交。文字可为空（只提交图），图里没读出东西则只提交文字。
     */
    private void submitWithCapture(String typed) {
        if (!hasCapturePreview()) {
            return;
        }
        final String base64 = pendingCaptureBase64;
        releaseCapturePreview();
        busy = true;
        updateButtons();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            busy = false;
            updateButtons();
            return;
        }
        Thread t = new Thread(() -> {
            com.tongyongfanyi.wiki.VisionEngine.Result r = vision.recognizeImage(base64, msg -> status = msg);
            mc.execute(() -> {
                busy = false;
                String terms = r.searchTerms().isEmpty() ? "" : String.join(" ", r.searchTerms());
                // 只带 searchTerms 不够：识图原文里的 NPC 名/任务名若没被抽成搜索词就会丢
                // （例如截到角色但只抽出 skyblock，模型压根不知道画面里是 Gustave）。
                // 把识别原文（截短）一并带进问题，让阶段1 自己判断哪个才是专名。
                String recognized = r.recognized() == null ? ""
                        : r.recognized().replaceAll("\\s+", " ").trim();
                if (recognized.length() > 300) {
                    recognized = recognized.substring(0, 300) + "…";
                }
                String ctx = terms;
                if (!recognized.isBlank() && !recognized.equals(terms)) {
                    ctx = ctx.isBlank() ? recognized : ctx + "（识别原文：" + recognized + "）";
                }
                if (!ctx.isBlank()) {
                    visionContext = ctx.length() > 300 ? ctx.substring(0, 300) : ctx;
                }
                String q;
                if (!typed.isBlank() && !ctx.isBlank()) {
                    q = typed + "（附带的截图里是：" + ctx + "）";
                } else if (!typed.isBlank()) {
                    q = typed;
                } else if (!ctx.isBlank()) {
                    q = I18n.t("wikiqa.region_question") + "（画面框选区里是：" + ctx + "）";
                } else {
                    status = I18n.t("wikiqa.vision_nothing");
                    updateButtons();
                    return;
                }
                askQuestion(q);
            });
        }, "tongyongfanyi-region-capture");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 浮层态键盘兜底：输入框没聚焦时也要能用 Delete 删截图（mixin 在 HEAD 调用）。
     * 返回 true 表示已消费。
     */
    public static boolean floatingDeleteCapture(KeyEvent event) {
        WikiQaScreen s = active;
        if (!isFloating() || s == null || !s.hasCapturePreview()) {
            return false;
        }
        // 没聚焦时只认 Delete，不抢 Backspace（Backspace 在输入框有字时是删字）
        if (event.key() != com.mojang.blaze3d.platform.InputConstants.KEY_DELETE) {
            return false;
        }
        s.discardCapture();
        return true;
    }

    /** 是否按下了「删除截图」键：Delete，或输入框空时的 Backspace */
    private boolean isCaptureDeleteKey(KeyEvent event) {
        int key = event.key();
        if (key == com.mojang.blaze3d.platform.InputConstants.KEY_DELETE) {
            return true;
        }
        boolean inputEmpty = input == null || input.getValue().isEmpty();
        return key == com.mojang.blaze3d.platform.InputConstants.KEY_BACKSPACE && inputEmpty;
    }

    // 预览图绘制区（交互态 / 浮层态共用，按面板矩形实时算）
    private int previewBoxTop() {
        return answerTop();
    }
    private int previewBoxBottom() {
        return panelY + panelH - PAD;
    }

    /** 绘制框选截图预览：整块答案区显示缩略图，不带按钮 */
    private void drawCapturePreview(Gfx g) {
        int top = previewBoxTop();
        int bottom = previewBoxBottom();
        int left = panelX + PAD;
        int right = panelX + panelW - PAD;
        // 预览框底色
        g.fill(left, top, right, bottom, 0x88000000);
        g.fill(left, top, right, top + 1, 0xFF5058A0);
        g.fill(left, bottom - 1, right, bottom, 0xFF5058A0);

        if (pendingCaptureImage != null) {
            int boxW = right - left - 4;
            int boxH = bottom - top - 4;
            int iw = Math.max(1, pendingCaptureImage.getWidth());
            int ih = Math.max(1, pendingCaptureImage.getHeight());
            float scale = Math.min((float) boxW / iw, (float) boxH / ih);
            int dw = Math.max(1, (int) (iw * scale));
            int dh = Math.max(1, (int) (ih * scale));
            int dx = left + 2 + (boxW - dw) / 2;
            int dy = top + 2 + (boxH - dh) / 2;
            // 缩略图用 fill 像素块绘制：26.x 上 DynamicTexture + g.blit(Identifier) 渲染异常
            // （冻结帧全黑、预览成棕色块），fill 是纯色矩形、稳定可用且双版本一致。
            int cols = Math.min(dw, 64);
            int rows = Math.max(1, Math.min(dh, (int) Math.round((double) cols * dh / Math.max(1, dw))));
            for (int gy = 0; gy < rows; gy++) {
                int sy = Math.min(ih - 1, (int) ((long) gy * ih / rows));
                int y0 = dy + (int) ((long) gy * dh / rows);
                int y1 = dy + (int) ((long) (gy + 1) * dh / rows);
                if (y1 <= y0) {
                    y1 = Math.min(dy + dh, y0 + 1);
                }
                for (int gx = 0; gx < cols; gx++) {
                    int sx = Math.min(iw - 1, (int) ((long) gx * iw / cols));
                    int x0 = dx + (int) ((long) gx * dw / cols);
                    int x1 = dx + (int) ((long) (gx + 1) * dw / cols);
                    if (x1 <= x0) {
                        x1 = Math.min(dx + dw, x0 + 1);
                    }
                    int c = com.tongyongfanyi.compat.Images.argb(pendingCaptureImage, sx, sy);
                    g.fill(x0, y0, x1, y1, 0xFF000000 | (c & 0xFFFFFF));
                }
            }
        }
    }

    /**
     * 从问题文字里找可点击的坐标：
     * ① 问题里直接写了坐标（如 "123, 64, -456"）→ 解析出来；
     * ② 问题提到面前 NPC（识图上下文/问题文字）→ 用 VisionEngine 本地扫到的真实坐标。
     * 只返回本地能确定的坐标，Wiki 资料里的基本没有精确 XYZ。
     */
    private double[] findQuestionCoord(String q) {
        if (q == null) {
            return null;
        }
        double[] parsed = parseCoord(q);
        if (parsed != null) {
            return parsed;
        }
        // 问题里提到的 NPC：先按整个识图上下文（可能含多个词）查，再按问题里的英文专名查
        double[] c = com.tongyongfanyi.wiki.VisionEngine.npcCoord(visionContext);
        if (c != null) {
            return c;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z' -]{2,}").matcher(q);
        while (m.find()) {
            c = com.tongyongfanyi.wiki.VisionEngine.npcCoord(m.group().trim());
            if (c != null) {
                return c;
            }
        }
        return null;
    }

    /** 解析一段文字里的 (x, y, z) / x, y, z / X:… Y:… Z:… 坐标，取第一组 */
    private static double[] parseCoord(String text) {
        if (text == null) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(-?\\d{1,7}(?:\\.\\d+)?)\\s*[,，]\\s*(-?\\d{1,7}(?:\\.\\d+)?)\\s*[,，]\\s*(-?\\d{1,7}(?:\\.\\d+)?)")
                .matcher(text);
        if (m.find()) {
            try {
                return new double[]{Double.parseDouble(m.group(1)),
                        Double.parseDouble(m.group(2)), Double.parseDouble(m.group(3))};
            } catch (NumberFormatException ignored) {
            }
        }
        java.util.regex.Matcher xyz = java.util.regex.Pattern
                .compile("X[:：]\\s*(-?\\d+).*?Y[:：]\\s*(-?\\d+).*?Z[:：]\\s*(-?\\d+)",
                        java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL)
                .matcher(text);
        if (xyz.find()) {
            try {
                return new double[]{Double.parseDouble(xyz.group(1)),
                        Double.parseDouble(xyz.group(2)), Double.parseDouble(xyz.group(3))};
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    /** 真正发起一次 Wiki 问答（从 submit 或自动识图后调用） */
    private void askQuestion(String q) {
        // 先抢锁：抢不到说明上一轮还在跑，绝不加空轮次、绝不清输入框（否则看起来像"点了没反应/问题丢了"）
        if (!asking.compareAndSet(false, true)) {
            status = I18n.t("wikiqa.status_busy");
            updateButtons();
            return;
        }
        lastQuestion = q;
        asked = true;
        // 追加新一轮：问题原文先入列表，答案稍后填进同一轮；不覆盖之前的对话
        Turn turn = new Turn(q);
        // 若问题/识图上下文里有面前 NPC 的真实坐标，挂到这一轮，答案末尾渲染成可点击光柱行。
        // 坐标来自 VisionEngine 本地扫到的实体，纯本地、不发包。
        double[] coord = findQuestionCoord(q);
        if (coord != null) {
            turn.coord = coord;
        }
        turns.add(turn);
        plainAnswer = "";
        // 提问后清空输入框，等玩家输入下一句
        if (input != null) {
            input.setValue("");
        }
        // 滚到底部，立刻看到新问题
        scroll = Integer.MAX_VALUE;
        status = I18n.t("wikiqa.status_prepare");
        busy = true;
        updateButtons();
        final String question = q;
        Thread t = new Thread(() -> {
            WikiQaEngine.Result result = engine.ask(question, msg -> status = msg);
            plainAnswer = result.answer();
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                mc.execute(() -> {
                    busy = false;
                    asking.set(false);
                    status = result.fromCache()
                            ? I18n.t("wikiqa.status_cached")
                            : I18n.t("wikiqa.status_done");
                    if (!result.sourceTitles().isEmpty()) {
                        status += "  ·  " + String.join(" / ", result.sourceTitles());
                    }
                    wrapAnswer(result.answer(), result.sourceTitles(), result.sourceUrls());
                    trimHistoryIfNeeded();
                    saveHistory();
                    scroll = Integer.MAX_VALUE;  // 新答案出来后跟到最新一轮
                    updateButtons();
                });
            } else {
                busy = false;
                asking.set(false);
            }
        }, "tongyongfanyi-wiki-qa");
        t.setDaemon(true);
        t.start();
    }


    private void updateButtons() {
        if (askButton != null) {
            // 预览态也要可点：点它就把截图 + 输入框文字一起提交
            askButton.active = !busy;
        }
        if (visionButton != null) {
            visionButton.active = !busy && (manager == null || manager.visionUsable());
        }
        if (input != null) {
            input.setEditable(!busy);
        }
    }

    /** 把答案写进最新一轮（问题已在 askQuestion 时入列） */
    private void wrapAnswer(String answer) {
        wrapAnswer(answer, List.of(), List.of());
    }

    /** 把答案 + 来源写进最新一轮 */
    private void wrapAnswer(String answer, List<String> titles, List<String> urls) {
        if (turns.isEmpty()) {
            return;
        }
        Turn turn = turns.get(turns.size() - 1);
        // 问题里没定位到坐标时，兜底从 Wiki 答案文本里解析（模型照抄资料里的 XYZ）
        if (turn.coord == null) {
            double[] fromAnswer = parseCoord(answer);
            if (fromAnswer != null) {
                turn.coord = fromAnswer;
            }
        }
        turn.answer.clear();
        turn.answerChars = 0;
        turn.sourceTitles.clear();
        turn.sourceUrls.clear();
        if (titles != null) {
            turn.sourceTitles.addAll(titles);
        }
        if (urls != null) {
            turn.sourceUrls.addAll(urls);
        }
        if (answer == null || answer.isBlank()) {
            return;
        }
        turn.rawAnswer = answer;
        turn.translatedAnswer = null;
        turn.answerChars = answer.length();
        // 整段走正常翻译流程(en→zh-CN)翻成中文，存起来供翻译键互查
        requestAnswerTranslation(turn, answer);
        int textW = answerTextW();
        turn.answerWrapW = textW;
        for (String line : answer.split("\\R", -1)) {
            if (line.isEmpty()) {
                turn.answer.add(FormattedCharSequence.EMPTY);
                continue;
            }
            turn.answer.addAll(font.split(Component.literal(line), textW));
        }
    }

    /**
     * 整段答案走正常翻译流程(en→zh-CN)翻成中文，存进 Turn 供翻译键互查。
     * 译文模式显示这份译文，原文模式显示模型原始输出（含英文专名）。
     * 异步执行、失败则 translatedAnswer 保持 null，渲染时回退原文，不影响问答主流程。
     */
    private void requestAnswerTranslation(Turn turn, String answer) {
        if (manager == null || manager.config() == null || answer == null || answer.isBlank()) {
            return;
        }
        // 互查是「回答里的英文 ↔ 中文」：只在目标语言是中文时才有意义。
        // 目标语言若是日语/英语等，回答本身就是该语言、没有英文可互查，直接跳过。
        String target = manager.config().effectiveTarget();
        if (!"zh-CN".equals(target) && !"zh-TW".equals(target)) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                // source=auto：回答主体已是中文、只夹英文专名，走"中译中退化"分支
                // （提示词变成"把外文译成中文"），模型只翻英文、中文原样保留。
                String zh = manager.translateInput(answer, "auto", target);
                if (zh != null && !zh.isBlank()) {
                    // translateInput 走的是纯模型提示词链路，不经过屏幕翻译的术语表兜底，
                    // 模型会把 The Park / SkyBlock 这类有固定译名的词条当专名照抄。
                    // 这里补一遍 postfix：词表里的地名/术语照屏幕翻译的同一套规则补成中文，
                    // Hypixel 这类「译名=原词」的保留词条会原样留下（玩家要求不翻）。
                    zh = Glossary.postfix(zh, java.util.Set.of());
                    turn.translatedAnswer = zh;
                }
            } catch (Exception e) {
                // 翻译失败就保持原文，互查时用不了译文但不报错
                turn.translatedAnswer = null;
            }
        }, "tongyongfanyi-wiki-answer-translate");
        t.setDaemon(true);
        t.start();
    }

    /** 翻译键互查：原文模式显示模型原始输出；译文模式有译文就显示译文，否则回退原文 */
    private String displayedAnswer(Turn turn) {
        if (manager == null || manager.isShowingOriginal()) {
            return turn.rawAnswer;
        }
        return turn.translatedAnswer != null ? turn.translatedAnswer : turn.rawAnswer;
    }

    /** 答案区文字可用宽度：右边给滚动条留位置 */
    private int answerTextW() {
        return panelW - PAD * 2 - 4 - SB_W - SB_GAP;
    }

    /**
     * 历史字数上限裁剪：累计（问题+答案）字数超过配置上限时，从最旧一轮开始删，
     * 直到降到上限内。只删显示的历史，不动当前正在进行的问答（最后一轮保留）。
     * 清除按钮是「手动清空全部」，这个是「自动只删旧的」，两者独立。
     */
    private void trimHistoryIfNeeded() {
        int limit = config == null ? 10000 : config.wikiQaHistoryLimit;
        if (limit <= 0 || turns.size() <= 1) {
            return;
        }
        long total = 0;
        for (Turn t : turns) {
            total += t.chars();
        }
        while (total > limit && turns.size() > 1) {
            Turn oldest = turns.remove(0);
            total -= oldest.chars();
        }
    }

    /** 把整段对话摊平成可渲染行：问题高亮 + 答案正文 + 来源链接 + 轮间隔空行 */
    private List<FormattedCharSequence> flatConversation() {
        lineLinks.clear();
        lineTexts.clear();
        List<FormattedCharSequence> out = new ArrayList<>();
        // 与 out 一一对应的纯文本行，供选中/复制用
        List<String> plain = new ArrayList<>();
        int textW = answerTextW();
        // 把 FormattedCharSequence 拍平成纯文本（失去样式，复制用足够）
        java.util.function.Function<FormattedCharSequence, String> flatten = fcs -> {
            StringBuilder sb = new StringBuilder();
            fcs.accept((index, style, codePoint) -> { sb.appendCodePoint(codePoint); return true; });
            return sb.toString();
        };
        // 统一添加一行：同步维护渲染行与纯文本行，避免两处错位
        java.util.function.BiConsumer<FormattedCharSequence, String> addLine = (fcs, text) -> {
            lineTexts.put(out.size(), text);
            out.add(fcs);
        };
        java.util.function.Consumer<String> addTextLines = text -> {
            for (String line : text.split("\\R", -1)) {
                if (line.isEmpty()) {
                    addLine.accept(FormattedCharSequence.EMPTY, "");
                } else {
                    for (FormattedCharSequence fcs : font.split(Component.literal(line), textW)) {
                        addLine.accept(fcs, flatten.apply(fcs));
                    }
                }
            }
        };
        for (int i = 0; i < turns.size(); i++) {
            Turn t = turns.get(i);
            if (i > 0) {
                addLine.accept(FormattedCharSequence.EMPTY, "");  // 轮与轮之间空一行
            }
            // 问题前加 "> " 前缀，用单独的问句样式
            for (FormattedCharSequence fcs : font.split(Component.literal("> " + t.question), textW)) {
                addLine.accept(fcs, flatten.apply(fcs));
            }
            // 翻译键互查：译文模式显示整段中文译文，原文模式显示模型原始输出
            String shown = displayedAnswer(t);
            if (shown.equals(t.rawAnswer)) {
                // 原文：折行缓存只在宽度一致时复用。拖边框放大/缩小面板后 answerTextW 变了，
                // 旧折行会把文字挤在原来的窄宽度里（放大后右边一大片空白），所以按当前宽度
                // 重折并刷新缓存，之后同一宽度下就能继续复用、不每帧 split。
                if (t.answer.isEmpty() || t.answerWrapW != textW) {
                    t.answer.clear();
                    for (String line : t.rawAnswer.split("\\R", -1)) {
                        if (line.isEmpty()) {
                            t.answer.add(FormattedCharSequence.EMPTY);
                        } else {
                            t.answer.addAll(font.split(Component.literal(line), textW));
                        }
                    }
                    t.answerWrapW = textW;
                }
                for (FormattedCharSequence fcs : t.answer) {
                    addLine.accept(fcs, flatten.apply(fcs));
                }
            } else {
                // 译文：异步生成、量小，按当前宽度实时折行即可
                addTextLines.accept(shown);
            }
            // 来源链接：每篇一行、蓝色下划线，登记行号→URL 供点击命中
            int n = Math.min(t.sourceTitles.size(), t.sourceUrls.size());
            for (int k = 0; k < n; k++) {
                String url = t.sourceUrls.get(k);
                if (url == null || url.isBlank()) {
                    continue;
                }
                String label = I18n.t("wikiqa.source_prefix") + t.sourceTitles.get(k);
                // 截断到一行宽度，避免折行后点击映射错位
                if (font.width(label) > textW - 6) {
                    label = fitSingleLine(font, label, textW - 6);
                }
                lineLinks.put(out.size(), url);
                addLine.accept(Component.literal(label)
                        .withStyle(net.minecraft.ChatFormatting.UNDERLINE)
                        .withStyle(net.minecraft.ChatFormatting.AQUA)
                        .getVisualOrderText(), label);
            }
            // 本地坐标行：可点击 → 显示 30 秒本地光柱（纯客户端，不发包）
            if (t.coord != null) {
                String c = String.format(java.util.Locale.ROOT, "%.0f, %.0f, %.0f",
                        t.coord[0], t.coord[1], t.coord[2]);
                String label = I18n.t("wikiqa.coord.click", c);
                if (font.width(label) > textW - 6) {
                    label = fitSingleLine(font, label, textW - 6);
                }
                lineLinks.put(out.size(), "coord:" + c);
                addLine.accept(Component.literal(label)
                        .withStyle(net.minecraft.ChatFormatting.UNDERLINE)
                        .withStyle(net.minecraft.ChatFormatting.GREEN)
                        .getVisualOrderText(), label);
            }
        }
        return out;
    }

    // ---------- 答案文字选中 / 右键菜单 ----------
    /** 答案区某像素坐标对应的 (行号, 字符列)；行号是 flatConversation 的行索引，列是该行字符下标 */
    private int[] answerRowCol(double mouseX, double mouseY) {
        List<FormattedCharSequence> lines = flatConversation();
        int top = answerTop();
        int row = (int) Math.floor((mouseY - (top + 4 - scroll)) / (double) LINE_H);
        if (row < 0 || row >= lines.size()) {
            return null;
        }
        String text = lineTexts.getOrDefault(row, "");
        // 逐字符累加宽度，找到点击落在哪个字符边界
        int col = 0, x = panelX + PAD + 4;
        double rel = mouseX - x;
        if (rel <= 0) {
            return new int[]{row, 0};
        }
        for (int i = 0; i < text.length(); i++) {
            int w = font.width(String.valueOf(text.charAt(i)));
            if (rel < w / 2.0) {
                return new int[]{row, i};
            }
            rel -= w;
            col = i + 1;
        }
        return new int[]{row, col};
    }

    /** 归一化选区（起点可能比终点靠后） */
    private int[] selectionRange() {
        if (selRow < 0 || selEndRow < 0) {
            return null;
        }
        int a = selRow * 10000 + selCol;
        int b = selEndRow * 10000 + selEndCol;
        return a <= b ? new int[]{selRow, selCol, selEndRow, selEndCol}
                : new int[]{selEndRow, selEndCol, selRow, selCol};
    }

    /** 取当前选中的纯文本（跨行用 \n 连接） */
    private String selectedText() {
        int[] r = selectionRange();
        if (r == null) {
            return "";
        }
        List<FormattedCharSequence> lines = flatConversation();
        StringBuilder sb = new StringBuilder();
        for (int row = r[0]; row <= r[2] && row < lines.size(); row++) {
            String text = lineTexts.getOrDefault(row, "");
            int from = (row == r[0]) ? r[1] : 0;
            int to = (row == r[2]) ? Math.min(r[3], text.length()) : text.length();
            if (row > r[0]) {
                sb.append('\n');
            }
            if (from <= to && from <= text.length()) {
                sb.append(text, from, to);
            }
        }
        return sb.toString();
    }

    /** 整段对话的纯文本（全选用） */
    private String allConversationText() {
        flatConversation();  // 刷新 lineTexts
        StringBuilder sb = new StringBuilder();
        for (int row = 0; row < lineTexts.size(); row++) {
            if (row > 0) {
                sb.append('\n');
            }
            sb.append(lineTexts.getOrDefault(row, ""));
        }
        return sb.toString();
    }

    /** 画选中高亮：在答案文字下面铺半透明色块 */
    private void drawSelection(Gfx g) {
        int[] r = selectionRange();
        if (r == null) {
            return;
        }
        int top = answerTop();
        for (int row = r[0]; row <= r[2]; row++) {
            String text = lineTexts.getOrDefault(row, "");
            int from = (row == r[0]) ? r[1] : 0;
            int to = (row == r[2]) ? Math.min(r[3], text.length()) : text.length();
            if (from >= to) {
                continue;
            }
            int x1 = panelX + PAD + 4 + font.width(text.substring(0, Math.min(from, text.length())));
            int x2 = panelX + PAD + 4 + font.width(text.substring(0, Math.min(to, text.length())));
            int y = top + 4 + row * LINE_H - scroll;
            if (y >= top && y + LINE_H <= panelY + panelH - PAD) {
                g.fill(x1, y, x2, y + LINE_H, 0x664080C0);
            }
        }
    }

    /** 右键菜单：三项 复制 / 粘贴 / 全选（文案走 i18n） */
    private static final int CTX_ITEM_COUNT = 3;
    private static final int CTX_ITEM_H = 18, CTX_W = 84;

    private String ctxLabel(int i) {
        return switch (i) {
            case 0 -> I18n.t("wikiqa.ctx.copy");
            case 1 -> I18n.t("wikiqa.ctx.paste");
            default -> I18n.t("wikiqa.ctx.selectall");
        };
    }

    private void drawContextMenu(Gfx g) {
        if (!contextMenuOpen) {
            return;
        }
        int x = contextMenuX, y = contextMenuY;
        int h = CTX_ITEM_COUNT * CTX_ITEM_H;
        g.fill(x - 1, y - 1, x + CTX_W + 1, y + h + 1, 0xFF20242C);
        g.fill(x, y, x + CTX_W, y + h, 0xFF3A3F4A);
        for (int i = 0; i < CTX_ITEM_COUNT; i++) {
            int iy = y + i * CTX_ITEM_H;
            if (mouseOverCtxItem(mx, my, i)) {
                g.fill(x, iy, x + CTX_W, iy + CTX_ITEM_H, 0xFF506080);
            }
            g.text(font, ctxLabel(i), x + 6, iy + (CTX_ITEM_H - font.lineHeight) / 2, 0xFFFFFFFF);
        }
    }

    private boolean mouseOverCtxItem(double x, double y, int i) {
        return contextMenuOpen && x >= contextMenuX && x <= contextMenuX + CTX_W
                && y >= contextMenuY + i * CTX_ITEM_H && y <= contextMenuY + (i + 1) * CTX_ITEM_H;
    }

    /** 处理右键菜单点击；返回 true 表示这次点击被菜单消费 */
    private boolean clickContextMenu(double x, double y) {
        if (!contextMenuOpen) {
            return false;
        }
        for (int i = 0; i < CTX_ITEM_COUNT; i++) {
            if (mouseOverCtxItem(x, y, i)) {
                ctxAction(i);
                contextMenuOpen = false;
                return true;
            }
        }
        // 点菜单外：关掉菜单，也消费这次点击（避免误触底下按钮）
        contextMenuOpen = false;
        return true;
    }

    private void ctxAction(int i) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.keyboardHandler == null) {
            return;
        }
        switch (i) {
            case 0 -> {  // 复制：有选中就复制选中，否则复制整段对话
                String text = hasSelection() ? selectedText() : allConversationText();
                if (!text.isEmpty()) {
                    mc.keyboardHandler.setClipboard(text);
                    status = I18n.t("wikiqa.ctx.copied",
                            I18n.t(hasSelection() ? "wikiqa.ctx.selection" : "wikiqa.ctx.all"));
                }
            }
            case 1 -> {  // 粘贴：把剪贴板内容放进输入框并聚焦
                String clip = mc.keyboardHandler.getClipboard();
                if (clip != null && input != null) {
                    input.setValue(clip);
                    input.setFocus(true);
                    status = I18n.t("wikiqa.ctx.pasted");
                }
            }
            case 2 -> {  // 全选：选中整段对话
                int last = Math.max(0, lineTexts.size() - 1);
                selRow = 0; selCol = 0; selEndRow = last;
                selEndCol = lineTexts.getOrDefault(last, "").length();
                status = I18n.t("wikiqa.ctx.selected");
            }
            default -> { }
        }
    }

    private boolean hasSelection() {
        int[] r = selectionRange();
        return r != null && (r[0] != r[2] || r[1] != r[3]);
    }

    /** 记录当前鼠标位置，供右键菜单 hover 用 */
    private double mx, my;

    /** 把字符串裁到不超过 maxW 像素（按字符逐个删，末尾加省略号） */
    private String fitSingleLine(net.minecraft.client.gui.Font fontObj, String text, int maxW) {
        if (text.isEmpty() || fontObj.width(text) <= maxW) {
            return text;
        }
        String t = text;
        while (!t.isEmpty() && fontObj.width(t + "…") > maxW) {
            t = t.substring(0, t.length() - 1);
        }
        return t + "…";
    }

    // ------------------------------------------------------------------
    // 面板拖动 / 边框缩放（像普通软件窗口）
    // ------------------------------------------------------------------
    private static final int EDGE = 5;              // 边框命中宽度
    private boolean draggingMove;                   // 正在拖标题栏移动
    private boolean resizing;                       // 正在拖边框缩放
    private int resizeLeft, resizeRight, resizeTop, resizeBottom; // 本次缩放生效的边
    private double dragStartX, dragStartY;          // 拖动起点
    private int startX, startY, startW, startH;     // 拖动起点的面板矩形

    /** 标题栏矩形（拖动这里移动整个面板） */
    private int titleBarBottom() {
        return panelY + PAD + TITLE_H;
    }

    /**
     * 命中边框返回哪几条边在缩放；命中标题栏返回 -1 表示移动；都没命中返回 0。
     * 位标志：左1 右2 上4 下8。
     */
    private int hitBorder(double x, double y) {
        if (!inPanel(x, y)) {
            return 0;
        }
        // 右上角关闭按钮优先：点在 × 上不算标题栏拖动/边框缩放，
        // 让事件落到 children 里的 closeButton（唯一关闭入口）。
        if (closeButton != null
                && x >= closeButton.x && x <= closeButton.x + closeButton.getWidth()
                && y >= closeButton.y && y <= closeButton.y + closeButton.getHeight()) {
            return 0;
        }
        boolean l = x <= panelX + EDGE;
        boolean r = x >= panelX + panelW - EDGE;
        boolean t = y <= panelY + EDGE;
        boolean b = y >= panelY + panelH - EDGE;
        // 标题栏优先判为「拖动移动」——整条标题栏（除左右两角的缩放把手）都能拖着走。
        // 之前先判上边框缩放，导致点标题栏几乎总是变成缩窗口、没法移动面板。
        boolean onTopStrip = y >= panelY && y <= titleBarBottom();
        if (onTopStrip && !l && !r) {
            return -1;
        }
        // 其余边框：缩放（含四个角、左右边、底边、以及标题栏两端的上边角）
        int edges = (l ? 1 : 0) | (r ? 2 : 0) | (t ? 4 : 0) | (b ? 8 : 0);
        return edges;
    }

    /**
     * 按下时判断是否命中标题栏（移动）或边框（缩放），命中则记录起点并进入拖动态。
     * 交互态与浮层态共用。返回 true 表示事件被消费。
     */
    private boolean beginDragOrResize(double x, double y) {
        int hit = hitBorder(x, y);
        if (hit == 0) {
            return false;
        }
        draggingMove = hit == -1;
        resizing = hit > 0;
        resizeLeft = (hit & 1) != 0 ? 1 : 0;
        resizeRight = (hit & 2) != 0 ? 1 : 0;
        resizeTop = (hit & 4) != 0 ? 1 : 0;
        resizeBottom = (hit & 8) != 0 ? 1 : 0;
        dragStartX = x;
        dragStartY = y;
        startX = panelX;
        startY = panelY;
        startW = panelW;
        startH = panelH;
        return true;
    }

    /** 拖动过程：按位移更新面板矩形（交互态/浮层态共用） */
    private void applyDragOrResize(double x, double y) {
        Minecraft mc = minecraft != null ? minecraft : Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        int maxW = mc.getWindow().getGuiScaledWidth();
        int maxH = mc.getWindow().getGuiScaledHeight();
        int dx = (int) Math.round(x - dragStartX);
        int dy = (int) Math.round(y - dragStartY);
        if (draggingMove) {
            panelX = startX + dx;
            panelY = startY + dy;
            panelX = Math.max(2, Math.min(panelX, maxW - panelW - 2));
            panelY = Math.max(2, Math.min(panelY, maxH - panelH - 2));
        } else if (resizing) {
            int minW = 240;
            int minH = 180;
            int nx = startX;
            int ny = startY;
            int nw = startW;
            int nh = startH;
            if (resizeLeft != 0) {
                nx = Math.max(2, Math.min(startX + dx, startX + startW - minW));
                nw = startW + (startX - nx);
            }
            if (resizeRight != 0) {
                nw = Math.max(minW, Math.min(startW + dx, maxW - startX - 2));
            }
            if (resizeTop != 0) {
                ny = Math.max(2, Math.min(startY + dy, startY + startH - minH));
                nh = startH + (startY - ny);
            }
            if (resizeBottom != 0) {
                nh = Math.max(minH, Math.min(startH + dy, maxH - startY - 2));
            }
            panelX = nx;
            panelY = ny;
            panelW = nw;
            panelH = nh;
        }
        // 拖动中实时重排控件坐标（复用 init 的布局逻辑，但避免重建控件丢输入）
        relayoutWidgets();
    }

    /** 拖动结束后收尾：清状态并保存几何 */
    private boolean endDragOrResize() {
        if (!draggingMove && !resizing) {
            return false;
        }
        draggingMove = false;
        resizing = false;
        persistPanelGeometry();
        return true;
    }

    /** 工具栏按钮宽度（按创建顺序），供自动换行布局用 */
    private static final int[] TOOL_BTN_W = {36, 36, 36, 44, 40};

    /**
     * 重新摆放已有控件（不重建，保住输入框内容/焦点）。
     * 顶行 = 输入框 + 提问 + 思考；工具栏按钮按面板宽度流式排布，放不下就换行。
     * 同时算出工具栏实际行数/底边，状态行与答案区据此下移。
     */
    private void relayoutWidgets() {
        if (input == null) {
            return;
        }
        int top = panelY + PAD + TITLE_H + ROW_GAP;
        int innerW = panelW - PAD * 2;
        input.x = panelX + PAD;
        input.y = top;
        input.setWidth(Math.max(40, innerW - BTN_W - THINK_W - ROW_GAP * 2));
        askButton.x = panelX + panelW - PAD - THINK_W - ROW_GAP - BTN_W;
        askButton.y = top;
        thinkButton.x = panelX + panelW - PAD - THINK_W;
        thinkButton.y = top;

        // 工具栏：从左到右摆，剩余宽度放不下当前按钮就换到下一行
        net.minecraft.client.gui.components.AbstractWidget[] tools = {
                visionButton, clearButton, copyButton, modeButton, engineButton
        };
        int rowY = top + INPUT_H + ROW_GAP;
        int cursor = panelX + PAD;
        int right = panelX + panelW - PAD;
        int rows = 1;
        for (int i = 0; i < tools.length; i++) {
            net.minecraft.client.gui.components.AbstractWidget b = tools[i];
            if (b == null) {
                continue;
            }
            int w = Math.min(TOOL_BTN_W[i], innerW);
            if (cursor + w > right && cursor > panelX + PAD) {
                // 本行放不下，换行
                cursor = panelX + PAD;
                rowY += BTN_H + ROW_GAP;
                rows++;
            }
            b.x = cursor;
            b.y = rowY;
            b.setWidth(w);
            cursor += w + ROW_GAP;
        }
        toolbarRows = rows;
        toolbarBottom = rowY + BTN_H;

        // 关闭按钮固定在标题栏右端（唯一关闭入口），不参与工具栏换行；
        // 缩放面板时随 panelW 移动，始终贴右上角。
        if (closeButton != null) {
            closeButton.x = panelX + panelW - PAD - CLOSE_SZ;
            closeButton.y = panelY + (TITLE_H - CLOSE_SZ) / 2;
            closeButton.setWidth(CLOSE_SZ);
            closeButton.setHeight(CLOSE_SZ);
        }
    }

    /** 把当前面板尺寸/位置写回配置并保存 */
    private void persistPanelGeometry() {
        Minecraft mc = minecraft != null ? minecraft : Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        config.wikiQaPosX = panelX;
        config.wikiQaPosY = panelY;
        config.wikiQaPosScreenW = sw;
        config.wikiQaPosScreenH = sh;
        config.wikiQaWidth = panelW;
        double ratio = (double) panelH / sh;
        config.wikiQaHeightRatio = Math.max(0.3, Math.min(0.9, ratio));
        TongyongfanyiClient.getInstance().getConfigManager().save(config);
    }

    // ------------------------------------------------------------------
    // 答案区右侧滚动条：可点轨道、可拖滑块；新问答自动滚到底。
    // ------------------------------------------------------------------
    private boolean draggingScroll;

    private int scrollBarX() {
        return panelX + panelW - PAD - SB_W;
    }

    private int scrollBarTop() {
        return answerTop() + 2;
    }

    private int scrollBarBottom() {
        return panelY + panelH - PAD - 2;
    }

    private int scrollTrackH() {
        return Math.max(1, scrollBarBottom() - scrollBarTop());
    }

    private int scrollThumbH() {
        int track = scrollTrackH();
        int max = maxScroll();
        if (max <= 0) {
            return track;
        }
        return Math.max(16, (int) ((long) track * track / (track + max)));
    }

    private int scrollThumbY() {
        int travel = scrollTrackH() - scrollThumbH();
        int max = maxScroll();
        if (max <= 0 || travel <= 0) {
            return scrollBarTop();
        }
        return scrollBarTop() + (int) ((long) travel * scroll / max);
    }

    private int maxScroll() {
        return Math.max(0, flatConversation().size() * LINE_H - answerViewportH());
    }

    private void scrollFromBar(double mouseY) {
        int travel = scrollTrackH() - scrollThumbH();
        if (travel <= 0) {
            return;
        }
        double ratio = (mouseY - scrollBarTop() - scrollThumbH() / 2.0) / travel;
        ratio = Math.max(0.0, Math.min(1.0, ratio));
        scroll = (int) Math.round(ratio * maxScroll());
    }

    private boolean inScrollBar(double x, double y) {
        return x >= scrollBarX() - 3 && x <= scrollBarX() + SB_W + 3
                && y >= scrollBarTop() && y <= scrollBarBottom();
    }

    private void drawScrollbar(Gfx g) {
        if (maxScroll() <= 0) {
            return;
        }
        int x = scrollBarX();
        int ty = scrollThumbY();
        int th = scrollThumbH();
        g.fill(x, scrollBarTop(), x + SB_W, scrollBarBottom(), 0x40FFFFFF);
        g.fill(x, ty, x + SB_W, ty + th, 0xC0A0D0FF);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        if (selectingText) {
            int[] rc = answerRowCol(event.x(), event.y());
            if (rc != null) {
                selEndRow = rc[0]; selEndCol = rc[1];
            }
            return true;
        }
        if (draggingScroll) {
            scrollFromBar(event.y());
            return true;
        }
        if (draggingMove || resizing) {
            applyDragOrResize(event.x(), event.y());
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        if (selectingText) {
            selectingText = false;
            return true;
        }
        if (draggingScroll) {
            draggingScroll = false;
            return true;
        }
        if (endDragOrResize()) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        KeyEvent event = new KeyEvent(keyCode, scanCode, modifiers);
        // 预览态：Delete（或空输入框时的 Backspace）删掉截图附件
        if (hasCapturePreview() && isCaptureDeleteKey(event)) {
            discardCapture();
            return true;
        }
        if (event.isEscape()) {
            // Esc 不再关闭面板：只把鼠标控制权交还游戏（退回浮层），面板继续显示。
            // 唯一彻底关闭入口是右上角 × 按钮。
            if (parent == null) {
                backToFloating();
            }
            return true;
        }
        if (event.isConfirmation() && !busy && input != null && input.isFocused()) {
            submit();
            return true;
        }
        // 答案区文字的复制/粘贴/全选：输入框聚焦时让 EditBox 自己处理，这里只管答案区
        if ((input == null || !input.isFocused()) && !hasCapturePreview()) {
            if (event.isCopy()) {
                ctxAction(0);   // 复制选中或全部
                return true;
            }
            if (event.isPaste()) {
                ctxAction(1);   // 粘贴到输入框
                return true;
            }
            if (event.isSelectAll()) {
                ctxAction(2);   // 全选对话
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double verticalAmount) {
        // 预览态没有可滚动的对话，吞掉面板内的滚动，避免预览图片"滑动"
        if (hasCapturePreview() && inPanel(mouseX, mouseY)) {
            return true;
        }
        // 只有鼠标在面板内才滚动答案
        if (!inPanel(mouseX, mouseY)) {
            return super.mouseScrolled(mouseX, mouseY, verticalAmount);
        }
        int max = maxScroll();
        int next = scroll - (int) Math.round(verticalAmount * 12);
        scroll = Math.max(0, Math.min(next, max));
        return true;
    }

    private boolean inPanel(double x, double y) {
        return x >= panelX && x <= panelX + panelW && y >= panelY && y <= panelY + panelH;
    }

    /**
     * 关闭按钮命中矩形（按面板几何实时算，不依赖 Button 子控件状态）。
     * 浮层态下 Button 的 hover/active 不一定到位，显式判定才可靠。
     */
    private boolean hitCloseRect(double x, double y) {
        int cx0 = panelX + panelW - PAD - CLOSE_SZ;
        int cy0 = panelY + (TITLE_H - CLOSE_SZ) / 2;
        return x >= cx0 && x <= cx0 + CLOSE_SZ && y >= cy0 && y <= cy0 + CLOSE_SZ;
    }

    /** 走唯一彻底关闭路径：置标志 + onClose（交互态/浮层态共用） */
    private void requestClose() {
        if (closeRequested) {
            return;
        }
        closeRequested = true;
        onClose();
    }

    /** 当前问答模式（非法值回落到 hypixel） */
    private String modeValue() {
        String m = config == null ? null : config.wikiQaMode;
        return "minecraft".equals(m) ? "minecraft" : "hypixel";
    }

    /** 当前思考档位（off/standard/deep） */
    private String thinkLevel() {
        String v = config == null ? null : config.wikiQaThinkLevel;
        return "standard".equals(v) || "deep".equals(v) ? v : "off";
    }

    /** 思考按钮文字：关 / 标准 / 深度 三态，另配 tooltip 说明 */
    private String thinkLabel() {
        String level = thinkLevel();
        return "deep".equals(level) ? I18n.t("wikiqa.think.deep")
                : "standard".equals(level) ? I18n.t("wikiqa.think.on")
                : I18n.t("wikiqa.think.off");
    }

    /** 清除按钮：唯一清空对话上下文的地方 */
    private void clearConversation() {
        releaseCapturePreview();
        turns.clear();
        saveHistory();
        lastQuestion = "";
        plainAnswer = "";
        asked = false;
        status = "";
        scroll = 0;
        if (input != null) {
            input.setValue("");
        }
    }

    /** 状态行 y：工具栏最后一行按钮之下（工具栏行数随宽度自动换行） */
    private int statusY() {
        return toolbarBottom + ROW_GAP;
    }

    private int answerTop() {
        return statusY() + 12 + ROW_GAP;
    }

    /** 回答引擎配置值：local=本地模型；api=在线 API 强模型直答 */
    private String engineValue() {
        String v = config != null ? config.wikiQaEngine : null;
        return "api".equalsIgnoreCase(v) ? "api" : "local";
    }

    private int answerViewportH() {
        return Math.max(20, panelY + panelH - PAD - answerTop());
    }

    /** 面板背景 + 边框（交互态在 extractBackground 画，浮层态在 HUD 画，共用） */
    private void drawPanelFrame(Gfx g) {
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, 0xF014161C);
        g.fill(panelX, panelY, panelX + panelW, panelY + 1, 0xFF5058A0);
        g.fill(panelX, panelY + panelH - 1, panelX + panelW, panelY + panelH, 0xFF5058A0);
        g.fill(panelX, panelY, panelX + 1, panelY + panelH, 0xFF5058A0);
        g.fill(panelX + panelW - 1, panelY, panelX + panelW, panelY + panelH, 0xFF5058A0);
    }

    /** 标题 + 状态行 + 对话区（交互态、浮层态共用） */
    private void drawPanelBody(Gfx g) {
        g.text(font, I18n.t("wikiqa.title"), panelX + PAD, panelY + PAD, 0xFFA0D0FF);
        g.text(font, status, panelX + PAD, statusY(), 0xFFA0D0FF);

        // 有待确认的框选截图：整个答案区改画预览图，不画对话，也不画滚动条、翻译提醒条
        if (hasCapturePreview()) {
            drawCapturePreview(g);
            return;
        }

        // 翻译专用模型提醒（只提醒不禁用）
        if (!warnDismissed && com.tongyongfanyi.local.BundledRuntime.translationOnlyModel()) {
            int wy = answerTop();
            g.fill(panelX + PAD, wy, panelX + panelW - PAD, wy + 22, 0xDDB03020);
            g.text(font, I18n.t("wikiqa.warn"), panelX + PAD + 4, wy + 2, 0xFFFFD080);
            g.text(font, I18n.t("wikiqa.warn_dismiss"), panelX + panelW - 70, wy + 10, 0xFFFFD080);
        }

        int top = answerTop();
        int bottom = panelY + panelH - PAD;
        g.fill(panelX + PAD, top, panelX + panelW - PAD, bottom, 0x88000000);

        // 回答文字是自绘内容：跳过屏幕翻译钩子，防止英文专名被翻回中文
        TranslationHelper.beginSelfDraw();
        try {
            List<FormattedCharSequence> lines = flatConversation();
            int max = maxScroll();
            scroll = Math.max(0, Math.min(scroll, max));
            drawSelection(g);   // 选中高亮画在文字下面
            int y = top + 4 - scroll;
            for (FormattedCharSequence line : lines) {
                if (y >= top && y + LINE_H <= bottom) {
                    g.text(font, line, panelX + PAD + 4, y, 0xFFFFFFFF);
                }
                y += LINE_H;
            }
            if (turns.isEmpty()
                    && !( !warnDismissed && com.tongyongfanyi.local.BundledRuntime.translationOnlyModel())) {
                // 提示文案是多行的（wikiqa.hint 含 \n）。g.text 不会处理换行，整句画会溢出
                // 面板，所以按 \n 拆行、再按面板宽度折行，并裁剪在答案区内。
                int hintX = panelX + PAD + 4;
                int hy = top + 8;
                for (String rawLine : I18n.t("wikiqa.hint").split("\\R", -1)) {
                    if (rawLine.isEmpty()) {
                        continue;
                    }
                    for (FormattedCharSequence fit : font.split(Component.literal(rawLine), answerTextW() - 4)) {
                        if (hy >= top && hy + LINE_H <= bottom) {
                            g.text(font, fit, hintX, hy, 0xFF808080);
                        }
                        hy += LINE_H;
                    }
                }
            }
        } finally {
            TranslationHelper.endSelfDraw();
        }
        drawScrollbar(g);
        drawContextMenu(g);
    }

    /**
     * 确保浮层实例的控件已初始化。浮层实例可能从未作为 Screen setScreen 过，
     * 因此 {@link #init()} 没跑、input/按钮都是 null。这里用当前窗口尺寸手动布局并建控件。
     * 控件可被复用：{@code init()} 里 addRenderableWidget 过的控件仍在 children 里，
     * 只要坐标没变就不重复创建。
     */
    private void ensureFloatingWidgets(int screenW, int screenH) {
        ensureHistoryLoaded();  // 浮层首次打开也恢复历史
        if (input != null) {
            // 已经建过（曾经作为 Screen 打开过）：执行可能的打开待办即可
            consumePendingOpenActions();
            return;
        }
        // 用真实窗口尺寸走一遍建控件逻辑。init() 依赖 width/height（Screen 的字段），
        // 这里直接调覆写的 init()——它在末尾会 consumePendingOpenActions()。
        this.width = screenW;
        this.height = screenH;
        this.init();
    }

    /**
     * 浮层态绘制入口。面板已打开但当前是别的 Screen（或世界内）时把面板画出来。
     *
     * <p>世界内（无 Screen）：由 {@code HudMixin} 在 HUD 层调用，只读。
     * <p>其它 Screen 内：由 {@code WikiOverlayMixin} 在该 Screen 绘制尾部调用，
     * 额外把输入框/按钮也画出来，配合事件分流实现 JEI 式就地交互。
     *
     * @param interactiveWidgets 是否连输入框/按钮一起画（其它 Screen 内为 true）
     */
    public static void drawFloating(Gfx g, int screenW, int screenH,
                                    int mouseX, int mouseY, float delta, boolean interactiveWidgets) {
        WikiQaScreen s = active;
        if (s == null || isInteractive()) {
            return;
        }
        s.ensureFloatingWidgets(screenW, screenH);
        s.mx = mouseX; s.my = mouseY;   // 右键菜单 hover 用
        // 只在窗口尺寸变化时重新布局；否则保留拖动/缩放中的当前矩形，避免每帧抖回原位
        if (s.laidOutW != screenW || s.laidOutH != screenH) {
            s.layoutPanel(screenW, screenH);
            s.laidOutW = screenW;
            s.laidOutH = screenH;
            // 面板矩形变了：工具栏按新宽度重新换行，状态/答案区跟着下移
            s.relayoutWidgets();
        }
        s.drawPanelFrame(g);
        s.drawPanelBody(g);
        if (interactiveWidgets) {
            // 控件是 Renderable，提取其渲染状态即可显示（26.2 用 extractRenderState）
            for (net.minecraft.client.gui.components.events.GuiEventListener child : s.children()) {
                if (child instanceof net.minecraft.client.gui.components.Widget r) {
                    r.render(g.pose, mouseX, mouseY, delta);
                }
            }
        }
    }

    /** 兼容旧调用（世界内 HUD 只读浮层） */
    public static void drawFloating(Gfx g, int screenW, int screenH) {
        drawFloating(g, screenW, screenH, 0, 0, 0f, false);
    }

    /** 供识图/物品问答键在浮层态触发：建好控件并执行打开待办（识图/查询） */
    public void ensureFloatingForAction() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        ensureFloatingWidgets(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
    }

    // ===== 浮层态事件入口：由 WikiOverlayMixin 在 ContainerEventHandler 层分流进来 =====

    /** 浮层点击：命中面板交给控件/滚动条，返回 true 表示吞掉（不再传给底层界面）。 */
    public static boolean floatingMouseClick(MouseButtonEvent event, boolean doubleClick) {
        WikiQaScreen s = active;
        if (!isFloating() || s == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return false;
        }
        s.ensureFloatingWidgets(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
        if (!s.inPanel(event.x(), event.y())) {
            // 点面板外：释放输入焦点，把点击交还底层界面
            if (floatingInputFocused) {
                setFloatingInputFocused(false);
            }
            s.contextMenuOpen = false;
            return false;
        }
        // 右键菜单：菜单开着先处理点击；否则面板内右键就地弹菜单
        if (event.button() == 1) {
            if (s.contextMenuOpen) {
                return s.clickContextMenu(event.x(), event.y());
            }
            s.contextMenuX = (int) event.x();
            s.contextMenuY = (int) event.y();
            s.contextMenuX = Math.min(s.contextMenuX, s.panelX + s.panelW - CTX_W - 4);
            s.contextMenuY = Math.min(s.contextMenuY, s.panelY + s.panelH - CTX_ITEM_COUNT * CTX_ITEM_H - 6);
            s.contextMenuOpen = true;
            return true;
        } else if (s.contextMenuOpen && event.button() == 0) {
            return s.clickContextMenu(event.x(), event.y());
        }
        // 预览态：预览图区域点击全吞掉，避免误触滚动条/底层控件
        if (s.hasCapturePreview() && event.y() >= s.previewBoxTop()) {
            return true;
        }
        // 关闭按钮（×）显式命中：浮层态 Button 子控件的 hover/焦点不可靠，
        // 直接按矩形判定，确保背包等界面上点×也能关（唯一关闭入口）。
        if (event.button() == 0 && s.hitCloseRect(event.x(), event.y())) {
            s.requestClose();
            return true;
        }
        // 标题栏拖动 / 边框缩放：命中即消费，优先于控件
        if (event.button() == 0 && s.beginDragOrResize(event.x(), event.y())) {
            return true;
        }
        // 面板内：先给子控件（输入框/按钮），命中即吞
        for (net.minecraft.client.gui.components.events.GuiEventListener child : s.children()) {
            if (child.mouseClicked(event.x(), event.y(), event.button())) {
                if (child == s.input) {
                    setFloatingInputFocused(true);
                }
                return true;
            }
        }
        if (s.inScrollBar(event.x(), event.y())) {
            s.draggingScroll = true;
            s.scrollFromBar(event.y());
            return true;
        }
        // 答案区左键按下：记录选区起点（浮层无来源链接点击，直接吞掉）
        if (event.button() == 0 && event.y() >= s.answerTop() && event.y() <= s.panelY + s.panelH - PAD) {
            int[] rc = s.answerRowCol(event.x(), event.y());
            if (rc != null) {
                s.selRow = rc[0]; s.selCol = rc[1];
                s.selEndRow = rc[0]; s.selEndCol = rc[1];
                s.selectingText = true;
            }
        }
        // 面板内的空白点击也吞掉，避免穿透到底层界面
        return true;
    }

    public static boolean floatingMouseRelease(MouseButtonEvent event) {
        WikiQaScreen s = active;
        if (!isFloating() || s == null) {
            return false;
        }
        if (s.draggingScroll) {
            s.draggingScroll = false;
            return true;
        }
        if (s.selectingText) {
            s.selectingText = false;
            return true;
        }
        if (s.endDragOrResize()) {
            return true;
        }
        return false;
    }

    public static boolean floatingMouseDrag(MouseButtonEvent event, double dragX, double dragY) {
        WikiQaScreen s = active;
        if (!isFloating() || s == null) {
            return false;
        }
        s.mx = event.x(); s.my = event.y();
        if (s.selectingText) {
            int[] rc = s.answerRowCol(event.x(), event.y());
            if (rc != null) {
                s.selEndRow = rc[0]; s.selEndCol = rc[1];
            }
            return true;
        }
        if (s.draggingScroll) {
            s.scrollFromBar(event.y());
            return true;
        }
        if (s.draggingMove || s.resizing) {
            s.applyDragOrResize(event.x(), event.y());
            return true;
        }
        return false;
    }

    public static boolean floatingMouseScroll(double mouseX, double mouseY, double horiz, double vert) {
        WikiQaScreen s = active;
        if (!isFloating() || s == null) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return false;
        }
        s.ensureFloatingWidgets(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
        if (!s.inPanel(mouseX, mouseY)) {
            return false;
        }
        if (s.hasCapturePreview()) {
            return true;
        }
        int next = s.scroll - (int) Math.round(vert * 12);
        s.scroll = Math.max(0, Math.min(next, s.maxScroll()));
        return true;
    }

    /** 浮层输入框聚焦时，字符输入喂给它 */
    public static boolean floatingCharTyped(CharacterEvent event) {
        WikiQaScreen s = active;
        if (!hasFloatingFocus() || s == null || s.input == null) {
            return false;
        }
        return s.input.charTyped(event.codePoint(), 0);
    }

    /** 浮层输入框聚焦时，按键喂给它；Esc 释放焦点（不关底层界面） */
    public static boolean floatingKeyPressed(KeyEvent event) {
        WikiQaScreen s = active;
        if (!hasFloatingFocus() || s == null || s.input == null) {
            return false;
        }
        // 预览态：Delete（或空输入框时的 Backspace）删掉截图附件
        if (s.hasCapturePreview() && s.isCaptureDeleteKey(event)) {
            s.discardCapture();
            return true;
        }
        if (event.isEscape()) {
            setFloatingInputFocused(false);
            return true;
        }
        if (event.isConfirmation() && !s.busy) {
            s.submit();
            return true;
        }
        return s.input.keyPressed(event.key(), event.scanCode(), event.modifiers());
    }

    /**
     * 背景：聊天框式不遮住游戏，只画一层非常淡的暗色，保证画面还能看清、能继续操作。
     */
    @Override
    public void renderBackground(PoseStack pose) {
        Gfx g = new Gfx(pose, this);
        if (minecraft != null && minecraft.level != null) {
            // 在世界里：几乎透明，游戏画面照常可见
            g.fill(0, 0, width, height, 0x20000000);
        } else {
            // 菜单里：用原版的半透明背景
            super.renderBackground(pose);
        }
        drawPanelFrame(g);
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float delta) {
        Gfx g = new Gfx(pose, this);
        this.renderBackground(pose);
        super.render(pose, mouseX, mouseY, delta);
        this.mx = mouseX; this.my = mouseY;
        drawPanelBody(g);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        MouseButtonEvent event = new MouseButtonEvent(mouseX, mouseY, button);
        // 点在面板外：退回浮层态（光标交还游戏、面板留着），只有快捷键才彻底关闭。
        // 注意必须在 super 之前判断，且只认左键；面板内（含所有控件）照常处理。
        if (parent == null && !inPanel(event.x(), event.y())) {
            backToFloating();
            return true;
        }
        // 右键菜单：菜单开着时先处理菜单点击；否则面板内右键就地弹菜单
        if (event.button() == 1) {
            if (contextMenuOpen) {
                return clickContextMenu(event.x(), event.y());
            }
            if (inPanel(event.x(), event.y())) {
                contextMenuX = (int) event.x();
                contextMenuY = (int) event.y();
                // 菜单贴着面板右/下边界时往里收，避免画到面板外
                contextMenuX = Math.min(contextMenuX, panelX + panelW - CTX_W - 4);
                contextMenuY = Math.min(contextMenuY, panelY + panelH - CTX_ITEM_COUNT * CTX_ITEM_H - 6);
                contextMenuOpen = true;
                return true;
            }
        } else if (contextMenuOpen && event.button() == 0) {
            return clickContextMenu(event.x(), event.y());
        }
        // 预览态：预览图区域点击全吞掉，避免误触旧的滚动条/来源链接/提醒条
        // （删除图片改由键盘 Delete 键，提问由顶部「提问」按钮/回车）
        if (hasCapturePreview() && inPanel(event.x(), event.y()) && event.y() >= previewBoxTop()) {
            return true;
        }
        // 标题栏拖动 / 边框缩放（左键，命中即消费，不传给控件）
        if (event.button() == 0 && beginDragOrResize(event.x(), event.y())) {
            return true;
        }
        // 滚动条：点轨道/抓滑块
        if (inScrollBar(event.x(), event.y())) {
            draggingScroll = true;
            scrollFromBar(event.y());
            return true;
        }
        // 提醒条上的"知道了"
        if (!warnDismissed && com.tongyongfanyi.local.BundledRuntime.translationOnlyModel()) {
            int wy = answerTop();
            if (event.x() >= panelX + panelW - 76 && event.x() <= panelX + panelW
                    && event.y() >= wy + 8 && event.y() <= wy + 24) {
                warnDismissed = true;
                config.wikiQaWarnDismissed = true;
                TongyongfanyiClient.getInstance().getConfigManager().save(config);
                return true;
            }
        }
        // 左键在答案区按下：记录选区起点（不 return，让下面的链接点击照常生效）
        if (event.button() == 0) {
            int top = answerTop();
            int bottom = panelY + panelH - PAD;
            if (event.x() >= panelX + PAD && event.x() <= panelX + panelW - PAD
                    && event.y() >= top && event.y() <= bottom) {
                int[] rc = answerRowCol(event.x(), event.y());
                if (rc != null) {
                    selRow = rc[0]; selCol = rc[1];
                    selEndRow = rc[0]; selEndCol = rc[1];
                    selectingText = true;
                }
            }
        }
        // 来源链接：左键点中答案区的链接行 → 系统浏览器打开
        if (event.button() == 0 && !lineLinks.isEmpty()) {
            int top = answerTop();
            int bottom = panelY + panelH - PAD;
                if (event.x() >= panelX + PAD && event.x() <= panelX + panelW - PAD
                    && event.y() >= top && event.y() <= bottom) {
                int row = (int) ((event.y() - (top + 4 - scroll)) / LINE_H);
                String url = lineLinks.get(row);
                if (url != null) {
                    if (url.startsWith("coord:")) {
                        showCoordinateBeacon(url.substring(6));
                    } else {
                        openSourceLink(url);
                    }
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /**
     * 点坐标行：启动本地光柱（30 秒，纯客户端粒子，不发包），并在聊天栏报一次坐标方便复制。
     * 聊天消息只发给本地玩家（sendSystemMessage），不会进入服务器聊天。
     */
    private void showCoordinateBeacon(String text) {
        double[] c = parseCoord(text);
        if (c == null) {
            return;
        }
        com.tongyongfanyi.wiki.BeaconMarker.show(c[0], c[1], c[2]);
        String pos = String.format(java.util.Locale.ROOT, "%.0f, %.0f, %.0f", c[0], c[1], c[2]);
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            mc.player.sendSystemMessage(Component.literal(
                    I18n.t("wikiqa.coord.beacon", pos)));
        }
        status = I18n.t("wikiqa.coord.status", pos);
        updateButtons();
    }

    /** 用系统默认浏览器打开来源链接；失败则把链接复制到剪贴板并提示。 */
    private void openSourceLink(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(uri);
                status = I18n.t("wikiqa.link_opened");
                return;
            }
            throw new UnsupportedOperationException("no desktop browse");
        } catch (Exception e) {
            // 打不开浏览器就退而求其次：复制 URL，玩家自己粘到浏览器
            if (minecraft != null && minecraft.keyboardHandler != null) {
                minecraft.keyboardHandler.setClipboard(url);
            }
            status = I18n.t("wikiqa.link_copied");
        }
    }

    /**
     * 退回浮层态（不是彻底关闭）：关掉 Screen、光标回到游戏，但面板继续画在 HUD 上。
     * 玩家点面板外走这里；恢复进交互态前记录的底层界面（世界内为 null）。
     */
    private void backToFloating() {
        backToFloatingPublic();
    }

    @Override
    public void onClose() {
        // 唯一彻底关闭入口 = 右上角 × 按钮（它先把 closeRequested 置 true）。
        // 其它任何路径（Esc / B 快捷键 / Minecraft 系统关闭 Screen 回调）走到这里时
        // closeRequested 都是 false：只退回浮层、面板继续显示，绝不销毁。
        if (!closeRequested) {
            if (active == this) {
                backToFloatingPublic();
            }
            return;
        }
        closeRequested = false;
        releaseCapturePreview();
        if (parent != null && minecraft != null) {
            // 从设置页等带父界面打开：回父界面并销毁面板
            setActive(null);
            minecraft.setScreen(parent);
        } else {
            // 独立问答：关掉面板，回到当前底层界面（背包等）/世界。
            // 用「当前的 Screen」而不是 floatingBackScreen：浮层寄生在背包上时，
            // floatingBackScreen 可能没被记过（null），直接用它会把玩家丢回世界。
            net.minecraft.client.Minecraft mc = minecraft != null ? minecraft : net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.gui.screens.Screen current = mc != null && mc.gui != null ? mc.screen : null;
            net.minecraft.client.gui.screens.Screen back =
                    (current != null && current != this) ? current : floatingBackScreen;
            setActive(null);
            if (mc != null) {
                mc.setScreen(back);
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        // 聊天框式：在世界里打开不暂停游戏，可以继续操作
        return parent != null && parent.isPauseScreen();
    }
}
