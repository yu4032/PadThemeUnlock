# PadThemeUnlock（小米平板主题商店解锁）

[![License: GPL-3.0](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

一个基于 **libxposed API 102** 与 **miuix Compose** 的 LSPosed 模块，可在小米平板上启用主题壁纸（`com.android.thememanager`）的完整分类与功能入口，目前支持主题、小部件、壁纸、大图标、动态壁纸等功能解锁，适配智能助理（`com.miui.personalassistant`）的小部件选择器和编辑页，同时 HyperOS 4 平板系统桌面（`com.miui.home`）支持大图标功能。

<img width="3008" height="1880" alt="Screenshot_2026-12-23-14-13-35-534_com android thememanager" src="https://github.com/user-attachments/assets/df481c5b-4311-4cb9-9f5c-f8521f862536" />

## 安装与使用

1. 安装最新发布 `app-release.apk`（平板预装精简版平板主题商店 `MIUIThemeManagerPad`，需自行安装手机版 `com.android.thememanager`）。
2. 打开 **LSPosed 管理器** → 模块 → 启用「平板主题商店解锁」，推荐勾选 `com.android.thememanager`、`com.miui.personalassistant`、`com.android.providers.downloads` 三个作用域，以避免小部件适配异常或资源下载失败；如需启用 HyperOS 4 平板桌面大图标，请额外勾选可选作用域 `com.miui.home`。
3. 打开模块界面，确认显示「模块已激活」与「RemotePreferences 已就绪」。
4. 主题壁纸、智能助理与下载管理支持 LSPosed API 102 实时配置同步与自动热重载，修改开关、切换伪装机型或更新模块后会自动生效，无需手动重启应用（首次从不支持热重载的旧版本升级或首次勾选作用域时，需重启对应应用一次；已打开的缓存页面重新进入即可）。
5. HyperOS 4 平板桌面大图标（`com.miui.home`）通过 LSPosed `native_init` 注入 Native 模块实现（不走 Java 热重载），修改大图标开关需要 Root 权限写入配置，并在模块内点击「重启系统桌面」后生效；该功能已在 HyperOS 4 系统桌面 `RELEASE-8.01.03.1383` 上验证。


## 构建

使用 JDK 21 + Android SDK（`compileSdk 37.2`）+ Android NDK（构建 `arm64-v8a` 16 KB 页对齐的 `libpadthemeunlock_bigicon.so`）+ Gradle Wrapper（9.9.2 / AGP 9.5.2）：

```bash
./gradlew testDebugUnitTest assembleRelease
```

可选运行宿主机 C 单元测试：

```bash
cc -std=gnu11 -Wall -Wextra -Werror -Iapp/src/main/cpp app/src/test/cpp/big_icon_unlock_test.c -lm -o /tmp/bi_test && /tmp/bi_test
```

产物路径：`app/build/outputs/apk/release/app-release.apk`  

## 声明

- 本项目**仅用于个人学习研究**，与小米公司及其关联企业无任何隶属或合作关系。
- 本项目**不包含**任何付费主题、字体或 DRM / 授权校验绕过逻辑。
- 本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 协议开源。
