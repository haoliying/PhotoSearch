# v3.14.0 更新说明 · 修复单字搜索搜不到

> 发布日期：2026-12-27 · versionCode 28 · 同一签名，可直接覆盖安装，无需重新分析照片。

## 一、问题现象

- 搜「牙齿」能搜到照片，搜「牙」却 0 结果。
- 类似情况很多：「书 / 伞 / 杯 / 桥 / 鱼 / 鸟」等只输入一个汉字的查询都搜不到；但「猫 / 狗 / 花 / 山 / 海 / 车」这类收进概念词表的单字能搜到，体验不一致。

## 二、根因

v3.5.0 为修复「2 字子串模糊」造成的误召，给全文通道加了硬约束：中文词元长度 >= 2、英文词元长度 >= 3。这条约束同时作用于：

1. `ConceptRegistry.tokenizeQuery()`：单字查询「牙」直接产出空词表；
2. `ConceptRegistry.SearchIndex.score()`：长度 < 2 的词元直接打 0 分；
3. `ConceptRegistry.buildSearchIndex()`：长度 < 2 的索引条目不写入；
4. `SearchEngine.strictMatch()`：单字排除词只允许整词相等；
5. `SearchIntentLlm.cleanTerm()` 与 `toSearchIntent()`：大模型解析出的单字词元同样被丢弃。

于是 `IntentParser.parse("牙")` 产出空条件，`SearchEngine.search()` 首行 `intent.conditions.isEmpty() && !intent.hasFilters` 直接返回空列表。而「猫 / 狗 / 花」等之所以能搜到，是因为它们命中了 `ConceptRegistry.SURFACES` 的概念通道，绕开了全文通道。

## 三、修复方案

### 1. 在内容层识别「独立中文单字」

新增 `ConceptRegistry.singleCjkTerm(text)`：仅当整段内容（按标点切分、去停用词、去时间/地点残留语法字后）**恰好剩一个 CJK 汉字**时返回该字；含多字词、多个不同单字或英文时不走此通道。

`IntentParser.parse()` 在时间 / 地点剥离之后调用它，构造单个 `COMPOSITE` 条件（概念词表内的单字仍走原概念通道，行为逐位不变）。因此：

- 「牙」「找牙」「有牙的照片」「2023年 牙」均正确识别为单字「牙」；
- 「牙齿」「一杯咖啡」仍按 2~4 gram 切词，绝不拆出单字。

### 2. 同步放行索引与匹配链路

| 位置 | 改动 |
| --- | --- |
| `ConceptRegistry.SearchIndex.score()` | 放行 CJK 单字查询（英文 1~2 字母仍拒绝） |
| `ConceptRegistry.buildSearchIndex()` | 放行 CJK 单字索引条目 |
| `SearchEngine.strictMatch()` | 排除条件放行 CJK 单字包含（「不要牙」能否决「牙齿」） |
| `IntentParser.getDescription()` | 结果栏摘要显示「关键词 牙」 |
| `SearchIntentLlm.cleanTerm()` / `toSearchIntent()` | 保留模型输出中的单字实词，停用词「的」仍过滤 |

### 3. 精确率与时间/地点保护

- `TimeQueryParser.cut()` 补齐 `$` 前瞻，使「2023年」整段被时间短语消费后不残留「年」；
- `SINGLE_CJK_STOP` 排除「年 / 月 / 日 / 号 / 时 / 分 / 秒 / 在 / 于 / 拍 / 带 / 到 / 从」等残留语法字与既有停用词；
- 长查询仍只生成 2~4 gram，不产生单字 n-gram：搜「牙」能命中「牙齿 / 牙膏」，搜「牙齿」不会误召回「牙膏」；
- 时间 / 地点硬过滤与准确度门槛（50~95%）照常生效，单字查询在严格 / 极严格档仍可召回高置信标签。

## 四、验证

- 新增 `tools/V325Eval.kt` **32/32**：切词边界、全文索引打分、单字召回与精确率、严格档、时间联动、排除条件、大模型意图解析、25000 张单字查询性能（272ms）。
- **全部 21 套离线评测通过**：历史 20 套中仅 `PerfEval` 的「车」等价探针与 `V324Eval` 的 A10 断言按 v3.14.0 有意语义更新，其余逐位无回归；`RecallEval`、`ExifSearchEval`、`V323Eval 21/21`、`V322Eval 39/39`、`V321Eval 40/40` 全绿。
- 覆盖安装即可，不改写已保存的分析结果，无需重新分析照片。
