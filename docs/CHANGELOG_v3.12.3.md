# v3.12.3 · 修复「测试连接成功但重新分析提示连接超时」

**发布日期**：2026-12-27 · **versionCode**：23

## 解决的问题

用户反馈：「照片详情页点重新分析，提示错误：连接超时；但设置页点测试连接可以成功。」

## 根因

`testConnection()` 与 `analyzePhoto()` 的请求负载差异很大：

| 项目 | 测试连接 | 真实分析（v3.12.2） |
| --- | --- | --- |
| 图片尺寸 | 112×112（约 1KB） | 最长边 1024 |
| 期望输出 | 只回 `OK` | 完整结构化中文 JSON（描述 / objects / scene / attributes / 8~20 关键词） |
| token 预算 | 普通 96 / 思考型 768 | 普通 1024 / 思考型 4096 |
| 读取超时 | 15 秒（硬超时 20 秒） | 45 秒 |

因此 **Key、地址、模型都正常时，测试仍能通过，但单张完整分析可能超过 45 秒**。更糟的是，`VlmEndpoint.formatException()` 把 `SocketTimeoutException` 一律映射为「连接超时：检查网络，或接口地址是否可访问」，把「服务端已在处理但返回太慢」误报成「连不上」，掩盖了真正原因。

## 改动

| 文件 | 改动 |
| --- | --- |
| `ml/VlmEndpoint.kt` | 新增 `ReadTimeoutException` 区分「请求已发出后的等待 / 读取超时」与「建立连接超时」；`formatException()` 对响应超时给出可操作提示（说明测试成功但分析超时的常见原因与换模型建议）；新增按模型自适应的 `analyzeReadTimeoutMs()`（推理型 75 秒 / 普通 45 秒）与 `analyzeImageMaxSide()`（推理型 768 / 普通 1024） |
| `ml/VisionLanguageAnalyzer.kt` | `post()` 在请求已发出后捕获 `SocketTimeoutException` 并抛出 `ReadTimeoutException`；`analyzePhoto()` 按模型取图片最长边，`analyzeWithOpenAICompatible()` 取自适应读超时 |
| `tools/V320Eval.kt` | 新增 35 项离线评测，覆盖两类超时诊断、自适应参数与 v3.12.2 不回归 |
| `app/build.gradle.kts` | versionCode 22 → 23，versionName 3.12.2 → 3.12.3 |
| 文档 / 界面 | 同步 `CHANGELOG.md`、`USER_MANUAL.md`、`AboutScreen.kt`、`HelpScreen.kt` 与发布说明 |

## 验证

- 16 套离线评测全部通过：`V320Eval 35/35`、`V319Eval 33/33`、`V318Eval 86/86`、`V317Eval 76/76`、`V316Eval 66/66`、`V315Eval 51/51`、`V314Eval 51/51`、`V313Eval 42/42`、`V312Eval 21/21`、`V311Eval 63/63`、`BackgroundEval 46/46`、`ExifSearchEval 25/25`、`PerfEval 26/26`、`ResumeEval 35/35`、`V37Eval 41/41`、`RecallEval F1=0.933`（未回归）。
- 签名 APK 由 GitHub Actions 构建发布，与历史版本同一证书，可直接覆盖安装，已有配置与结果保留。

## 若仍提示响应超时

说明所选模型在当前服务商上处理完整分析仍超过 75 秒，可依次尝试：

1. 换用**非思考型**视觉模型（如硅基流动 `Qwen/Qwen2.5-VL-7B-Instruct`、智谱 `glm-4v-flash`），速度通常快数倍；
2. 稍后重试，避开服务商高峰或队列拥堵；
3. 用首页多选几张 →「用大模型分析所选」先验证少量照片，确认可用后再全量重跑。
