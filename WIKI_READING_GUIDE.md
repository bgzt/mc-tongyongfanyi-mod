# SkyBlock Wiki 小模型阅读指南

> 用途：让 2B 级别的小对话模型（如本地 Qwen3.5 2B）能稳定读懂 Wiki 资料并回答玩家问题。
> 数据源：`hypixelskyblock.minecraft.wiki`（原官方 Wiki 于 2026 年 7 月关停，Fandom 停更，这是目前唯一活跃且 API 可直连的社区 Wiki）。
> 状态：**设计稿**，尚未写入代码。

---

## 核心思路：模组整理，模型回答

这是整份指南的地基，先分清谁干什么：

- **模组做体力活**：抓正文 → 删空节 → 去图标乱码 → 按问题挑相关小节 → 加中文小标题 → 限长。
  **只移动、删除、贴标签，绝不改写 Wiki 的句子和数值。**
- **模型做脑力活**：读懂整理好的英文资料 → 用中文回答玩家。

如果把原始 Wiki 正文原样塞给 2B 模型，它会被空标题、图标乱码和几千字冷知识淹没，答非所问。整理这一步比换更大的模型更划算。

---

## 一、Wiki 正文真实长什么样

以下是从 API 实测抓取的三类页面（`prop=extracts&explaintext=1` 返回的纯文本），代表三种最常见的页面形态。

### 1. 物品页（Hyperion）

```
The Hyperion is a LEGENDARY Sword. It is unlocked upon completion of The Catacombs - Floor VII.
The Hyperion is one of the four  Necron's Blade variants, alongside the  Valkyrie,  Astraea, and  Scylla, focusing on [U+E003] Intelligence and Mage builds.


== Obtaining ==


=== Crafting ===


== Usage ==


=== Crafting ===
The Hyperion can be crafted into another  Necron's Blade variant using the corresponding recipe, keeping all enchantments and upgrades. Items used in the crafting recipe are consumed.

It can have Necron's Blade Scrolls applied to it, granting their effects on right click.


== Essence Crafting ==


== Tips ==
The Heroic reforge pairs well with the Hyperion, as does Fabled or Withered for Left-Click Mage depending on the player's stats.


== Trivia ==
The Hyperion references the Greek Titan Hyperion, the Titan of light and observation in Greek mythology...


== History ==


== Navigation ==
```

### 2. NPC 页（Grandma）——极短

```
Grandma is an NPC located in the [U+E020] West Village. She talks about the prices of  Booster Cookies from years ago.


== Dialogue ==


== History ==


== Navigation ==
```

**结论**：NPC 页往往只有导语一句有用，后面全是空节。给这类页面喂空标题纯属浪费。

### 3. 机制/收集品页（Fairy Souls）——超长

```
Fairy Souls are collectibles scattered around the SkyBlock world. Collecting them grants SkyBlock XP and Storage Backpack slots once exchanged at  Tia the Fairy.


== Mechanics ==
Fairy Souls take the form of rainbow-coloured orbs scattered and hidden throughout parts of the SkyBlock world...
There are currently 295 Fairy Souls in total...


== Game Messages ==


== List of Fairy Souls ==
All Fairy Soul locations, except those obtained through fishing and The Garden, can be seen below...


=== Tips ===
It is recommended to use a mod that highlights Fairy Souls...


=== Miscellaneous Souls ===
There are several Fairy Souls that cannot be obtained through normal means.


==== Fishing ====
Five Fairy Souls are obtained from Fishing. The 2nd, 9th, and 24th treasure catches...


== Trivia ==
According to  Tia the Fairy, Fairy Souls are souls of her dead sisters...
Prior to version 0.7.11, players were only able to legitimately obtain 194 Fairy Souls...
As of version 0.27, there are 289 Fairy Souls in the game...


== History ==


== References ==
```

**结论**：正文 3000+ 字，关键答案（"是什么"、"有几个"）在导语和 Mechanics 第一段，却淹没在 Trivia 的版本考古里。2B 模型读到后面就会丢失前面的重点。

---

## 二、原始正文对小模型的六个障碍

| # | 问题 | 实例 | 后果 |
|---|------|------|------|
| 1 | **空小节** | `== History ==`、`== Navigation ==`、`== Crafting ==` 后面没内容 | 浪费上下文；模型以为这里有信息，开始编 |
| 2 | **私有区图标字符** | `U+E003`（智力图标）、`U+E020`（地图）、`U+E067`（地点） | 模型把乱码当内容，翻译出奇怪的词 |
| 3 | **连续空行** | 满屏 `\n\n\n` | 吃掉大量 token，稀释重点 |
| 4 | **重复标题** | Hyperion 里有两处 `=== Crafting ===` | 模型分不清哪个是哪个 |
| 5 | **冷知识/版本考古** | Trivia 里的 `Prior to version 0.7.11...` | 数字多且乱，模型容易改坏版本号、算错总数 |
| 6 | **正文过长** | Fairy Souls 3000+ 字 | 超过 2B 的有效注意力，前面的导语被"冲掉" |

---

## 三、预处理规则（模组实现，按顺序执行）

### R1 · 去掉图标乱码

正则：`[\uE000-\uE0FF]+` → 删除。

位置图标 `U+E067` 删掉后句子依然通顺（`located in the West Village`），不需要替换成占位符。属性图标（`U+E003 Intelligence`）删掉后变成 ` Intelligence`，语义完整。

### R2 · 合并空行

正则：`\n{3,}` → `\n\n`。

### R3 · 砍掉空小节（重复执行到稳定）

匹配"一个标题后面紧跟另一个标题或结尾"的片段，整段删除：

```
^(={2,})\s*[^=\n]+\s*\1\s*(?=(={2,})|$)
```

这一步能干掉 Grandma 页的 `Dialogue / History / Navigation`，以及 Hyperion 页的 `Obtaining / Crafting / Essence Crafting / History / Navigation`。一个空标题都不留。

### R4 · 同层同名标题去重

若同一层级出现两个相同标题（如两处 `=== Crafting ===`），保留**有正文的那个**，删掉空的（R3 通常已处理），仍有重复则保留第一个。

### R5 · 把小节标题换成中文标签

建立映射表（键为小写去空格），命中就替换成 `【中文标签】`，未命中保留英文原名：

```
Obtaining        → 【获得方式】
Crafting         → 【合成】
Usage            → 【用途】
Mechanics        → 【机制】
Location         → 【位置】
Drops            → 【掉落】
Tips             → 【提示】
Statistics       → 【属性数值】
Requirements     → 【需求条件】
Game Messages    → 【游戏消息】
List of ...      → 【列表】
Miscellaneous    → 【其他来源】
Trivia           → 【冷知识】
History          → 【历史】
Navigation       → 【导航】
References       → 【参考资料】
Dialogue         → 【对话】
```

中文标签的作用是给 2B 一个明确的"分类信号"，比英文 `== Usage ==` 更容易被识别为结构而非正文。

### R6 · 按问题类型挑小节（最关键）

**不要把所有小节都喂给模型。** 根据玩家问题，只保留相关小节，其余连同导语一起作为候选池再拼装：

| 玩家问题类型 | 保留内容 |
|---|---|
| "这是什么" / "有什么用" | 导语 + 【用途】+【机制】 |
| "怎么获得" / "哪里掉" | 导语 + 【获得方式】+【合成】+【掉落】+【需求条件】 |
| "在哪" / "怎么找" | 导语 + 【位置】+【提示】 |
| "任务怎么做" | 导语 + 【机制】+ 具体任务小节 |
| "多少级 / 什么属性" | 导语 + 【属性数值】+【机制】 |
| "历史 / 以前怎样" | 【历史】+【冷知识】（此时才保留这两节） |

反例：玩家问"Hyperion 是干嘛的"，却把 `Trivia`、`Navigation` 一起塞进去——模型大概率会从 Trivia 的希腊神话扯起，而不是回答武器用途。

### R7 · 默认丢弃的噪音节

【冷知识】【历史】【导航】【参考资料】【游戏消息】默认**全部丢弃**，仅当问题明确问历史/冷知识时才放行【历史】【冷知识】。

理由：这些节数字最密集、和实操最无关，是 2B 改数字、答非所问的主要来源。

### R8 · 限长与截取

整理后的正文上限 **2200 字符**（2B 的舒适区）。超出时：
1. 导语**永远保留**（它包含"一句话定义"，是最有价值的答案）；
2. 保留的小节按上表顺序取，直到接近上限就停；
3. 截断处补一行 `（资料已截断）`，让模型知道后面还有内容、不要假装读完。

### R9 · 数字原样保护

在提示词里明确要求数字、坐标、版本号、物品名**照抄**。模组不做任何数字改写。若一小节里数字密集（如 Fairy Souls 的 `#1, #2, #4...`），保留原文，让模型直接抄，而不是"理解后重算"。

---

## 四、整理后的标准格式

模组装好后的正文，长这样（Hyperion，玩家问"这是干嘛的"）：

```
【条目】Hyperion

【简介】
The Hyperion is a LEGENDARY Sword. It is unlocked upon completion of The Catacombs - Floor VII.
The Hyperion is one of the four Necron's Blade variants, alongside the Valkyrie, Astraea, and Scylla, focusing on Intelligence and Mage builds.

【用途】
The Hyperion can be crafted into another Necron's Blade variant using the corresponding recipe, keeping all enchantments and upgrades. Items used in the crafting recipe are consumed.
It can have Necron's Blade Scrolls applied to it, granting their effects on right click.

【提示】
The Heroic reforge pairs well with the Hyperion, as does Fabled or Withered for Left-Click Mage depending on the player's stats.
```

对比原文：删掉了 5 个空节、图标乱码、冷知识和导航；原来 1400 字压到约 600 字，全是答案相关内容。**模组没改一个句子的含义，只是把噪音拿走了。**

---

## 五、给模型的系统提示词（可直接复制）

针对 2B 的特点：短句、编号、命令式、不给开放式发挥空间。

```
你在帮一个 Hypixel SkyBlock 玩家。请只根据【Wiki 资料】回答他的问题，用简体中文。

规则：
1. 答案只能来自资料。资料没写的，就说"资料里没提到"，不要猜。
2. 物品名、地名、数字、坐标、版本号一律照抄资料，不要翻译、不要改动。
3. 先说一句结论，再分点补充，最多 5 点。每点一句话。
4. 直接回答，不要说"根据资料""Wiki 提到"这类套话。
5. 不要编造步骤、数值或资料里没有的因果关系。

【Wiki 资料】
{整理后的正文}

【玩家问题】
{玩家原话}

【你的回答】
```

**为什么这样写**：
- 规则 1、5 是防幻觉——2B 最大的问题是"不知道也硬编"。
- 规则 2 是防改数字——之前 JEI 那条消息里 `2026.12.10.1` 被改成 `2026.12.4.1`，就是模型自作主张改数字。
- 规则 3、4 是压缩输出长度——避免 2B 越说越长、越说越跑偏。
- 资料里的中文标签（【简介】【用途】）已经帮模型分好类，它不需要自己找重点。

---

## 六、按问题类型的回答骨架

给模型一个填空式骨架，比让它自由组织更稳：

| 问题类型 | 回答骨架 |
|---|---|
| 是什么 | `它叫 X，是 [类型/定位]。主要作用是 [功能]。[若有条件] 需要 [条件] 才能拿到。` |
| 怎么获得 | `获得方式：\n1. [方式一]\n2. [方式二]` |
| 在哪里 | `位置：[地名]。[坐标若有则照抄]。` |
| 任务怎么做 | `步骤：\n1. [第一步]\n2. [第二步]`，数字与要求照抄 |
| 有什么用 | `用途：\n1. [用途一]\n2. [用途二]` |
| 资料不足 | `资料里没提到这一点。` |

---

## 七、防翻车清单（实测踩过的坑）

1. **专有名词别翻**：`BungeeCord`、`Hyperion`、`Tia the Fairy`、`Necron's Blade` 照抄原文。我们之前把 BungeeCord 翻成"弹力绳"就是反面教材。
2. **数字别动**：版本号、坐标、数量、第 N 次触发，全部照抄，不要让模型"理解后重算"。
3. **空资料要给提示**：如果 Wiki 搜索没结果，别把空字符串喂给模型，直接回复"没找到相关 Wiki 条目"。
4. **别把问题当资料**：问题本身是中文，资料是英文；提示词里要界线分明（用【】分隔），否则 2B 会把问题里的词当成资料内容。
5. **导语优先**：任何问题都把导语放在资料最前面——一句话定义是回答质量的最大保障。
6. **一次只答一个问题**：追问时重新走"提炼搜索词 → 抓 Wiki → 阅读回答"全流程，不要把上一轮全文塞进上下文（2B 装不下）。

---

## 八、完整走一遍示例

**玩家问题**：`Hyperion 是干嘛的？`

**第 1 步 · 模型提炼搜索词** → `Hyperion`

**第 2 步 · 模组抓 Wiki** → 拿到上面的原始 extract

**第 3 步 · 模组预处理** → 得到第四节的标准格式（600 字）

**第 4 步 · 拼提示词** → 系统提示词 + 标准格式 + 玩家问题

**第 5 步 · 模型输出（期望）**：

```
Hyperion 是一把传说级剑，通关 The Catacombs - Floor VII 后解锁，是 Necron's Blade 的四种变体之一，侧重智力和法师流派。

1. 可以用对应配方把 Hyperion 合成成其他 Necron's Blade 变体，附魔和升级会保留，合成用的材料会被消耗。
2. 可以给它们打上 Necron's Blade Scrolls，右键触发卷轴效果。
3. 重铸推荐 Heroic；走左键法师流派时，Fabled 或 Withered 也不错。
```

**注意**：回答里没有 Trivia 的希腊神话、没有历史版本、没有导航，全是指向"干嘛的"——这正是 R6/R7 挑小节的效果。

---

## 九、实现落点（后续写代码时）

| 文档章节 | 对应代码 |
|---|---|
| 第三、四节（预处理 + 标准格式） | 新建 `WikiPreprocessor.java`（纯字符串处理，无网络） |
| 第五节（系统提示词） | 常量放进 `WikiQaPrompts.java` 或 existing prompt 工具类 |
| 第六节（回答骨架） | 作为提示词的一部分，按问题类型拼接 |
| 第 2 步（抓 Wiki） | `WikiFetcher`，走 MediaWiki API，带重试与限长 |

预处理部分建议**单独写单元测试**，用本文三份样本做输入，验证空节、图标、限长都处理正确——这部分不依赖模型，最容易验证。

---

## 十、多篇 Wiki 聚合：单篇答不上来怎么办

这是必须解决的现实问题。实测发现两类情况一篇 Wiki 根本不够：

- **问题跨条目**："Hyperion 怎么获得" 的答案分散在 Hyperion（武器页）、The Catacombs - Floor VII（副本页）、Necron's Blade（系列页）三处。
- **条目里没有答案**：Grandma 页只有一句"NPC，在 West Village，讲 Booster Cookie 的过时价格"。问"Grandma 的饼干任务怎么做"时，正文里根本没有。

### 解决策略：多关键词 → 多条目 → 一份合并资料

1. **模型一次给出多个搜索词**（1~3 个），而不是只给一个：
   ```
   SEARCH: Hyperion | The Catacombs Floor VII | Necron's Blade
   ```
2. **每个词取 Top 2 条目**，合并去重（同一标题只抓一次），最多 6 篇。
3. **标题降权过滤**：含 `Update / Version History / Changelog` 的条目排到末尾——实测 "how to get Hyperion" 的 Top 结果全是更新日志。
4. **每篇独立预处理**（走第三节 R1~R9），单篇上限 1200 字符，**合并总上限 4000 字符**（2B 的 `num_ctx` 全局只有 1536，不能喂太多）。
5. **喂给模型时每篇带来源标签**：
   ```
   【资料1：Hyperion】
   ...整理后的正文...

   【资料2：The Catacombs - Floor VII】
   ...整理后的正文...
   ```
   来源标签让模型知道"这是两篇不同资料，可以互相补充"，也方便回答里区分。

### 给模型用的"工具"（文本协议，不依赖原生 function calling）

2B 模型不支持原生 function calling，用**极简文本指令**代替。模型在每个回合只输出一行：

| 指令 | 含义 | 模组动作 |
|---|---|---|
| `SEARCH: 词1 \| 词2 \| 词3` | 提炼搜索词（阶段 1） | 搜多个词、抓多篇、整理，进入阶段 2 |
| `MORE: 关键词` | 资料不够，再搜一次（阶段 2 可选） | 追加搜一个词，拼进资料，**全程最多 1 次** |
| `ANSWER: <答案>` | 最终回答 | 显示结果，结束 |

**防死循环**：工具调用总轮数上限 3（SEARCH 1 次 + MORE 1 次 + ANSWER 1 次），超限强制用已有资料让模型出答案。

**兜底**：模型不听话、输出解析不出来时，模组退回固定流程——用玩家问题里的英文专名搜 Top 1、取正文、直接让模型回答。保证"最差也能答"。

**为什么 MORE 只给 1 次**：2B 容易陷入"再搜一次"的循环，次数多了既慢又烧 token；1 次足够补上"第一篇没写全"的常见情况。

---

## 十一、其他必须考虑的因素（逐条已给解法）

| # | 风险 | 解法 |
|---|---|---|
| 1 | 中文问题喂给英文 Wiki 搜不到 | 提示词强制搜索词用**英文专名**；模型给中文词时，模组用问题里的英文片段兜底 |
| 2 | 搜索无结果 / 全是更新日志 | Top 结果为空 → 提示模型"换个更简单的英文专名"；标题含 Update/Changelog 降权 |
| 3 | Wiki 内容可能过时 | 回答骨架末尾固定一句"信息来自 Wiki，可能随版本更新变化"（可关） |
| 4 | 多篇资料互相矛盾 | 提示词规定"以最先出现的资料为准，不要自己调和矛盾" |
| 5 | 模型编造 Wiki 里没有的内容 | 规则 1/5 硬约束 + 资料不足时直接答"资料里没提到" |
| 6 | 网络失败（国内 TLS 老问题） | 重试 3 次 + 备用域名兜底；全失败给明确提示，不把空资料喂给模型 |
| 7 | 重复提问 / 网络重复请求 | 按"问题原文"缓存答案；问答进行中禁用提问按钮 |
| 8 | 追问时上下文塞太多导致跑偏 | 只保留上一轮的"问题 + 答案前两句"，不保留 Wiki 全文 |
| 9 | 回答过长刷屏 | 骨架限定最多 5 点，超出截断 |
| 10 | 翻译专用模型效果差 | 只提醒不禁用（前面已定），提醒可关且本次会话不再弹 |
| 11 | 只在提问时联网 | 快捷键打开界面不联网；按回车提问才发请求；关闭界面不取消已发请求（避免半途） |
| 12 | 26.2 / 26.3 API 差异 | GUI 用现有 Screen 体系；鼠标事件用 `MouseButtonEvent`（本轮点击气泡已验证可用） |

---

## 十二、待确认

- 2200 字符上限是否合适（2B 实测后可调整）。
- 问题分类由模型判断还是用关键词规则初判（建议：模型提炼搜索词时顺带输出一个类型，规则做兜底）。
- 中文标签映射表是否要覆盖更多小节（可在实测中逐步扩充）。
