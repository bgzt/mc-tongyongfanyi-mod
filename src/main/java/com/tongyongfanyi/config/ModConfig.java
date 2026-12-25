package com.tongyongfanyi.config;

/**
 * 通用翻译 Mod 配置，Gson 序列化到 config/tongyongfanyi.json。
 *
 * <p>1.5.0 起模型固定内置在 jar 里（分 qwen35 / qwen25 / hymt 三个版本），不再支持自选模型，
 * 因此没有 model / ollamaPath / modelsPath 这类字段。
 */
public class ModConfig {
    /** 总开关 */
    public boolean enabled = true;
    /** 源语言，{@code auto} 表示自动检测；取值见 {@link Languages} */
    public String sourceLanguage = "auto";
    /** 目标语言，取值见 {@link Languages}；{@code game} 表示跟随游戏语言 */
    public String targetLanguage = "zh-CN";
    /** 设置页界面语言：{@code auto} 跟随游戏语言，或 {@link I18n#UI_LANGUAGES} 里的具体代码 */
    public String uiLanguage = "auto";

    /**
     * 解析「跟随游戏语言」之后的真实目标语言。
     * 提示词、术语表判定和缓存键都必须用这个值，否则玩家把游戏语言从中文改成英文后，
     * 还会继续命中之前缓存的中文译文。
     */
    public String effectiveTarget() {
        return Languages.resolveTarget(targetLanguage);
    }

    /** 翻译服务器系统消息(game messages) */
    public boolean translateGameMessages = true;
    /** 翻译玩家聊天消息 */
    public boolean translateChatMessages = true;
    /** 翻译物品悬停提示 (tooltip) */
    public boolean translateItemTooltips = true;
    /** 翻译模组/界面绘制出来的英文文字（屏幕绘制层通用翻译） */
    public boolean translateScreenText = true;
    /** 翻译世界里立在方块上的告示牌文字（含悬挂告示牌，正反面都算） */
    public boolean translateSignText = true;
    /** 翻译成书（written book）阅读界面里的整页文字 */
    public boolean translateBookText = true;

    /**
     * 整行合并翻译：把同一行里「同色、无点击事件」的多段拼成一句送模型。
     *
     * <p>开（默认）：请求数降到 1/4 左右，翻得快，但小模型对长句更容易逐词直译。
     * 关：仍按段分别翻译（段与段之间不会串），请求多、出现慢，但每段更短更稳。
     */
    public boolean mergeWholeLine = true;
    /** 左上角显示状态行（当前模型 + 是否正在翻译） */
    public boolean showHudStatus = true;

    // ------------------------------------------------------------------
    // 输入翻译：打字时在光标旁实时显示译文，确认发送时把译文发到服务端。
    // 全部默认关/保守值，玩家不主动开启时行为与以前完全一致。
    // ------------------------------------------------------------------
    /** 输入翻译总开关（默认关；关掉时输入什么就发什么） */
    public boolean inputTranslateEnabled = false;
    /** 输入翻译的源语言，默认简体中文；可选 auto 自动检测 */
    public String inputTranslateSource = "zh-CN";
    /** 输入翻译的目标语言，默认英语 */
    public String inputTranslateTarget = "en";
    /** 词表反查：中文命中词表时直接用表里的英文 */
    public boolean inputTranslateGlossary = true;
    /** 显示光标旁的译文气泡 */
    public boolean inputTranslatePreview = true;
    /** 气泡优先放光标上方；放不下自动挪到下方 */
    public boolean inputTranslateAbove = true;
    /** 气泡与输入文字的距离（像素） */
    public int inputTranslateGap = 8;
    /** 按确认后等待译文的最长时间（毫秒），超时发原文 */
    public int inputTranslateWaitMs = 3000;

    // ------------------------------------------------------------------
    // Wiki 问答：按快捷键弹界面，提问时让模型读社区 Wiki 正文用中文回答。
    // 只在玩家主动提问时联网，平时不碰网络。
    // ------------------------------------------------------------------
    /** 翻译专用模型的"效果可能差"提醒是否已确认（本次生效，写盘持久化） */
    public boolean wikiQaWarnDismissed = false;
    /** Wiki 问答模式：hypixel=Hypixel SkyBlock 辅助；minecraft=我的世界通用(搜 MC 百科) */
    public String wikiQaMode = "hypixel";
    /**
     * Wiki 问答思考档位：off=关（快）；standard=开原生 think（严谨但慢）；
     * deep=开 think + 更大 token 预算 + 更强的逐步核对提示（最慢最严谨）。
     * 只影响问答请求，不重载模型、不影响翻译。老配置的 boolean wikiQaThinking 已废弃（读到的是 null → off）。
     */
    public String wikiQaThinkLevel = "off";
    /**
     * 显示的问答历史字数上限：问题+答案累计超过这个字数时，自动删掉最旧的一轮，
     * 免得长会话把面板撑爆。只影响「显示的历史」，不动单轮问答的上下文。
     * 可在 Wiki 问答设置页输入调整（1000~1000000，越大越晚清理）。
     */
    public int wikiQaHistoryLimit = 10000;
    /**
     * Wiki 问答回答引擎：local=本地模型（离线、免费、慢）；api=在线大模型直接回答（快、强、需密钥）。
     * api 模式跳过本地模型与 Wiki 资料整理，直接问在线 AI；未配置密钥时自动回退本地。
     */
    public String wikiQaEngine = "local";
    /**
     * Wiki 问答「输出预算」：单次回答最多生成多少 token（num_predict）。档位 2048/4096/8192/16384。
     * 思考模型会先写 reasoning 再写正文，预算太小会导致正文没额度输出；默认 4096（4K）。
     * 只影响回答长度上限，不占常驻显存（显存由 num_ctx 决定）。
     */
    public int wikiQaOutputTokens = 4096;
    /** 问答智能降级：本地模型答不上来/搜不到资料时，自动改用在线 API 问大模型 */
    public boolean wikiQaApiFallback = true;
    /** 降级优先级：api=先问在线 AI，web=先从网上搜网页（答不上来时另一条作后备） */
    public String wikiQaFallbackOrder = "api";
    /** 识图方式：auto=两路融合；ocr=只读游戏内文字；vision=只用视觉模型 */
    public String visionMode = "auto";
    /**
     * 「模型选择」页的 OCR 选项：读游戏内存里的 Component 文字（任务/BOSS/NPC 名），
     * 零模型、零显存、零下载。识图时与视觉模型结果两路融合、互相印证。
     * 选中纯文本模型时，只有打开它视觉功能才可用；视觉版则可只用视觉、也可叠加它更准。
     */
    public boolean ocrEnabled = false;
    /**
     * OCR 读内存时扫描周围实体的半径（格）：16/24/32/48。
     * 越大能读到更远的 NPC/掉落物，但每帧扫实体开销略增；建议 24，性能不足改 16。
     */
    public int ocrRadius = 24;
    /**
     * 「模型选择」页选中的 Ollama 已装模型名（玩家自己 pull 的、没有 zip 包的模型）。
     * 为空表示用内置模型包（{@link #modelPack}）里的模型。
     */
    public String activeModel = "";
    /**
     * Wiki 侧边面板位置：拖拽定位得到的左上角像素坐标。
     * x<0 表示还没定位过，此时用 wikiQaCorner 的默认角。
     */
    public int wikiQaPosX = -1;
    public int wikiQaPosY = -1;
    /** 拖拽定位时的屏幕分辨率，用于在不同分辨率下按比例缩放位置 */
    public int wikiQaPosScreenW = 0;
    public int wikiQaPosScreenH = 0;
    /** 默认停靠角（未拖拽定位时）：0=左上 1=右上 2=左下 3=右下 */
    public int wikiQaCorner = 1;
    /** 默认距边缘像素（未拖拽定位时） */
    public int wikiQaMargin = 8;
    /** Wiki 侧边面板宽度 */
    public int wikiQaWidth = 260;
    /** Wiki 侧边面板高度占屏幕高度的比例（0.3~0.9） */
    public double wikiQaHeightRatio = 0.38;
    /**
     * 句中术语替换：把句子里的术语用占位符锁成固定译名。
     * 关掉后模型自由翻译整句（语序更自然，但 Purse→钱包 这类固定叫法会变成模型自己猜）。
     */
    public boolean useGlossary = true;

    /**
     * 整句术语固定译名（与上面分开控制）。
     *
     * <p>计分板、按钮、物品名常常整段就是一个术语（{@code Bits:}、{@code Enchanted Hard Stone}），
     * 这种交给模型几乎必然出错（实测 {@code Bits: → 位：}）。所以即使玩家关掉了句中替换，
     * 整句命中也应当直接给固定译名 —— 它不会影响普通句子的语序。
     */
    public boolean glossaryExact = true;
    /**
     * 内置 NEU 物品名表（约 4800 条 SkyBlock 物品名 → 中文）。
     *
     * <p>它的作用是让物品名**整句直接出中文**，不走模型：Hypixel 的物品名大量是
     * 「专名 + 等级」（{@code Acacia Minion XII}、{@code Absorption IV Potion}），
     * 交给 1.8B 模型很容易翻成「金合欢 仆从 十二」这种半成品。
     *
     * <p>关掉它不影响其它翻译，只是物品名重新交给模型/缓存处理；
     * 内存里那张表也不会被加载，省几 MB。
     */
    public boolean itemNameTable = true;
    // ------------------------------------------------------------------
    // 远程数据表：只手动更新。启动、进游戏、切界面都不会发起任何网络请求。
    // 只有玩家点「SkyBlock 翻译增强 → 检查并更新数据表」（或输入 /tyfy tables）
    // 才会去读 manifest、比对版本并下载。下载的表放在
    // config/tongyongfanyi/tables/，之后每次启动优先用这份；
    // 没点过更新就一直用 jar 内置的那份快照。
    // ------------------------------------------------------------------
    /** 数据表仓库，格式 {@code owner/name}。想用自建同步源就改这里 */
    public String tableRepo = "bgzt/tongyongfanyi-data";
    /** 数据表分支 */
    public String tableBranch = "main";
    /** 聊天里的「玩家名: 正文」只翻正文，名字保持原文 */
    public boolean keepSpeakerNames = true;
    /**
     * 单个词也翻译（默认关）。关着时普通单词、术语、地名照常翻译，
     * 只有「在线玩家 ID / 头顶用户名」被精确过滤；打开后连玩家 ID 也送模型
     * （可能音译人名，且会明显增加请求量）。
     */
    public boolean translateSingleWords = false;

    /**
     * 智能翻译（默认开）：先判断这段英文「值不值得翻」再送模型 ——
     * 玩家 ID、称号、游戏内时间、网址、装饰符号、人名一律跳过，
     * 只翻真正有语义的句子和术语。
     *
     * <p>关掉之后不再做任何判断，只要带英文字母就送去翻译，
     * 代价是玩家名会被音译成中文、请求量明显上升（容易被模型照抄→判失败→重试）。
     */
    public boolean smartTranslate = true;
    /** 最短翻译长度(字符), 太短不翻译 */
    public int minLength = 3;
    /** 内存缓存的条目上限 */
    public int cacheSize = 2048;
    /** 已含中文的消息不再翻译(避免二次翻译) */
    public boolean skipIfContainsChinese = true;
    /**
     * 本地模型的翻译线程数。默认 1（串行），上限 8：
     * 每多一路并行就多一份 KV 缓存（约 96MB/路），低配机器建议保持 1。
     */
    public int translationThreads = 1;

    /**
     * 本地模型推理用的 CPU 线程数（Ollama num_thread）。0 = 自动（Ollama 按物理核心数自己定，
     * 通常是核心数，容易把大核占满）。对混合架构 CPU（如 Intel HX 系列 6 大核+8 小核），
     * 显式设成 4~6 可给系统实时音频（杜比音效）/游戏主线程留核，避免被推理线程挤爆；
     * 设更大则翻译更快但 CPU 占用更高。改动后重启服务生效。
     */
    public int localCpuThreads = 0;

    /**
     * 在线 API 的翻译线程数，和 {@link #translationThreads} 完全独立。
     *
     * <p>本地受显存和「单模型一次只能跑一路推理」限制，1~4 就到顶了；
     * 云端 API 天生并发，开 6~8 路能把一屏文字一次发完，不会像本地那样排队。
     * 分开存是为了切后端时不用反复手动改数字 —— 切回本地仍用原来那个 1。
     */
    public int apiThreads = 6;

    /** 单次翻译请求超时(毫秒) */
    public int timeoutMs = 20000;

    /**
     * 本地模型上下文长度（num_ctx）。0 = 用默认（桌面 1536 / 手机 512）。
     * 调大能容纳 Wiki 问答的长资料、减少小模型「复读 A」；
     * 但 KV 缓存按 token 线性占显存，且改了要重启模型服务（约 2~5 秒）。
     */
    public int localNumCtx = 0;

    /**
     * 本地模型是否开启思考（Ollama 的 {@code think} 参数）。
     *
     * <p>默认关。Qwen3.5 是 thinking 模型，开思考会先输出一大段推理再给正文：
     * 单条延迟翻几倍，还可能把 {@code num_predict} 预算吃光导致译文为空。
     * 翻译是短句任务，用不上推理，所以只提供开/关，不提供强度档
     * （Ollama 协议本身也没有 reasoning_effort / budget_tokens 这类参数）。
     */
    public boolean localThinking = false;

    /**
     * 识图（视觉模型）是否开思考，默认关。
     *
     * <p>官方基准与社区实测中，截图 OCR 类感知任务关思考反而更准（0.8B：OCRBench 79.1 vs 74.5、
     * CC-OCR 66.7 vs 63.2）；开思考更慢且更容易把输出预算耗光返回空。留在设置页只是给
     * 需要看图推理（认造型/图表）的玩家一个开关，默认关。
     */
    public boolean localVisionThinking = false;

    /**
     * 闲置多久之后释放模型显存（分钟，0 = 不释放）。
     *
     * <p>模型常驻显存约 1.6GB，挂着不动也占着。默认 10 分钟没有任何翻译请求就把它卸掉，
     * 下次需要翻译再自动加载（1~2 秒，只发生一次）。
     *
     * <p>为什么是「闲置才释放」而不是「定时清上下文」：每次请求都是无状态的
     * （只发 system + 这一句），模型侧没有会累积的上下文，定时卸载只会白白多付
     * 一次 1~2 秒的加载，玩的时候就是每 N 分钟卡一下。闲置释放则不会撞上正在翻译的时刻。
     */
    public int idleReleaseMinutes = 10;

    /**
     * 选中的模型包 id（{@code mods/tongyongfanyi-model-*.zip} 里的 id）。
     * 空 = 自动选按显示名排序的第一个。设置页「模型包」下拉会写这里。
     */
    public String modelPack = "";

    /**
     * 自定义模型目录（玩家在「模型选择」页自己选的文件夹）。空 = 未设置。
     *
     * <p>该文件夹下放的两类东西都能被模型选择页扫描到：
     * <ul>
     *   <li>模组模型包 zip（内部含 {@code tongyongfanyi/model.properties}，文件名不限）；</li>
     *   <li>Ollama 能识别的模型目录（含 {@code manifests/} 与 {@code blobs/}）。</li>
     * </ul>
     * 选中的是这里的 Ollama 模型时，启动本地服务会把 {@code OLLAMA_MODELS} 指向该目录。
     */
    public String customModelPath = "";

    /**
     * Ollama 运行时来源：
     * <ul>
     *   <li>{@code auto}：优先用本机安装的 Ollama（版本够新时省掉 122 MB 解包）；
     *       找不到或版本过旧才解 {@code mods/} 里的运行时包。</li>
     *   <li>{@code bundled}：强制用运行时包，完全不碰本机安装的 Ollama。
     *       适合「本机 Ollama 版本旧/被改过/想让版本固定」的情况。</li>
     * </ul>
     * 注意：模型包里只有模型名、没有权重时，必须依赖本机 Ollama，
     * 此时 {@code bundled} 会直接报错而不是静默回落。
     */
    public String runtimeMode = "auto";

    /**
     * 翻译后端：
     * <ul>
     *   <li>{@code local}：本地 Ollama（内置运行时或模型包），离线；</li>
     *   <li>{@code api}：OpenAI 兼容的在线接口，密钥单独存在 secret 文件里。</li>
     * </ul>
     */
    public String translateBackend = "local";

    /** API 预设：{@code deepseek} / {@code mimo} / {@code custom} */
    public String apiProvider = "deepseek";

    /** API 协议：{@code openai}（/v1/chat/completions）或 {@code ollama}（/api/chat） */
    public String apiProtocol = "openai";

    /** API 模式的 Base URL，不含 {@code /v1/chat/completions}；默认 DeepSeek */
    public String apiBaseUrl = "https://api.deepseek.com";

    /** API 模式的模型名 */
    public String apiModel = "deepseek-chat";

    /**
     * 思考强度：{@code off} / {@code low} / {@code medium} / {@code high}。
     *
     * <p>翻译场景默认关掉：思考 token 既慢又贵，还会把 {@code max_tokens}
     * 挤占掉导致正文为空。需要模型处理复杂长句时可以调高。
     */
    public String apiReasoning = "off";

    // ------------------------------------------------------------------
    // 翻译优先级（1 最高，5 最低）。翻译线程有限，同时涌入大量文本时，
    // 数字小的来源先出队 —— 你觉得哪儿更该先看到中文就把它调小。
    // ------------------------------------------------------------------

    /** 聊天栏 / NPC 对话 */
    public int priorityChat = 1;
    /** 物品悬停提示（名称 + lore） */
    public int priorityTooltip = 2;
    /** 右侧计分板 */
    public int priorityScoreboard = 3;
    /** 模组/原版界面上的绘制文字（背包、菜单等） */
    public int priorityScreen = 4;
    /** 屏幕标题、动作栏、Boss 血条、头顶名 */
    public int priorityHud = 5;
    /**
     * 物品大列表界面（REI / JEI / NEU 物品浏览器）。
     *
     * <p>这类界面一屏能画出上千件物品，每件都要翻名字和描述，量级远超其它来源。
     * 默认给最低档（6），让聊天、悬停提示、计分板都排在它前面 ——
     * 否则一打开物品列表，正常文本全被挤到后面。
     */
    public int priorityItemList = 6;

    /**
     * 推理设备：{@code auto} / {@code gpu} / {@code cpu}。
     * gpu 只在本机确有可用显卡时才会出现在设置页里。
     */
    public String device = "auto";
}
