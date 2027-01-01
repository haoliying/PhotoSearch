# PhotoSearch v3.17.0 更新说明

> 搜索结果目标定位框 · 按需框出月亮等搜索目标 · versionCode 31 · 2027-01-01

## 一、背景

用户希望「搜索到照片后，用框标出搜索结果的位置，比如搜索出月亮，就把搜索到的月亮在图上框出来」。

现有分析链路中 ML Kit ObjectDetector 已保存 `DetectedObject.boundingBox`，但其可检测类别表不含月亮、太阳、星星等目标；而全库逐张调用 VLM 定位会对 25,000+ 张照片造成不可接受的时间与费用开销。因此采用**按需定位 + 本地框兜底**的分层设计。

## 二、实现

- **新增 `search/GroundingBox.kt`**：`GroundingBox`（0..1 归一化坐标，区分 `VLM` / `LOCAL` 来源）、`GroundingParser`（容错 JSON、`<think>` 与代码块剥离、尾逗号、0..1000 与 0..1 量纲、角点/xywh、无效框过滤、最多 5 个框）、`GroundingMatcher`（本地对象框中英文与单字匹配、坐标归一化、VLM/本地框 IoU 去重、Fit / Crop 显示坐标映射）。
- **`ml/VisionLanguageAnalyzer.kt`**：新增 `groundObjects(uri, query)` 与 `GROUNDING_PROMPT`，复用现有端点、鉴权、超时与 HTTP 400 适配逻辑；输出 `{"boxes":[{"label":"月亮","box":[x1,y1,x2,y2],"confidence":0.9}]}`（0..1000 归一化）。仅打开单张详情时调用一次，不参与批量分析。
- **`data/AppConfig.kt`**：新增 `KEY_LLM_GROUNDING` 与 `isLlmGroundingEnabled()` / `setLlmGroundingEnabled()`，默认开启。
- **`viewmodel/PhotoViewModel.kt`**：`PhotoSearchState` 新增 `groundingBoxes` / `groundingLoading` / `groundingError` / `llmGroundingEnabled`；`selectPhoto()` 先即时展示本地匹配框，再按需请求 VLM 定位并按「搜索词 + 照片 id」缓存（上限 300 条）；失败降级为本地框 + 非阻塞提示；新增 `refreshGrounding()` 支持手动重试，换配置时清空定位缓存。
- **`ui/screens/PhotoDetailScreen.kt`**：按 `ContentScale.Fit` 计算图片实际显示区域，Canvas 叠加香槟金圆角框、半透明填充与中文标签；顶部显示「正在定位 / 已标出 N 处 / 定位失败·重试」。
- **`ui/screens/HomeScreen.kt`**：缩略图与列表缩略图按 `ContentScale.Crop` 叠加本地对象框，零联网、无额外请求。
- **`ui/screens/SettingsScreen.kt`**：新增「搜索结果标出目标位置」开关。
- **`tools/GroundingEval.kt`**：19 项离线评测覆盖解析、容错、坐标归一化、本地匹配、Fit/Crop 映射与去重合并。

## 三、验证与影响

- 离线评测：全部 22 套（含新增 `GroundingEval` 19 项）通过。
- 检索、分析、时间地点联动、大模型意图解析、后台守护逻辑零改动；覆盖安装即可，已有配置、API Key 与全部分析结果保留，无需重新分析。
