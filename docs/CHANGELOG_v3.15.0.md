# v3.15.0 更新说明 · 图标与界面全面焕新

> 发布日期：2026-12-27 · versionCode 29 · 同一签名，可直接覆盖安装，无需重新分析照片。

## 一、为什么改

旧版启动图标为蓝绿渐变 + 卡通相机与放大镜，右下角还带「V3.2」角标；界面沿用默认 Material 蓝绿配色与标准卡片阴影，整体偏模板感、缺少专业影像工具的克制与统一。

## 二、新视觉体系：「深墨 + 香槟金 + 暖瓷白」

| 元素 | 旧版 | v3.15.0 |
| --- | --- | --- |
| 启动图标 | 蓝绿渐变 + 卡通相机 + V3.2 角标 | 深墨径向底 + 象牙白取景框 / 镜头外环 + 香槟金内环、放大镜手柄与对焦点；自适应矢量前景 + 各密度 / 圆形图标 |
| 品牌主色 | `#1976D2` 标准蓝 | `#16202B` 深墨蓝黑，状态栏 `#0D141C` |
| 强调色 | `#26A69A` 青绿 | `#B78D5A` 香槟金（进度、激活态、强调按钮），`#D8BC8E` 深底高亮 |
| 内容底色 | `#F5F5F5` 冷灰 | `#F4F3F0` 暖瓷白 + `#E6E3DC` 细分隔线 |
| 文字层级 | 单一 OnSurface | `#141B22` 主标题 / `#3C4854` 正文 / `#7A8490` 辅助 |
| 卡片 | 默认阴影 | 1dp 细描边 + 0dp 阴影，圆角 14dp |
| 按钮 / Chip | 8dp 圆角、胶囊 SearchChip | 10dp 圆角矩形、选中态深墨底暖白字 |
| 排版 | Material 默认字重 | 标题 SemiBold、正文常规、辅助 11~12sp 的克制层级 |

## 三、涉及文件

- `res/drawable/ic_launcher_foreground.xml`、`res/values/colors.xml`、`res/values/themes.xml`、`res/mipmap-*/ic_launcher*.png`
- `ui/theme/Color.kt`、`ui/theme/Theme.kt`
- `ui/screens/HomeScreen.kt`、`PhotoDetailScreen.kt`、`SettingsScreen.kt`、`AboutScreen.kt`、`HelpScreen.kt`

## 四、功能影响

**零功能变更**：检索、单字查询、时间地点联动、准确度门槛、端侧与云端分析、后台守护与大模型意图解析逻辑均未改动；全部 21 套离线评测保持通过。覆盖安装即可，不改写已保存的分析结果，无需重新分析照片。
