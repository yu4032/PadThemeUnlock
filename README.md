# PadThemeUnlock（小米平板主题商店解锁）

[![License: GPL-3.0](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

一个基于 **libxposed API 102** 与 **miuix Compose** 的 LSPosed 模块，可在小米平板上启用主题壁纸（`com.android.thememanager`）的完整分类与功能入口，并适配智能助理（`com.miui.personalassistant`）的小部件选择器和编辑页。

<img width="3008" height="1880" alt="Screenshot_2026-12-23-14-13-35-534_com android thememanager" src="https://github.com/user-attachments/assets/df481c5b-4311-4cb9-9f5c-f8521f862536" />

## 安装与使用

1. 安装最新发布 `app-release.apk`（平板预装精简版平板主题商店 `MIUIThemeManagerPad`，需自行安装手机版 `com.android.thememanager`）。
2. 打开 **LSPosed 管理器** → 模块 → 启用「平板主题商店解锁」，勾选作用域 `com.android.thememanager`（必需），按需勾选 `com.miui.personalassistant`（小部件适配）与 `com.android.providers.downloads`（使用系统无损挂载模块替换主题壁纸时修复下载报错 `300005`）。
3. 打开模块界面，确认显示「模块已激活」与「RemotePreferences 已就绪」。
4. 按需切换伪装机型或调试日志开关后，强行停止「主题壁纸」并清除缓存后重开。
5. 如需适配智能助理，在 LSPosed 中勾选 `com.miui.personalassistant` 作用域后强行停止并重新打开智能助理即可自动生效（机型伪装与小部件能力已合并至总开关，共用机型预设）。智能助理已在手机版 `25.41.91.00` 上验证。

## 核心 Hook 节点

1. `android.os.SystemProperties`：
   - `ro.build.characteristics`（移除 `tablet` 标记）
   - `persist.sys.multi_display_type` (`1`) / `persist.sys.muiltdisplay_type` (`0`)
   - `ro.miui.support.system.app.uninstall.v2` (`false`)
   - `ro.product.mod_device`（替换代号同时保留 `_global` / `_eea_global` / `_in_global` 等区域后缀）
2. `miui.os.Build`：`IS_TABLET` 置为 `false`（存在静态 `DEVICE` 字段时同步更新）。
3. `android.os.Build`：`DEVICE` / `MODEL` / `PRODUCT` 伪装为所选手机机型。
4. `miui.util.FeatureParser`：`is_pad` / `is_tablet` / `support_pad_mode` 返回 `false`，`device_type` 返回 `"phone"`。
5. `android.pc.MiuiPcManager`：`supportPcMode()` / `isOnPcMode()` 返回 `false`。
6. `miuix.os.DeviceHelper`（`onPackageReady` 按签名 `(Context) -> Int` 匹配）：返回值 `2`（平板）重写为 `1`（手机）。
7. 壁纸缩略图兼容（`GlideUrl` 重写平板异常宽度 + `OkHttpStreamFetcher` 在 HTTP 5xx 时回退 `/download/` 原图）与桌面壁纸设置入口桥接（`WallpaperPickerBridgeActivity`）。
8. 下载管理 `android.security.net.config.ManifestConfigSource` 资源 ID 错位修复（仅针对 `com.android.thememanager`，解决无损挂载命名空间不一致导致的下载失败 `491` / `300005`）。
9. 智能助理横屏/紧凑窗口小部件编辑页预览区高度自适应（`EditMamlActivity`），避免遮挡下方编辑区域。

智能助理的混淆方法由 DexKit 扫描当前安装包的 DEX，按字符串、签名及调用关系匹配。只有匹配结果唯一时才安装对应 Hook。界面入口和控件仍按稳定的类名及资源名定位。

## 构建方法

使用 JDK 21 + Android SDK（`compileSdk 37.2`）+ Gradle Wrapper（9.9.2 / AGP 9.5.2）：

```bash
./gradlew testDebugUnitTest assembleRelease
```

产物路径：`app/build/outputs/apk/release/app-release.apk`  

## 声明

- 本项目**仅用于个人学习研究**，与小米公司及其关联企业无任何隶属或合作关系。
- 本项目**不包含**任何付费主题、字体或 DRM / 授权校验绕过逻辑。
- 本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。
