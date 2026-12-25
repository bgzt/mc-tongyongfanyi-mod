package com.tongyongfanyi.wiki;

import com.tongyongfanyi.config.Languages;
import com.tongyongfanyi.translate.Glossary;
import com.tongyongfanyi.translate.TranslationManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Wiki 问答引擎：把"模型提炼搜索词 → 模组抓 Wiki → 模型读资料回答"串成一次提问。
 *
 * <p>整个流程在调用方给的后台线程里跑（GUI 不能阻塞），通过 {@code progress} 回调
 * 把状态送回界面。模型调用的后端差异由 {@link TranslationManager#chatRaw} 抹平，
 * 本地 Ollama / 在线 API / Anthropic 都能用。
 *
 * <p><b>联网边界</b>：只有 {@link #ask} 被调用时才会发请求，且只在用户按回车提问后调用。
 * 打开界面、切屏、关闭界面都不联网。
 *
 * <p><b>三轮上限</b>（防 2B 陷入"再搜一次"循环）：
 * <ol>
 *   <li>SEARCH：模型给搜索词 → 抓多篇 → 整理资料</li>
 *   <li>ANSWER 或 MORE：能答就答，答不了补查一个词</li>
 *   <li>MORE 之后强制 ANSWER，不再给工具机会</li>
 * </ol>
 * 任何一步解析失败都退回固定兜底：用问题里的英文专名搜 Top1，直接让模型回答。
 */
public final class WikiQaEngine {
    private static final Logger LOGGER = LoggerFactory.getLogger("tongyongfanyi-wiki");
    /** 模型调用温度：检索/阅读要稳定，不要发散 */
    private static final double TEMP = 0.1;
    private static final int SEARCH_TOKENS = 64;

    /**
     * Wiki 问答专用请求超时（毫秒）：不受翻译用的全局 timeoutMs（默认 20s）限制。
     * 原生思考模型在 GPU 上写 4K 推理+正文常要 30~60s，20s 会直接掐断→问答失败。
     * 给 90s 充足预算，且下面阶段3 对超时做关思考重试/降级，不会一直干等。
     */
    private static final int WIKI_QA_TIMEOUT_MS = 90_000;

    /**
     * 单次回答的输出预算（num_predict），读设置页的 wikiQaOutputTokens。
     * 思考模型会先写 reasoning 再写正文，预算太小正文就没额度；默认 4K。
     * 非法/旧配置回退 4096。
     */
    private int answerTokens() {
        int v = (manager != null && manager.config() != null)
                ? manager.config().wikiQaOutputTokens : 0;
        return (v >= 1024 && v <= 65536) ? v : 4096;
    }

    /** 当前思考档位（off/standard/deep），非法值回落 off */
    private String thinkLevel() {
        if (manager == null || manager.config() == null) {
            return "off";
        }
        String v = manager.config().wikiQaThinkLevel;
        return "standard".equals(v) || "deep".equals(v) ? v : "off";
    }

    /** 回答语言：跟随设置的翻译目标语言（如"简体中文"/"日语"），默认简体中文 */
    private String answerLang() {
        if (manager == null || manager.config() == null) {
            return "简体中文";
        }
        return Languages.promptName(Languages.TARGETS, manager.config().targetLanguage);
    }

    private final TranslationManager manager;
    /** 缓存条目：答案正文 + 来源标题 + 来源链接，保证缓存命中时链接也在 */
    private record Cached(String answer, List<String> titles, List<String> urls) {
    }
    /** 同一次游戏内的问题缓存，避免反复问同一句反复联网 */
    private final Map<String, Cached> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
                    return size() > 32;
                }
            });

    public WikiQaEngine(TranslationManager manager) {
        this.manager = manager;
    }

    /** 一次问答的结果 */
    public record Result(String answer, List<String> sourceTitles, boolean fromCache,
                         List<String> sourceUrls) {
        /** 无来源链接时的便捷构造（沿用旧调用点） */
        public Result(String answer, List<String> sourceTitles, boolean fromCache) {
            this(answer, sourceTitles, fromCache, List.of());
        }
    }

    /**
     * 提问。<b>阻塞方法</b>，调用方需在后台线程执行。
     *
     * @param question 玩家的完整问题
     * @param progress 状态回调（可 null），会在非渲染线程被调用
     */
    public Result ask(String question, Consumer<String> progress) {
        if (question == null || question.isBlank()) {
            return new Result("请输入问题", List.of(), false);
        }
        String q = question.trim();
        LOGGER.info("Wiki 提问：{}", q.replace('\n', ' ').substring(0, Math.min(300, q.replace('\n', ' ').length())));
        // 物品问答（快捷键）的问题首行带「物品名：X」。0.8B 经常把物品名丢掉、只拿描述里的
        // 地名/机器名当搜索词（Suspicious Scrap → 搜成 Glacite Tunnels）；这里先把物品名取出来，
        // 后面强制放入首搜索词，并把抓到的资料聚焦到这个物品的条目。
        String itemName = WikiPrompts.extractItemName(q);
        if (itemName != null) {
            LOGGER.info("Wiki 物品问答：物品名「{}」，问题：{}", itemName, q.replace('\n', ' '));
        }
        // 不同思考档位的答案不同，缓存分开，避免切档后命中上一档的答案；
        // 回答引擎（本地/API）也分开，避免切引擎后命中另一条路的旧答案。
        String level = thinkLevel();
        String engine = (manager != null && manager.config() != null && manager.config().wikiQaEngine != null)
                ? manager.config().wikiQaEngine : "local";
        boolean apiEngine = "api".equalsIgnoreCase(engine);
        String cacheKey = engine + "|" + level + "|" + q;
        Cached cached = cache.get(cacheKey);
        if (cached != null) {
            say(progress, "已从缓存读取");
            return new Result(cached.answer(), cached.titles(), true, cached.urls());
        }

        // 问答模式：hypixel=Hypixel 百科；minecraft=我的世界通用百科。只影响搜索源和提示词。
        String mode = (manager != null && manager.config() != null)
                ? manager.config().wikiQaMode : "hypixel";
        WikiFetcher.setMode(mode);

        // ---- 在线 API 直答模式：跳过本地模型与 Wiki 资料整理，直接问在线大模型 ----
        // 未配置密钥/接口时自动回退本地流程，并在状态里说明原因（不发无效请求）。
        if (apiEngine) {
            Result apiResult = answerViaApi(q, mode, progress);
            if (apiResult != null) {
                cache.put(cacheKey, new Cached(apiResult.answer(), apiResult.sourceTitles(),
                        apiResult.sourceUrls()));
                return apiResult;
            }
            say(progress, "在线 AI 未配置，已改用本地模型…");
        }

        try {
            // ---- 阶段 1：模型提炼搜索词 ----------------------------------
            say(progress, "正在理解问题…");
            String rawSearch = manager.chatRaw(
                    WikiPrompts.searchSystem(mode), WikiPrompts.searchUser(q), TEMP, SEARCH_TOKENS);
            LOGGER.info("Wiki 阶段1 模型原始输出：{}", rawSearch);
            String[] queries = WikiPrompts.parseSearch(rawSearch);
            if (queries == null || queries.length == 0) {
                // 兜底 1：模型没给 SEARCH: 指令时，从它的输出里抠英文专名
                queries = fallbackTerms(rawSearch);
                // 兜底 2：抠不到就把整句问题用术语表反查成英文再抠（"挖掘速度"→"Mining Speed"）
                if (queries.length == 0) {
                    String reversed = Glossary.reverseReplace(q);
                    LOGGER.info("Wiki 搜索词兜底：词表反查 {} → {}", q, reversed);
                    queries = fallbackTerms(reversed == null ? q : reversed);
                }
            }
            boolean mcMode = "minecraft".equals(mode);
            // 词表反查补强：小模型提炼搜索词时经常把物品类别词译错（如「护符」→ Shield | Armor），
            // 还会漏掉问题里本来就有的专名。模型原词优先，词表能识别的具体英文短语补在后面
            // （泛类别词 Talisman/Armor/Shield 不补，避免制造噪音）。
            {
                java.util.List<String> merged = new java.util.ArrayList<>();
                java.util.Set<String> generic = java.util.Set.of(
                        "talisman", "ring", "sword", "armor", "shield", "potion", "helmet", "boots",
                        "leggings", "chestplate", "staff", "wand", "orb", "item", "weapon", "equipment");
                for (String term : queries) {
                    String t = term == null ? "" : term.trim();
                    if (t.isEmpty() || merged.size() >= 4) {
                        continue;
                    }
                    boolean dup = false;
                    for (String x : merged) {
                        if (x.equalsIgnoreCase(t)) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        merged.add(t);
                    }
                }
                for (String term : com.tongyongfanyi.translate.Glossary.reverseTerms(q)) {
                    String t = term == null ? "" : term.trim();
                    if (t.isEmpty() || merged.size() >= 5) {
                        continue;
                    }
                    boolean specific = t.contains(" ") || !generic.contains(t.toLowerCase(java.util.Locale.ROOT));
                    if (!specific) {
                        continue;
                    }
                    boolean dup = false;
                    for (String x : merged) {
                        if (x.equalsIgnoreCase(t)) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        merged.add(t);
                    }
                }
                // 中文物品类别词 → 英文类别词：按功能找东西时（"有什么加夜视的护符/装备"）
                // 必须有一路类别查询才能把 Accessories / Equipment 这类总览页搜回来，
                // 不能指望小模型每次都翻对类别（之前把「护符」翻成 Shield | Armor）。
                String[][] categoryHints = {
                        {"护符", "Accessory"}, {"饰品", "Accessory"}, {"装备", "Equipment"},
                        {"盔甲", "Armor"}, {"防具", "Armor"}, {"头盔", "Helmet"},
                        {"胸甲", "Chestplate"}, {"护腿", "Leggings"}, {"靴子", "Boots"},
                        {"戒指", "Ring"}, {"权杖", "Wand"}, {"法杖", "Staff"},
                        {"剑", "Sword"}, {"药水", "Potion"}, {"宠物", "Pet"},
                        {"宝珠", "Orb"}, {"图腾", "Talisman"}, {"武器", "Weapon"}
                };
                for (String[] hint : categoryHints) {
                    if (!q.contains(hint[0]) || merged.size() >= 5) {
                        continue;
                    }
                    boolean dup = false;
                    for (String x : merged) {
                        if (x.equalsIgnoreCase(hint[1])) {
                            dup = true;
                            break;
                        }
                    }
                    if (!dup) {
                        merged.add(hint[1]);
                    }
                }
                if (!merged.isEmpty()) {
                    queries = merged.toArray(new String[0]);
                    LOGGER.info("Wiki 阶段1 补强后搜索词：{}", String.join(" | ", queries));
                }
            }
            // Hypixel 模式：英文 Wiki 搜中文必失败，逐词反查成英文。
            // 通用模式：保留中文原问题作为一路查询（zh.minecraft.wiki 搜中文命中率高），
            // 英文词照留。WikiFetcher 内部会按中英文把词投给对应百科。
            if (mcMode) {
                java.util.List<String> merged = new java.util.ArrayList<>();
                merged.add(q); // 中文原问题，投给中文百科
                java.util.Collections.addAll(merged, queries);
                queries = merged.toArray(new String[0]);
            } else {
                queries = toEnglishTerms(queries, q);
            }
            // 物品问答：物品名必须排第一搜索词——无论模型提炼出了什么，都不能把玩家要问的
            // 物品本身丢掉（否则搜回来的是描述里提到的地名/机器条目）。
            if (itemName != null && !itemName.isBlank()) {
                List<String> withItem = new ArrayList<>();
                withItem.add(itemName);
                if (queries != null) {
                    for (String t : queries) {
                        if (t == null || t.isBlank() || t.trim().equalsIgnoreCase(itemName)) {
                            continue;
                        }
                        withItem.add(t.trim());
                    }
                }
                queries = withItem.toArray(new String[0]);
                LOGGER.info("Wiki 物品问答：物品名已强制为首搜索词「{}」", itemName);
            }
            LOGGER.info("Wiki 最终搜索词：{}", String.join(" | ", queries));
            if (queries.length == 0) {
                // 小模型提炼不出专名时不要直接报错：把整句问题当作一个查询投给百科/网页。
                // 中文百科对整句有时能命中；实在搜不到，下面的 degrade 还会问 API/搜网页。
                LOGGER.info("Wiki 阶段1 未提炼出专名，改用整句问题直接搜索：{}", q);
                say(progress, "没提炼出专名，改用整句直接搜索…");
                queries = new String[]{q};
            }

            // ---- 阶段 2：抓 Wiki + 整理资料 --------------------------------
            List<WikiFetcher.Page> pages = new ArrayList<>();
            if (itemName != null && !itemName.isBlank()) {
                // 物品名精确条目优先直接抓：相关性搜索有时把物品本身排到很后面
                // （实测搜 Suspicious Scrap 排第 5），直接按物品名取那条最稳。
                WikiFetcher.Page exact = WikiFetcher.fetchOne(itemName, progress);
                if (exact != null) {
                    pages.add(exact);
                    LOGGER.info("Wiki 物品问答：直接读取物品条目「{}」", exact.title());
                }
            }
            pages.addAll(WikiFetcher.fetch(List.of(queries), progress));
            // 物品问答：只要抓到了标题就是该物品的条目，就只拿这些条目当资料；
            // 同批抓回来的 Glacite Tunnels 之类描述里提到的地名条目不要再掺进去把答案带偏。
            if (itemName != null && !itemName.isBlank() && !pages.isEmpty()) {
                List<WikiFetcher.Page> matched = new ArrayList<>();
                java.util.Set<String> seenTitle = new java.util.LinkedHashSet<>();
                for (WikiFetcher.Page p : pages) {
                    if (titleMatchesItem(p.title(), itemName) && seenTitle.add(p.title())) {
                        matched.add(p);
                    }
                }
                if (!matched.isEmpty()) {
                    LOGGER.info("Wiki 物品问答：按物品名「{}」聚焦 {} 篇（原 {} 篇）：{}",
                            itemName, matched.size(), pages.size(),
                            matched.stream().map(WikiFetcher.Page::title).toList());
                    pages = matched;
                }
            }
            if (pages.isEmpty()) {
                // 百科没搜到：按优先级走降级路线（问 API / 从网上搜）
                Result d = degrade(q, "", queries, mode, progress, "百科没搜到条目");
                if (d != null) {
                    return d;
                }
                return new Result("没有找到相关的资料，或网络暂时不可用", List.of(), false);
            }
            List<String> sources = new ArrayList<>();
            List<String> sourceUrls = new ArrayList<>();
            StringBuilder materials = new StringBuilder();
            // 各篇整理结果保留：阶段 3 本地模型整理失败时，用最相关的一篇精简重试
            List<String> preparedList = new ArrayList<>();
            int budget = totalBudgetChars();
            int perPage = perPageChars(budget);
            for (WikiFetcher.Page p : pages) {
                String prepared = WikiPreprocessor.prepare(p, q, perPage);
                if (prepared == null || prepared.isBlank()) {
                    continue;
                }
                preparedList.add(prepared);
                if (materials.length() + prepared.length() > budget) {
                    int left = budget - materials.length();
                    if (left > 100) {
                        materials.append(prepared, 0, left).append("\n（资料已截断）\n");
                        sources.add(p.title());
                        sourceUrls.add(p.url());
                    }
                    break;
                }
                materials.append(prepared).append('\n');
                sources.add(p.title());
                sourceUrls.add(p.url());
            }
            LOGGER.info("Wiki 阶段2 抓到 {} 篇，整理资料 {} 字符，来源：{}",
                    sources.size(), materials.length(), sources);
            if (materials.length() == 0) {
                Result d = degrade(q, "", queries, mode, progress, "百科条目没有正文");
                if (d != null) {
                    return d;
                }
                return new Result("资料里没有可用于回答的内容", sources, false);
            }

            // ---- 阶段 3：本地模型读资料回答（允许一次 MORE）------------------
            // 异常安全：本地思考模型可能超时（GPU 上写推理几十秒）或直接抛异常。
            // 任何失败都转成"本次没拿到答案"(null)，交给下面的关思考重试 / 智能降级接手，
            // 绝不让异常冒泡到最外层把整个问答判成"问答失败"（那样连网页兜底都不跑）。
            say(progress, "正在阅读资料并整理答案…");
            String answer;
            try {
                answer = chatAnswer(q, materials.toString(), true, progress, false, WIKI_QA_TIMEOUT_MS);
            } catch (Exception e) {
                LOGGER.info("Wiki 阶段3 思考档请求失败（{}），关思考重试", e.toString());
                answer = null;
            }
            // 退化输出（复读 / 把提示词原样吐回 / 正文被思考吃空）或请求失败：
            // 实测根因是原生 thinking 模型开 think 后一直推理到 token 耗尽、正文为空，
            // 代码又把空内容兜底成提示词原文；GPU 上还可能直接超时。两种都靠关思考重发一次解决。
            if (answer == null || WikiPrompts.isDegenerate(answer)) {
                if (answer != null) {
                    LOGGER.warn("Wiki 阶段3 检测到退化输出，关思考重试：{}",
                            answer.substring(0, Math.min(60, answer.length())));
                }
                say(progress, "本地思考输出异常，关闭思考重试…");
                try {
                    answer = chatAnswer(q, materials.toString(), false, progress, true, WIKI_QA_TIMEOUT_MS);
                } catch (Exception e) {
                    LOGGER.info("Wiki 阶段3 关思考重试也失败（{}），走降级", e.toString());
                    answer = null;
                }
            }

            // ---- 智能降级：百科文章答不上来 → 按优先级走求助路线 -------------
            // 触发条件：仍退化 / 明说"资料里没提到" / 空答案 / 本地请求失败
            boolean unhelpful = answer == null || WikiPrompts.isDegenerate(answer)
                    || WikiPrompts.saysNoInfo(answer);
            // 退化/空壳但百科明明抓到了条目：先用「最相关的一篇 + 截短」重试一次本地整理。
            // 实测 4B 读 3000 字多篇资料会复读原文，但读 800 字左右的单条能正常给出答案
            // （网页路线成功时摘要也就几百字，是同一套提示词）。避免明明有百科资料却直接跳去搜网页。
            if (unhelpful && !preparedList.isEmpty()) {
                String focused = pickFocused(preparedList, queries);
                if (focused != null) {
                    LOGGER.info("Wiki 阶段3 本地整理不可用，改用精简资料重试（{} 字符）", focused.length());
                    say(progress, "资料太长没答好，精简后重试…");
                    try {
                        String focusedAnswer = chatAnswer(q, focused, false, progress, true, WIKI_QA_TIMEOUT_MS);
                        if (focusedAnswer != null && !WikiPrompts.isDegenerate(focusedAnswer)
                                && !WikiPrompts.saysNoInfo(focusedAnswer)) {
                            answer = focusedAnswer;
                            unhelpful = false;
                            LOGGER.info("Wiki 阶段3 精简重试成功（{} 字符）", focusedAnswer.length());
                        }
                    } catch (Exception e) {
                        LOGGER.info("Wiki 阶段3 精简重试失败：{}", e.toString());
                    }
                }
            }
            if (unhelpful) {
                String why = (answer == null || WikiPrompts.isDegenerate(answer))
                        ? "本地模型无法整理答案" : "本地模型没找到答案";
                LOGGER.info("Wiki 触发智能降级：{}", why);
                Result d = degrade(q, materials.toString(), queries, mode, progress, why);
                if (d != null) {
                    return d;
                }
                // 两条求助路线都不可用：回来源列表兜底
                if (answer == null || WikiPrompts.isDegenerate(answer)) {
                    String fallback = "本地模型暂时无法整理答案，联网求助也未成功。\n"
                            + "已找到的资料，你可以直接查看：\n"
                            + String.join("\n", sourceLinks(sources, sourceUrls));
                    return new Result(fallback, sources, false, sourceUrls);
                }
            }
            LOGGER.info("Wiki 阶段3 最终答案（{} 字符）：{}", answer.length(),
                    answer.length() > 200 ? answer.substring(0, 200) + "…" : answer);
            cache.put(cacheKey, new Cached(answer, sources, sourceUrls));
            return new Result(answer, sources, false, sourceUrls);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result("已取消", List.of(), false);
        } catch (Exception e) {
            LOGGER.info("Wiki 问答失败：{}", e.toString());
            return new Result("问答失败：" + e.getMessage(), List.of(), false);
        }
    }

    /**
     * 模型回答；如果它要 MORE，就补查一次再强制出答案。
     *
     * @param forceNoThink true=强制关思考重试。原生 thinking 模型（如 4B）一旦开 think 会一直
     *                     推理到 token 耗尽、正文为空，此时必须关思考重发才能拿到答案。
     */
    private String chatAnswer(String question, String materials, boolean moreAllowed,
                              Consumer<String> progress, boolean forceNoThink,
                              int timeoutMs) throws Exception {
        String mode = (manager != null && manager.config() != null)
                ? manager.config().wikiQaMode : "hypixel";
        String level = thinkLevel();
        boolean thinking = !forceNoThink && !"off".equals(level);
        boolean deep = "deep".equals(level);
        String system = WikiPrompts.answerSystem(mode, moreAllowed, answerLang());
        if (thinking) {
            // 不重载模型、不换后端：只给这次请求开原生 think + 追加严谨提示。
            system = system + (deep
                    ? "\n【深度思考】逐条核对资料中的每一处依据，先列出关键证据点，再综合给出结论；"
                            + "指出结论来自资料的哪一段。不要输出思考过程本身。"
                    : "\n【思考模式】先在心里核对资料依据，再给出结论；"
                            + "结论要明确，并指出依据来自资料的哪一处。不要输出思考过程本身。");
        }
        String user = WikiPrompts.answerUser(question, materials);
        // 输出预算统一由设置页的 wikiQaOutputTokens 决定（默认 4K）。
        // 思考档位只控制 think 开关与提示词严谨度，不再另外改 token 上限。
        int tokens = answerTokens();
        // thinking=null 沿用全局（翻译默认关）；这里显式传本次档位开关，答完不影响翻译请求
        Boolean thinkFlag = thinking ? Boolean.TRUE : Boolean.FALSE;
        String raw = manager.chatRaw(system, user, TEMP, tokens, thinkFlag, timeoutMs);
        String more = moreAllowed ? WikiPrompts.parseMore(raw) : null;
        if (more != null && !more.isBlank()) {
            say(progress, "资料不够，补查：" + more);
            WikiFetcher.Page extra = WikiFetcher.fetchOne(more, progress);
            if (extra != null) {
                int budget2 = totalBudgetChars();
                String prepared = WikiPreprocessor.prepare(extra, question, perPageChars(budget2));
                if (prepared != null && !prepared.isBlank()) {
                    String follow = WikiPrompts.moreFollowup(prepared);
                    String followSystem = WikiPrompts.answerSystem(mode, false, answerLang());
                    if (thinking) {
                        followSystem = followSystem + (deep
                                ? "\n【深度思考】逐条核对依据再下结论，指出来源段落，不要输出思考过程本身。"
                                : "\n【思考模式】先核对资料依据再下结论，不要输出思考过程本身。");
                    }
                    raw = manager.chatRaw(followSystem, follow, TEMP, tokens, thinkFlag, timeoutMs);
                }
            }
            // 补查后无论模型怎么答，都按最终答案处理，不再给工具机会
        }
        String answer = WikiPrompts.cleanAnswer(raw);
        return answer.isBlank() ? "模型没有给出答案，请换个问法再试" : answer;
    }


    /**
     * 智能降级总入口：百科文章答不上来时，按玩家设定的优先级尝试两条求助路线。
     *
     * <p>两条路线：
     * <ol>
     *   <li>API：问在线大模型（需开启 wikiQaApiFallback + 配好 API）；</li>
     *   <li>Web：从网上搜网页（Bing），把摘要当资料让本地模型再答一次。</li>
     * </ol>
     * 按 {@code wikiQaFallbackOrder}（api / web）决定先后：第一条失败自动试第二条。
     * 任一条成功即返回；都失败返回 null，由调用方给兜底。
     */
    private Result degrade(String question, String materials, String[] queries, String mode,
                           Consumer<String> progress, String why) {
        com.tongyongfanyi.config.ModConfig cfg = manager.config();
        if (cfg == null) {
            return null;
        }
        String order = "web".equalsIgnoreCase(cfg.wikiQaFallbackOrder) ? "web" : "api";
        String first = order, second = "api".equals(order) ? "web" : "api";
        Result r = tryRoute(first, question, materials, queries, mode, progress, why);
        if (r != null) {
            return r;
        }
        return tryRoute(second, question, materials, queries, mode, progress, why);
    }

    /** 按路线名分派到 API 或网页搜索 */
    private Result tryRoute(String route, String question, String materials, String[] queries,
                            String mode, Consumer<String> progress, String why) {
        if ("api".equals(route)) {
            return tryApi(question, materials, mode, progress, why);
        }
        return tryWeb(question, queries, mode, progress);
    }

    /**
     * 回答引擎=api：在线大模型直接回答，跳过 Wiki 搜索与本地小模型整理。
     * 复用「翻译方式 → API」的接口/协议/模型/密钥配置。未配置或失败返回 null，
     * 让 {@link #ask} 回退到本地流程。答案带来源标记，缓存键由 ask 统一处理。
     */
    private Result answerViaApi(String question, String mode, Consumer<String> progress) {
        com.tongyongfanyi.config.ModConfig cfg = manager.config();
        if (cfg == null || !com.tongyongfanyi.config.ApiModels.isReady(cfg.apiBaseUrl, cfg.apiProtocol)) {
            LOGGER.info("Wiki API 直答未配置密钥/接口，回退本地模型");
            return null;
        }
        say(progress, "正在请教在线 AI…");
        try {
            String raw = manager.chatRawWithApi(
                    WikiPrompts.apiFallbackSystem(mode, answerLang()),
                    WikiPrompts.apiFallbackUser(question, ""), 0.3, 700);
            String answer = WikiPrompts.cleanAnswer(raw);
            if (answer == null || answer.isBlank() || WikiPrompts.isDegenerate(answer)) {
                LOGGER.info("Wiki API 直答返回空/异常：{}", answer);
                return null;
            }
            String tagged = "【在线 AI · " + ("minecraft".equals(mode) ? "通用模式" : "Hypixel")
                    + "】\n" + answer
                    + "\n\n（由在线大模型直接回答，未经百科核对，请留意时效性）";
            LOGGER.info("Wiki API 直答成功（{} 字符）", tagged.length());
            return new Result(tagged, List.of(), false);
        } catch (Exception e) {
            LOGGER.info("Wiki API 直答失败：{}", e.toString());
            return null;
        }
    }

    /**
     * 路线一：问在线 API 大模型。复用「翻译方式 → API」的提供商/密钥/模型配置。
     * 未开启/未配置密钥时直接跳过（不发请求），失败返回 null 让另一条路线接手。
     */
    private Result tryApi(String question, String materials, String mode,
                          Consumer<String> progress, String why) {
        com.tongyongfanyi.config.ModConfig cfg = manager.config();
        if (cfg == null || !cfg.wikiQaApiFallback) {
            return null;
        }
        if (!com.tongyongfanyi.config.ApiModels.isReady(cfg.apiBaseUrl, cfg.apiProtocol)) {
            LOGGER.info("Wiki 智能降级开启了 API 但未配置密钥，跳过 API 路线");
            return null;
        }
        say(progress, "百科答不上来，正在请教在线 AI…");
        try {
            String raw = manager.chatRawWithApi(
                    WikiPrompts.apiFallbackSystem(mode, answerLang()),
                    WikiPrompts.apiFallbackUser(question, materials), 0.3, 700);
            String answer = WikiPrompts.cleanAnswer(raw);
            if (answer == null || answer.isBlank() || WikiPrompts.isDegenerate(answer)) {
                LOGGER.info("Wiki API 路线返回空/异常：{}", answer);
                return null;
            }
            String tagged = "【AI 补充 · " + ("minecraft".equals(mode) ? "通用模式" : "Hypixel")
                    + "】\n" + answer
                    + "\n\n（百科没答上，以上由在线大模型结合资料与自身知识生成，请留意时效性）";
            cache.put(question, new Cached(tagged, List.of(), List.of()));
            LOGGER.info("Wiki API 路线成功（{} 字符）", tagged.length());
            return new Result(tagged, List.of(), false);
        } catch (Exception e) {
            LOGGER.info("Wiki API 路线失败（{}）：{}", why, e.toString());
            return null;
        }
    }

    /**
     * 路线二：从网上搜网页（Bing），把结果摘要当资料让本地模型再答一次。
     * 不依赖 API 配置，本地模型即可跑；搜不到或答不好返回 null。
     */
    private Result tryWeb(String question, String[] queries, String mode,
                          Consumer<String> progress) {
        List<WikiFetcher.Page> pages = WikiFetcher.fetchWeb(java.util.Arrays.asList(queries), progress);
        if (pages.isEmpty()) {
            LOGGER.info("Wiki 网页路线没搜到结果");
            return null;
        }
        // 网页摘要拼成资料，交给本地模型整理
        StringBuilder webMaterials = new StringBuilder();
        List<String> titles = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        for (WikiFetcher.Page p : pages) {
            webMaterials.append("【网页】").append(p.title()).append('\n')
                    .append(p.extract()).append("\n\n");
            titles.add(p.title());
            urls.add(p.url());
        }
        say(progress, "正在整理网页搜索结果…");
        String answer;
        try {
            answer = manager.chatRaw(
                    WikiPrompts.answerSystem(mode, false, answerLang()),
                    WikiPrompts.answerUser(question, webMaterials.toString()), TEMP, answerTokens());
            answer = WikiPrompts.cleanAnswer(answer);
        } catch (Exception e) {
            LOGGER.info("Wiki 网页路线本地整理失败：{}", e.toString());
            answer = null;
        }
        // 本地整理不出来就直接列网页结果（带真实链接），不让玩家对着一串 A
        String body = (answer != null && !answer.isBlank() && !WikiPrompts.isDegenerate(answer))
                ? answer
                : "从网上找到这些资料，你可以直接查看：\n" + String.join("\n", sourceLinks(titles, urls));
        String tagged = "【网络搜索 · " + ("minecraft".equals(mode) ? "通用模式" : "Hypixel")
                + "】\n" + body
                + "\n\n（百科没答上，这条来自网络搜索，请自行核对时效性）";
        cache.put(question, new Cached(tagged, titles, urls));
        LOGGER.info("Wiki 网页路线成功（{} 字符，{} 条）", tagged.length(), pages.size());
        return new Result(tagged, titles, false, urls);
    }

    /**
     * 从整理好的各篇资料中挑出与搜索词最相关的一篇，截短到适合小模型的长度。
     * 关键词命中标题越多越优先；同分取靠前的（抓取顺序本身按相关度）。
     */
    private static String pickFocused(List<String> preparedList, String[] queries) {
        String best = null;
        int bestScore = -1;
        for (String p : preparedList) {
            if (p == null || p.isBlank()) {
                continue;
            }
            String title = "";
            if (p.startsWith("【条目】")) {
                int nl = p.indexOf('\n');
                title = (nl > 4 ? p.substring(4, nl) : p.substring(4)).toLowerCase(java.util.Locale.ROOT);
            }
            int score = 0;
            if (queries != null && !title.isEmpty()) {
                for (String q : queries) {
                    if (q == null) {
                        continue;
                    }
                    for (String w : q.toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
                        if (w.length() >= 3 && titleContainsWord(title, w)) {
                            score++;
                        }
                    }
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        if (best == null) {
            return null;
        }
        // 尽量保留这一篇的完整内容（有用的属性/列表常在尾部），只有超过上限才截
        final int max = 6000;
        if (best.length() > max) {
            String cut = best.substring(0, max);
            int nl = cut.lastIndexOf('\n');
            if (nl >= max / 2) {
                cut = cut.substring(0, nl);
            }
            best = cut + "\n（资料已截断）";
        }
        return best;
    }

    /** 标题里是否出现某个查询词（容忍简单复数：Accessory ↔ Accessories） */
    private static boolean titleContainsWord(String titleLower, String wordLower) {
        if (titleLower.contains(wordLower)) {
            return true;
        }
        if (wordLower.length() >= 5) {
            int keep = Math.max(4, wordLower.length() - 2);
            if (titleLower.contains(wordLower.substring(0, keep))) {
                return true;
            }
        }
        return false;
    }

    /** 物品问答：条目标题是不是这个物品（容忍简单复数与标题后缀，如 Stabber → Stabber 的复数） */
    private static boolean titleMatchesItem(String title, String itemName) {
        if (title == null || itemName == null) {
            return false;
        }
        String t = title.toLowerCase(java.util.Locale.ROOT).trim();
        String item = itemName.toLowerCase(java.util.Locale.ROOT).trim();
        if (t.isEmpty() || item.isEmpty()) {
            return false;
        }
        if (t.equals(item) || t.contains(item)) {
            return true;
        }
        // 逐词核对：物品名里每个实词都要能在标题里找到（Scrap ↔ Scraps 由 titleContainsWord 容忍），
        // 避免标题只匹配其中一个词（如 "Glacite Tunnels" 匹配 "Scrap" 之类）就算命中。
        String[] words = item.split("[^a-z0-9']+");
        int checked = 0;
        for (String w : words) {
            if (w.length() < 3) {
                continue;
            }
            checked++;
            if (!titleContainsWord(t, w)) {
                return false;
            }
        }
        return checked > 0;
    }

    /** 本次问答的资料总预算：按模型上下文长度放宽，尽量让整页全文参与整理 */
    private static int totalBudgetChars() {
        int ctx = com.tongyongfanyi.local.BundledRuntime.numCtx();
        if (ctx <= 0) {
            ctx = com.tongyongfanyi.local.BundledRuntime.NUM_CTX;
        }
        return Math.max(3000, Math.min(WikiPreprocessor.DEFAULT_TOTAL, ctx));
    }

    /** 单篇资料预算：占总预算大部分，尽量一篇给全 */
    private static int perPageChars(int totalBudget) {
        return Math.max(1200, Math.min(WikiPreprocessor.DEFAULT_PER_PAGE, totalBudget * 3 / 4));
    }

    /** 来源标题 → 链接：优先用抓取时记下的真实 URL，没有再按模式拼百科链接 */
    private static java.util.List<String> sourceLinks(java.util.List<String> sources,
                                                      java.util.List<String> urls) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String base = "minecraft".equals(WikiFetcher.mode())
                ? "https://minecraft.wiki/w/" : "https://hypixelskyblock.minecraft.wiki/w/";
        for (int i = 0; i < sources.size(); i++) {
            String title = sources.get(i);
            String url = (urls != null && i < urls.size() && urls.get(i) != null
                    && !urls.get(i).isBlank()) ? urls.get(i)
                    : base + title.replace(' ', '_').replace("'", "%27");
            out.add("• " + title + "  →  " + url);
        }
        return out;
    }

    /**
     * 把搜索词全部转成英文：英文 Wiki 搜中文必定零结果。
     *
     * <p>2B 模型经常无视"输出英文关键词"的要求，直接吐回"挖掘速度"这种中文。
     * 对没有英文字母的词，用词表反查（{@code 挖掘速度 → Mining Speed}）后再抠英文；
     * 反查不到就丢弃这个词，至少不让中文词污染搜索。
     */
    private static String[] toEnglishTerms(String[] terms, String originalQuestion) {
        List<String> out = new ArrayList<>();
        java.util.regex.Pattern en = java.util.regex.Pattern.compile("[A-Za-z]");
        for (String t : terms) {
            if (t == null || t.isBlank()) {
                continue;
            }
            if (en.matcher(t).find()) {
                out.add(t.trim());                       // 已经是英文
                continue;
            }
            String reversed = Glossary.reverseExact(t.trim());
            if (reversed != null && !reversed.isBlank()) {
                out.add(reversed);                        // 词表精确反查成功
                continue;
            }
            // 整句反查兜底：把原问题里的中文术语翻出来
            String whole = Glossary.reverseReplace(t);
            String[] english = fallbackTerms(whole == null || whole.equals(t) ? "" : whole);
            java.util.Collections.addAll(out, english);
        }
        if (out.isEmpty()) {
            // 最后兜底：对整句问题做一次反查再抠
            String whole = Glossary.reverseReplace(originalQuestion);
            java.util.Collections.addAll(out, fallbackTerms(whole == null ? "" : whole));
        }
        return out.toArray(new String[0]);
    }

    /** 从问题里抠英文专名：至少 3 个连续字母的单词，最多 3 个 */
    private static String[] fallbackTerms(String question) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[A-Za-z][A-Za-z'\\-]{2,}")
                .matcher(question);
        List<String> out = new ArrayList<>();
        while (m.find() && out.size() < 3) {
            String w = m.group();
            if (w.length() <= 2) {
                continue;
            }
            out.add(w);
        }
        return out.toArray(new String[0]);
    }

    private static void say(Consumer<String> listener, String msg) {
        if (listener != null) {
            try {
                listener.accept(msg);
            } catch (Throwable ignored) {
                // 状态回调失败不影响问答
            }
        }
    }
}
