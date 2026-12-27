# v3.12.2 · 修复 Qwen3-VL 图片尺寸过小报错

**发布日期**：2026-12-27 · **versionCode**：22

## 解决的问题

用户反馈：「请求参数或模型不被接受(HTTP 400) : height(8) or width(8) must be larg jer than 28 for Qwen3 VL models.」

## 根因

v3.12.1 的「测试连接」为了把请求体积压到最小，内置了一张 **8×8 纯灰 JPEG**（629 字节）发真实多模态请求。Qwen3-VL 系列对输入图片有明确的最小边长约束：**高度和宽度都必须大于 28**，因此 8×8 测试图必然被服务端以 HTTP 400 拒绝；而旧版 `formatHttpError` 对这类尺寸报错只显示「请求参数或模型不被接受」加原始英文，没有给出可操作的中文解释。

同一约束也影响真实分析：个别极小图（如小于 28px 的图标、缩略图）送入 Qwen3-VL 时会触发完全相同的 400。

## 改动

| 文件 | 改动 |
| --- | --- |
| `ml/VlmEndpoint.kt` | 新增 `MIN_IMAGE_SIDE = 112`、`TEST_IMAGE_BASE64`（112×112 JPEG，1005 字节 / base64 1340 字符）与纯 Kotlin `jpegDimensions()` 解析器；112 同时是 28、16、14 的倍数，兼容 Qwen3-VL、Qwen2-VL、InternVL、LLaVA 等主流 VLM 的最小尺寸与 patch 对齐要求；`formatHttpError()` 对 HTTP 400 图片尺寸过小给出专门中文提示，不误判为「模型不支持图片」 |
| `ml/VisionLanguageAnalyzer.kt` | 「测试连接」改用 `VlmEndpoint.TEST_IMAGE_BASE64`；`analyzePhoto()` 送入模型前调用 `ensureMinImageSize()`，把宽或高小于 112 的极小图按比例放大并正确回收 bitmap，避免同样 400 |
| `tools/V319Eval.kt` | 新增 33 项离线评测，覆盖 JPEG 解析、宽高约束、体积上限、base64 合法性、用户原始报错与各类 400 诊断 |
| `app/build.gradle.kts` | versionCode 21 → 22，versionName 3.12.1 → 3.12.2 |
| `docs/CHANGELOG.md`、`docs/USER_MANUAL.md`、`ui/screens/AboutScreen.kt`、`ui/screens/HelpScreen.kt` | 同步版本说明、帮助文案与错误排查表 |

## 验证

- 15 套离线评测全部通过：`V319Eval 33/33`、`V318Eval 86/86`、`V317Eval 76/76`、`V316Eval 66/66`、`V315Eval 51/51`、`V314Eval 51/51`、`V313Eval 42/42`、`V312Eval 21/21`、`V311Eval 63/63`、`BackgroundEval 46/46`、`ExifSearchEval 25/25`、`PerfEval 26/26`、`ResumeEval 35/35`、`V37Eval 41/41`、`RecallEval F1=0.933`（未回归）。
- 签名 APK 由 GitHub Actions 构建并发布到 Release，所有发行版同一签名，可直接覆盖安装，已有分析结果与配置均保留。

## 升级后怎么做

覆盖安装 v3.12.2 后，仍使用原来的 API Key 与模型配置，进入「设置 → 云端服务配置」点一次「测试连接」即可验证 Qwen3-VL 等视觉模型；若之前因该 400 中断了分析，回到首页点「继续分析」会从断点续跑，不会重头开始。
