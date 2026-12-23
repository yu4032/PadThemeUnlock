# PadThemeUnlock（平板主题商店解锁）

[![License: GPL-3.0](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

一个基于 **libxposed API 102** 与 **miuix Compose** 的 LSPosed 模块，仅作用于小米主题壁纸 (`com.android.thememanager`)进程，用于解锁平板版中被屏蔽的手机版完整分类与功能入口（完整主题、字体、图标、锁屏、混搭等。

<img width="3008" height="1880" alt="Screenshot_2026-12-23-14-13-35-534_com android thememanager" src="https://github.com/user-attachments/assets/df481c5b-4311-4cb9-9f5c-f8521f862536" />

## 核心 Hook 节点（在 `11.6.7.0` / `versionCode=11670` 验证）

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

## 构建方法

使用 JDK 21 + Android SDK（`compileSdk 37.2`）+ Gradle Wrapper（9.9.2 / AGP 9.5.2）：

```bash
./gradlew testDebugUnitTest assembleRelease
```

产物路径：`app/build/outputs/apk/release/app-release.apk`  

## 安装与使用

1. 安装 `app-release.apk`（设备预装精简版平板主题商店 `MIUIThemeManagerPad`，需自行安装手机版 `com.android.thememanager`）。
2. 打开 **LSPosed 管理器** → 模块 → 启用「平板主题商店解锁」（作用域 `com.android.thememanager`）。
3. 打开模块界面，确认显示「模块已激活」与「RemotePreferences 已就绪」。
4. 按需切换伪装机型或调试日志开关后，强行停止「主题壁纸」并清除缓存后重开。

## 免责声明与开源协议

- 本项目**仅用于个人学习研究**，与小米公司及其关联企业无任何隶属或合作关系。
- 本项目**不包含**任何付费主题、字体或 DRM / 授权校验绕过逻辑。
- 本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。
