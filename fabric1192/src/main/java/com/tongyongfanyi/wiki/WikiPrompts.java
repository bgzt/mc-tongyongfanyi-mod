package com.tongyongfanyi.wiki;

import java.util.Locale;

/**
 * Wiki 问答的提示词与"文本工具协议"。
 *
 * <p>模型是 2B 级别的小对话模型（本地 Qwen3.5 2B 或 API 模型），
 * <b>不支持原生 function calling</b>，所以用极简文本指令代替工具调用：
 * 每个回合模型只输出一行，模组解析后执行对应动作。
 *
 * <table>
 *   <tr><td>{@code SEARCH: a | b | c}</td><td>提炼搜索词（阶段 1）</td></tr>
 *   <tr><td>{@code MORE: 关键词}</td><td>资料不够，再搜一个（阶段 2，全程最多 1 次）</td></tr>
 *   <tr><td>{@code ANSWER: ...}</td><td>最终答案</td></tr>
 * </table>
 *
 * <p>防死循环：整个流程最多 3 轮模型调用；解析失败一律走固定兜底流程。
 */
public final class WikiPrompts {

    private WikiPrompts() {
    }

    /** 阶段 1 的搜索提示词，按问答模式切换 */
    public static String searchSystem(String mode) {
        return "minecraft".equals(mode) ? searchSystemMinecraft() : searchSystem();
    }

    /** 我的世界通用模式：把问题变成搜索词（中英文都可以，中文百科和英文百科都会搜） */
    private static String searchSystemMinecraft() {
        return "你是《我的世界》(Minecraft) 的游戏助手，帮玩家解决游戏里遇到的各种问题："
                + "合成、附魔、红石、生物、坐标、指令、版本差异、故障排查等。"
                + "请把玩家问题变成 1 到 3 个搜索关键词。"
                + "\n\n规则："
                + "\n1. 用问题里的核心专名：中文名和英文名都可以，例如 信标 / Beacon、红石中继器 / Redstone Repeater、末影龙 / Ender Dragon、/gamerule。"
                + "\n2. 只输出一行，格式严格为：SEARCH: 词1 | 词2 | 词3"
                + "\n3. 不要解释。问题里已有的专名照抄；中文问题给中文词即可（会搜中文百科）。"
                + "\n4. 若是某个具体故障/报错，抽其中的核心机制名作为关键词。"
                + "\n5. 玩家若在问题里说\"用中文/英文回答\"等语言要求，那是回答的要求，不是搜索词——忽略它，只提取游戏相关内容。"
                + "\n6. 问题里若写着「物品名：X」（物品问答），第一个搜索词必须原样用 X，它才是玩家要问的东西；"
                + "描述里的地名、机器名、掉落物只能排在后面，不能替代物品名。"
                + "\n\n例子："
                + "\n问：钻石镐怎么合成？"
                + "\n答：SEARCH: 钻石镐 | Diamond Pickaxe"
                + "\n问：末影龙怎么打？"
                + "\n答：SEARCH: 末影龙 | Ender Dragon"
                + "\n问：物品名：Suspicious Scrap\nFound within the deepest depths of the Glacite Tunnels. Place in the Fossil Excavator...\n答：SEARCH: Suspicious Scrap | Glacite Tunnels | Fossil Excavator";
    }

    /** 阶段 1：把玩家的自然语言问题变成 1~3 个英文搜索词（Hypixel SkyBlock） */
    public static String searchSystem() {
        return "你是 Hypixel SkyBlock 的 Wiki 检索助手。"
                + "玩家会用中文或英文提问。请先弄清玩家想找什么，再变成 1 到 3 个用于英文 Wiki 搜索的关键词。"
                + "\n\n规则："
                + "\n1. 关键词必须是英文，优先用 Wiki 上的专名，例如 Hyperion、Tia the Fairy、Fairy Souls、Catacombs Floor VII。"
                + "\n2. 只输出一行，格式严格为：SEARCH: 词1 | 词2 | 词3"
                + "\n3. 不要中文，不要解释，不要标点以外的任何文字。"
                + "\n4. 问题里已有的英文专名优先照抄。"
                + "\n5. 玩家若说\"用中文回答\"等语言要求，那是回答要求不是搜索词——忽略，只提取英文专名。"
                + "\n6. 玩家问\"有什么…的护符/装备/物品\"（按功能、效果、属性找东西）时，"
                + "必须同时给出【效果/属性词】和【物品类别词】，不要只给一个泛词："
                + "护符=Talisman 或 Charm 或 Accessory、戒指=Ring、法杖=Staff、权杖=Wand、剑=Sword、"
                + "头盔=Helmet、胸甲=Chestplate、护腿=Leggings、靴子=Boots、药水=Potion、宠物=Pet、宝珠=Orb、"
                + "装备=Armor 或 Equipment、饰品=Accessory。"
                + "例如「有什么加夜视的护符/装备」→ Night Vision | Accessory | Charm。"
                + "\n7. 不要拿 Shield、Armor、Weapon、Item、Equipment 这类泛词单独凑数（除非玩家问的就是这类物品）；"
                + "效果词和类别词要配对出现。"
                + "\n8. 问题里若写着「物品名：X」（物品问答），第一个搜索词必须原样用 X（物品名），"
                + "它才是玩家要问的东西；物品说明里的地名、机器名、材料名（如 Glacite Tunnels、Fossil Excavator）"
                + "只能排在后面，不能替代物品名。"
                + "\n\n例子："
                + "\n问：Hyperion 是干嘛的？"
                + "\n答：SEARCH: Hyperion"
                + "\n问：怎么获得 Hyperion？"
                + "\n答：SEARCH: Hyperion | Necron's Blade | Catacombs Floor VII"
                + "\n问：找一下跟夜视有关的护符"
                + "\n答：SEARCH: Night Vision | Accessory | Charm"
                + "\n问：有什么装备能加挖掘速度？"
                + "\n答：SEARCH: Mining Speed | Armor | Equipment"
                + "\n问：物品名：Suspicious Scrap\nFound within the deepest depths of the Glacite Tunnels. Place in the Fossil Excavator...\n"
                + "答：SEARCH: Suspicious Scrap | Glacite Tunnels | Fossil Excavator";
    }

    /** 阶段 2/3 的提示词，按问答模式切换（默认中文，保留兼容） */
    public static String answerSystem(String mode, boolean moreAllowed) {
        return answerSystem(mode, moreAllowed, "简体中文");
    }

    /**
     * 阶段 2/3 的提示词，回答语言跟随设置的翻译目标语言。
     * {@code langName} 是给模型看的中文语言名（如"简体中文"/"日语"/"英语"）。
     */
    public static String answerSystem(String mode, boolean moreAllowed, String langName) {
        String lang = (langName == null || langName.isBlank()) ? "简体中文" : langName;
        return "minecraft".equals(mode) ? answerSystemMc(moreAllowed, lang) : answerSystem(moreAllowed, lang);
    }

    /** 回答语言的通用指令片段 */
    private static String langRule(String lang) {
        // 英文专名的中文互查交给翻译键（走正常翻译流程），回答本身保持原文、不在这里加注释。
        return "\n0. 必须用" + lang + "回答（这是回答语言，与玩家的提问语言无关）；"
                + "专有名词、物品名、指令、数字照抄资料原文，不要翻译或改写。";
    }

    /** 我的世界通用模式的回答提示词（资料可能来自多个百科或网页） */
    private static String answerSystemMc(boolean moreAllowed, String lang) {
        String s = "你是《我的世界》(Minecraft) 的游戏助手。请只根据【资料】回答玩家的问题，"
                + "帮玩家解决游戏里遇到的实际问题。\n\n规则："
                + "\n1. 答案只能来自资料。资料没写的就说\"资料里没提到\"，不要猜、不要编。"
                + "\n2. 物品名、方块名、数字、指令、版本号一律照抄资料，不要翻译或改动。"
                + "\n3. 先给一句结论（怎么做/怎么回事），再分点给步骤或要点，最多 5 点，每点一句。"
                + "\n4. 涉及操作步骤时按资料里的顺序写清楚；有多个版本差异时分别说明。"
                + "\n5. 资料来自多个百科/网页，说法冲突时以【资料1】为准；回答末尾加一句：信息来自公开百科资料，可能随版本更新变化。"
                + "\n6. 玩家问「有什么/有哪些…的物品、方块、工具」时，通读整份资料后逐条列出符合的项"
                + "（名称 + 作用/来源）；有用信息常在资料后半段，不要只看开头就答不上。"
                + langRule(lang);
        if (moreAllowed) {
            s += "\n\n如果资料完全答不上，只输出一行：MORE: 一个关键词"
                    + "\n否则输出：ANSWER: 你的回答"
                    + "\n注意：MORE 只能用一次，必须是资料里确实找不到答案时才用。";
        } else {
            s += "\n\n现在必须用 ANSWER: 给出最终回答，即使资料不全也根据已有资料回答或说明不知道。";
        }
        return s;
    }

    /** 阶段 2/3：读资料后按目标语言回答，或请求补查（Hypixel SkyBlock） */
    private static String answerSystem(boolean moreAllowed, String lang) {
        String s = "你是 Hypixel SkyBlock 的游戏百科助手。请只根据【Wiki 资料】回答玩家的问题。"
                + "\n\n规则："
                + "\n1. 答案只能来自资料。资料没写的，就说资料里没提到，不要猜、不要编。"
                + "\n2. 物品名、地名、数字、坐标、版本号一律照抄资料，不要翻译、不要改动、不要自己重算。"
                + "\n3. 先说一句结论，再分点补充，最多 5 点，每点一句话。直接回答，不要说根据资料这类套话。"
                + "\n4. 多篇资料可以互相补充；如果它们说法冲突，以【资料1】为准，不要自己调和。"
                + "\n5. 回答末尾加上一句：信息来自 Wiki，可能随版本更新变化。"
                + "\n6. 若玩家问的是某个 NPC/地点「在哪、坐标」，且资料里明确写了 XYZ 数字坐标，"
                + "就在回答里用「坐标：X, Y, Z」单独写出（数字照抄资料，不要编）；资料没写坐标就说资料里没提。"
                + "\n7. 玩家问「有什么/有哪些…的护符、装备、物品」（按功能、效果找东西）时，"
                + "要从【Wiki 资料】的全文里逐条筛出所有符合的条目，写清「物品名 + 效果/来源/数值」；"
                + "有用的信息经常在条目的后半段或列表小节，必须把整份资料看完再答，不要只看了开头就说资料里没提。"
                + "\n8. 资料可能包含多个条目，只挑和玩家问题（效果 + 物品类别）相符的内容回答，无关条目不要提。"
                + langRule(lang);
        if (moreAllowed) {
            s += "\n\n如果资料完全答不上这个问题，只输出一行：MORE: 一个英文关键词"
                    + "\n否则输出：ANSWER: 你的回答"
                    + "\n注意：MORE 只能用一次，且必须是资料里确实找不到答案时才用。";
        } else {
            s += "\n\n现在必须用 ANSWER: 给出最终回答，即使资料不全也要根据已有资料回答或说明不知道。";
        }
        return s;
    }

    /**
     * 智能降级的 system 提示词：允许大模型用自己的知识回答，因为本地已经答不上来了。
     * 资料有就用、没有就靠自身知识，但要说明不确定性。
     */
    public static String apiFallbackSystem(String mode) {
        return apiFallbackSystem(mode, "简体中文");
    }

    /** 智能降级 system，回答语言跟随目标语言 */
    public static String apiFallbackSystem(String mode, String langName) {
        String lang = (langName == null || langName.isBlank()) ? "简体中文" : langName;
        String domain = "minecraft".equals(mode)
                ? "《我的世界》(Minecraft)（合成、附魔、红石、生物、指令、版本差异、故障排查等）"
                : "Hypixel SkyBlock";
        return "你是" + domain + "的资深顾问。玩家在游戏中遇到问题，本地小模型没能给出可靠答案，"
                + "所以来请教你。你可以结合提供的资料，也可以用自己的知识来回答。\n\n规则："
                + "\n1. 用" + lang + "回答，先给结论再给步骤/要点，最多 6 点，每点简洁。"
                + "\n2. 物品名、指令、数字、版本号尽量准确；不确定的地方明确说『可能随版本不同』。"
                + "\n3. 如果资料里有相关内容，优先采用并与你自己的知识互相印证。"
                + "\n4. 资料没有但你知道的，可以补充，但要标注这是你自己的知识。"
                + "\n5. 直接输出答案正文，不要加 ANSWER: 前缀。";
    }

    /** 智能降级的 user 消息：可能有资料、也可能为空 */
    public static String apiFallbackUser(String question, String materials) {
        StringBuilder sb = new StringBuilder();
        if (materials != null && !materials.isBlank()) {
            sb.append("【已查到的资料（可能不完整）】\n").append(materials).append("\n\n");
        } else {
            sb.append("【没有查到可用的百科资料，请根据你的知识回答】\n\n");
        }
        sb.append("【玩家问题】\n").append(question).append("\n\n【请回答】");
        return sb.toString();
    }

    /**
     * 本地模型是否在说"资料里没提到/不知道"——这类答不上来的回答是智能降级的触发信号。
     * 只在短答案里判断，避免误伤"资料没写但根据经验…"这种其实有用的回答。
     */
    public static boolean saysNoInfo(String answer) {
        if (answer == null) {
            return true;
        }
        String t = answer.trim();
        if (t.length() > 120) {
            return false; // 长回答即使提了一句"没提到"也算有内容
        }
        String low = t.toLowerCase(Locale.ROOT);
        String[] phrases = {"资料里没提到", "资料中没有", "资料没写", "没有找到相关", "没有找到关于",
                "没找到相关", "不知道", "无法回答", "没有相关信息", "not mentioned", "no information",
                "i don't know", "i don't have", "can't answer", "cannot answer"};
        for (String p : phrases) {
            if (low.contains(p)) {
                return true;
            }
        }
        return false;
    }

    /** 把玩家问题和整理好的资料拼成阶段 2 的 user 消息 */
    public static String answerUser(String question, String materials) {
        return "【Wiki 资料】\n" + (materials == null || materials.isBlank() ? "（没有找到任何资料）" : materials)
                + "\n\n【玩家问题】\n" + question
                + "\n\n【你的回答】";
    }

    /** MORE 之后的追加提问：把补查到的资料接在后面，强制给最终答案 */
    public static String moreFollowup(String extraMaterial) {
        return "补充的 Wiki 资料：\n" + extraMaterial
                + "\n\n请现在用 ANSWER: 给出最终回答（结合前面的资料）。";
    }

    /** 阶段 1 的 user 消息 */
    public static String searchUser(String question) {
        return "玩家问题：" + question + "\n请只输出一行 SEARCH: 搜索词（这是检索指令，不是回答玩家的问题）。";
    }

    /**
     * 从问题里取「物品名：X」标记（物品问答快捷键拼进去的首行物品名）。
     * 没有这个标记返回 null。有标记时检索链路会强制把 X 放在首搜索词，
     * 不依赖 0.8B 模型自己保留物品名。
     */
    public static String extractItemName(String question) {
        if (question == null || question.isEmpty()) {
            return null;
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?m)^[ \\t]*物品名[ \\t]*[:：][ \\t]*(.+?)[ \\t]*$")
                .matcher(question);
        if (!m.find()) {
            return null;
        }
        String name = m.group(1).trim();
        return name.isEmpty() ? null : name;
    }

    /** 从模型输出里提取 SEARCH 关键词列表；解析失败返回 null */
    public static String[] parseSearch(String raw) {
        String[] words = extractAfter(raw, "SEARCH");
        if (words == null) {
            return null;
        }
        return words;
    }

    /** 提取 MORE 的单个关键词；没有则返回 null */
    public static String parseMore(String raw) {
        String[] words = extractAfter(raw, "MORE");
        if (words == null || words.length == 0) {
            return null;
        }
        return words[0];
    }

    /** 是否是最终答案（ANSWER: 或干脆没有工具指令时的兜底） */
    public static boolean isAnswer(String raw) {
        if (raw == null) {
            return false;
        }
        String t = raw.trim();
        if (t.isEmpty()) {
            return false;
        }
        String up = t.toUpperCase(Locale.ROOT);
        return up.startsWith("ANSWER:") || up.startsWith("答案:")
                || (!up.startsWith("SEARCH:") && !up.startsWith("MORE:"));
    }

    /** 去掉 ANSWER: 前缀，拿到纯答案正文 */
    public static String cleanAnswer(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim();
        String up = t.toUpperCase(Locale.ROOT);
        if (up.startsWith("ANSWER:")) {
            return t.substring("ANSWER:".length()).trim();
        }
        if (up.startsWith("答案:")) {
            return t.substring("答案:".length()).trim();
        }
        return t;
    }

    /**
     * 小模型（0.8B Q4）在长资料下会退化成复读：满屏 "A:A:AA:AAAA…" 或同一字符/短串刷屏。
     * 检测到这种输出就当作失败，走兜底，绝不能把 "AAAA…" 显示给玩家。
     */
    public static boolean isDegenerate(String answer) {
        if (answer == null) {
            return true;
        }
        String raw = answer.trim();
        // 小模型偶尔把整段 user 提示词原样吐回来（"【Wiki 资料】\n…【玩家问题】…【你的回答】"），
        // 典型特征是直接以资料块标记开头，或带着提示词里的"请只根据…回答"指令。
        // 这种"退化"不是单字符刷屏，老规则抓不到，必须单独拦，否则会把资料里
        // 的"（资料已截断）"等标记原样显示给玩家。
        if (raw.startsWith("【Wiki 资料】") || raw.startsWith("【资料】")
                || raw.startsWith("【已查到的资料") || raw.startsWith("【没有查到")
                || (raw.contains("【玩家问题】") && raw.contains("【你的回答】"))
                || raw.contains("请只根据【") || raw.contains("请只根据【Wiki")) {
            return true;
        }
        // 空壳答案：模型只吐了提示词要求加的免责声明，正文一个字没写。
        // 实测（tyfy-qwen35v:4b 关思考重试）：答案仅"信息来自 Wiki，可能随版本更新变化。"
        // 20 字符过了长度门槛又不是刷屏，会被当正常答案返回，玩家看到等于没答。
        String stripped = raw.replaceAll(
                "信息来自\\s*(?:公开的?)?(?:百科|Wiki|wiki|维基)\\s*(?:资料)?\\s*[，,]?\\s*可能随版本更新变化\\s*[。.]?",
                "").trim();
        if (stripped.isEmpty() || stripped.length() <= 4) {
            return true;
        }
        String t = answer.replaceAll("[\\s:：,，.。|/\\\\\\-_]+", "");
        if (t.length() < 12) {
            return false; // 太短不算退化，可能就是个短答案
        }
        // 去掉标点后只剩 1~2 种字符，且大量重复 → 退化
        java.util.Set<Character> kinds = new java.util.HashSet<>();
        for (int i = 0; i < t.length(); i++) {
            kinds.add(t.charAt(i));
            if (kinds.size() > 2) {
                return false;
            }
        }
        return true;
    }

    /**
     * 从输出里找出 "TOKEN: a | b" 这一行并返回分词结果。
     * 容忍大小写、行号、前后空行、以及模型偶尔加的引号。
     */
    private static String[] extractAfter(String raw, String token) {
        if (raw == null) {
            return null;
        }
        for (String line : raw.split("\\R")) {
            String t = line.trim();
            if (t.length() <= token.length() + 1) {
                continue;
            }
            String head = t.substring(0, token.length());
            if (!head.equalsIgnoreCase(token)) {
                continue;
            }
            String rest = t.substring(token.length()).trim();
            if (rest.isEmpty() || rest.charAt(0) != ':') {
                continue;
            }
            String[] parts = rest.substring(1).split("\\|");
            java.util.List<String> out = new java.util.ArrayList<>();
            for (String p : parts) {
                String w = p.trim().replaceAll("^[\"'\\[\\]]+", "").replaceAll("[\"'\\[\\]]+$", "");
                if (!w.isEmpty()) {
                    out.add(w);
                    if (out.size() >= 3) {
                        break;
                    }
                }
            }
            return out.isEmpty() ? null : out.toArray(new String[0]);
        }
        return null;
    }
}
