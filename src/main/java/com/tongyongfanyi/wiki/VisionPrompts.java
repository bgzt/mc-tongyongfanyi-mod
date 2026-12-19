package com.tongyongfanyi.wiki;

/** 识图提示词：让视觉模型从游戏截图里读出"当前任务/NPC 名"，供 Wiki 搜索。 */
public final class VisionPrompts {

    private VisionPrompts() {
    }

    /**
     * 识图 system：读取 Hypixel SkyBlock 游戏截图里的重要文字。
     * 要求输出结构化，方便程序提取搜索词。
     */
    public static String recognizeSystem() {
        return "你在看一张 Minecraft Hypixel SkyBlock 游戏的截图。请仔细读取屏幕上的文字，"
                + "并按下面的格式输出，不要输出别的：\n"
                + "1. 当前任务/目标：（看屏幕上方的 BOSS 栏、右侧积分板、以及屏幕中央的任务提示。"
                + "把那里写的任务目标原文抄下来，如果是中文就保留中文）\n"
                + "2. 画面里的 NPC 和物品名：（列出你能看到的 NPC 名字、物品名字，原文抄录）\n"
                + "3. 其它重要文字：（其它值得注意的英文或中文提示）\n"
                + "规则：只抄屏幕上真实存在的文字，不要编造。看不清的写\"看不清\"。"
                + "每行格式必须是\"序号. 标题：内容\"。";
    }

    public static String recognizeUser() {
        return "请读取这张游戏截图，按 1/2/3 三点输出屏幕上的文字。";
    }

    /** OCR 兜底（无视觉模型时）：从游戏内文字里提取搜索词 */
    public static String ocrSystem() {
        return "下面是从 Minecraft 游戏界面读到的文字。请从中找出：\n"
                + "1. 当前任务/目标（BOSS 栏或积分板上的目标）\n"
                + "2. NPC 名字、物品名字\n"
                + "只输出找到的名字和目标，一行一个，不要解释。";
    }
}
