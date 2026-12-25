# TypeForge · 字体工坊

原生 Android 字体生成器，最低支持 Android 7.0（API 24）。当前版本 **1.0.0（versionCode 1）**。

发布页：`https://github.com/Morefux/TypeForge/releases/tag/v1.0.0`

## 已实现

- 新建空白项目、导入/导出 `.tfcfg` 项目配置；配置内嵌背景与装饰素材，换设备导入也能恢复。
- 上方实时轮廓预览、可修改多行预览文字；右上角保存，每 60 秒及离开页面时自动保存。
- 22 项用户滑块：整体倾斜、字宽、字高、字重、笔画加粗、圆角、连笔、字距、行距、基线偏移、每笔画随机抖动、抖动平滑度、随机倾斜、随机旋转强度、随机旋转角度限制、随机基线、随机字号、随机种子、下划线/删除线参数。
- 随机效果默认全部为 0，由用户主动开启；同一种子重复导出保持一致。
- 导出真实 TTF；也支持 `.otf` 文件（OpenType SFNT 容器、TrueType 轮廓，并非 CFF 轮廓）。
- 默认预览图与自定义预览图：文字、文字大小、任意十六进制文字/背景颜色、相册背景；最多导入 12 张装饰并调整缩放、位置、-180°～180° 旋转和透明度。装饰导入前提示优先使用透明底 PNG；支持每个字随机使用装饰，位置可选左上、正上方或右上。
- 主题导出：华为/荣耀 HWT、小米 MTZ、OPPO/一加 THEME、vivo/iQOO ITZ、通用 TTF；完成后可打开主题应用。
- 每次启动检查更新，可配置 HTTPS 清单和国内镜像前缀；主线路失败时自动切换镜像，下载后替换旧安装包，并进行 SHA-256、包名和版本校验，最后由用户通过系统安装器确认。

## 重要边界

- 不需要 root，不修改系统分区，不绕过主题商店签名或付费校验。
- Android 7 及以上均通过系统文件选择器写入导出位置。部分新系统或主题商店不允许本地第三方字体，能否直接识别以具体品牌、系统版本和主题应用版本为准。
- OPPO、vivo、三星等机型的官方导入政策差异较大。通用 TTF 始终保留，便于使用系统官方提供的导入能力。
- 连笔轮廓针对拉丁字母生成；中文字形可应用其他全部变换。
- 当前发布 APK 使用独立发布密钥签名；密钥及 `keystore.properties` 不进入公开仓库。后续覆盖更新必须持续使用同一发布签名。

## 构建

需要 JDK 17、Android SDK 33、Build Tools 33.0.2。

```bash
./gradlew testDebugUnitTest assembleDebug
```

APK：`app/build/outputs/apk/debug/app-debug.apk`。

正式构建使用 `./gradlew assembleRelease`。如需自行签名，在项目根目录提供不纳入版本控制的 `keystore.properties`，字段为 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。

## 自动更新清单

默认地址：`https://raw.githubusercontent.com/Morefux/TypeForge/main/update/update.json`

```json
{
  "versionCode": 2,
  "versionName": "1.1.0",
  "apkUrl": "https://github.com/Morefux/TypeForge/releases/download/v1.1.0/TypeForge-1.1.0.apk",
  "sha256": "APK 的 64 位 SHA-256",
  "notes": "更新说明",
  "mandatory": false
}
```

每次发布必须提高 `versionCode`，并保持安装包签名一致。`sha256` 可用 `sha256sum TypeForge.apk` 计算。Android 8 及以上首次安装更新时，系统会要求用户允许“安装未知应用”。

更新清单和 APK 都先走 GitHub 原地址；连接失败或响应异常时自动改用国内镜像，默认前缀为 `https://ghproxy.net/`，可在设置中修改。镜像只改变下载线路，不会跳过 SHA-256、包名、版本号和系统安装确认。镜像服务由第三方提供，实际可用性以当时网络为准。

## 字体许可

内置基础字体为 **LXGW WenKai GB Lite**，使用 SIL Open Font License 1.1，许可证全文位于 `app/src/main/assets/fonts/OFL.txt`。导出时会修改命名字段并避开保留字体名称，同时保留原版权和许可信息。
