# v3.12.1 更新说明 · 测试连接不再卡住 · 换模型后生效 · 兼容各种 VL 模型

- 版本名：3.12.1
- versionCode：21
- 发布日期：2026-12-27
- 包名：`com.example.photosearch`
- 安装方式：与历史发行版同一签名，可直接覆盖安装，无需清缓存

## 一、这次解决的问题

用户反馈：**「设置好 qwen3vl 之后，点击测试，一直是测试中。保存后实际也没发现有效果，应支持各种 vl 模型」**。

排查后确认是三个独立缺陷叠加，而不只是「模型不支持」：

1. **测试连接会卡住**：旧版 `testConnection()` 发 `max_tokens=8` 的**纯文本**请求，`post()` 用 30 秒连接超时 + 60 秒读取超时且没有硬兜底；Qwen3-VL 这类思考型视觉模型把区区 8 个 token 全用在 reasoning 上，加上首次加载慢，界面就长时间停在「测试中…」。设置页的 `testScope.launch` 没有 `finally`，一旦异常或协程取消，`testing` 永远不会复位。
2. **测试通过也不代表能用**：纯文本请求根本没验证「模型能否接收图片」；`parseResponse()` 只认 `message.content` 为字符串，不认多段数组（Qwen3-VL / OpenAI 新格式）、没有 `reasoning_content` 兼容、不剥离 `<think>` 标签，因此新一代 VL 模型的响应普遍被判为空或解析失败。
3. **保存后没效果**：保存按钮只写配置并 `onVlmConfigChanged()` 重跑一次检索，**不触发重新分析**。`AnalysisPlanner` 只排未分析的照片，`VlmPolicy.decide()` 对已有描述的照片直接跳过；守护未开启时也不会 `requestScan`。所以换了模型，存量照片永远不会用新模型跑。

## 二、改动总览

### 1. 测试连接：最长 20 秒给结果，且真实验证收图能力

| 项目 | v3.12.0 | v3.12.1 |
| --- | --- | --- |
| 请求内容 | 纯文本「请只回复 OK」 | 文本 + 8×8 极小 JPEG（真实多模态） |
| token 预算 | 固定 8 | 普通模型 96 / 思考型 768（自适应） |
| 连接 / 读超时 | 30s / 60s | 8s / 15s |
| 硬超时兜底 | 无 | `withTimeout(20s)`，超时返回明确原因 |
| 状态复位 | 无 `finally`，可能永远"测试中" | `try/finally` 保证复位 |
| 验证目标 | 仅 Key / 地址连通 | 该模型确实能接收图片并返回内容 |

另外兼容只认 `max_completion_tokens` 的推理服务：收到 400 且服务端提示 `max_tokens` 不支持时，自动改用 `max_completion_tokens` 重试一次。

### 2. 支持各种 VL 模型

- `VlmEndpoint.isVisionModelName()` 用宽松子串识别 `qwen3vl`、`Qwen/Qwen3-VL-8B-Instruct`、`internvl-chat`、`glm-4.5v`、`llava`、`gpt-4o-vision` 等；**纯文本黑名单不再误伤 VL 变体**（`qwen-plus-vl` 过去会被 `qwen-plus-` 前缀命中而判成纯文本）。
- `isReasoningModel()` 识别 Qwen3 / Thinking / Reasoner / o 系列等思考型模型，自动放宽 token 预算（分析 4096、测试 768）并在响应解析时剥离思考内容。
- `parseResponse()` 支持 `content` 为 `String` 或**多段数组**、读取 `reasoning_content` / `reasoning`、用 `stripThinking()` 去掉 `<think>...</think>`（含被截断的未闭合块）；分析阶段不把思考过程当描述，避免污染索引；只有思考内容时给出可操作的提示。
- 设置页直接显示模型类型提示，例如「推理/思考型 VL 模型：已自动放宽超时与 token 预算，可直接使用」。

### 3. 换模型后能真正生效

- 保存后显示明确提示：**已有照片的分析结果不会自动重跑**，并给出两条路径：
  - 轻量验证：首页多选几张 →「用大模型分析所选」；
  - 全量切换：设置页新增「用新配置重新分析全部」（二次确认后调用 `restartAnalysis()` 清结果重跑）。
- `MainActivity` 把 `viewModel.restartAnalysis()` 传入设置页；对 2 万张以上相册，确认框明确说明耗时与云端调用量较大。

## 三、验证

新增 `tools/V318Eval.kt` **86/86**，覆盖推理模型识别、VL 名识别与黑名单误判修正、token 预算自适应、思考标签剥离、content 多段 / reasoning 归一、模型提示、超时契约与 v3.12.0 纯函数兼容。

全部 14 套离线评测通过：V318 86/86、V317 76/76、V316 66/66、V315 51/51、V314 51/51、V313 42/42、V312 21/21、V311 63/63，以及 V37Eval / ExifSearchEval / PerfEval / ResumeEval / BackgroundEval；`RecallEval` F1=0.933 未回归。AppConfig 编译检查与 Android 侧源码括号 / 引号自检通过。

## 四、使用建议

1. 升级后到「设置 → 云端服务配置」确认模型名是服务商控制台里的**完整名称**（例如 `Qwen/Qwen3-VL-8B-Instruct`，而不是简写 `qwen3vl`）；下方会显示模型类型提示。
2. 点「测试连接」，最长 20 秒出结果；`✓ 连接成功（已验证可接收图片）` 才代表这个模型可用。
3. 点「保存设置」后，按提示选择「多选几张 → 用大模型分析所选」或「用新配置重新分析全部」；**只保存不重跑，存量照片不会变化**。
4. 若仍报「只返回思考内容」，换非思考型视觉模型（如 `Qwen/Qwen2.5-VL-7B-Instruct`、`glm-4v-flash`），或确认服务商是否对该模型开放多模态输入。
