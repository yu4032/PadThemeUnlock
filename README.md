# PadThemeUnlock（小米平板主题商店解锁）

[![License: GPL-3.0](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

一个基于 **libxposed API 102** 与 **miuix Compose** 的 LSPosed 模块，可在小米平板上启用主题壁纸（`com.android.thememanager`）的完整分类与功能入口（含大图标入口解锁与横屏自定义页布局适配），并可解锁完整小组件商店，适配智能助理（`com.miui.personalassistant`）的小部件选择器和编辑页，同时可选支持 HyperOS 4 平板系统桌面（`com.miui.home`）大图标功能。

<img width="3008" height="1880" alt="Screenshot_2026-12-23-14-13-35-534_com android thememanager" src="https://github.com/user-attachments/assets/df481c5b-4311-4cb9-9f5c-f8521f862536" />

## 安装与使用

1. 安装最新发布 `app-release.apk`（平板预装精简版平板主题商店 `MIUIThemeManagerPad`，需自行安装手机版 `com.android.thememanager`）。
2. 打开 **LSPosed 管理器** → 模块 → 启用「平板主题商店解锁」，推荐勾选 `com.android.thememanager`、`com.miui.personalassistant`、`com.android.providers.downloads` 三个作用域，以避免小部件适配异常或资源下载失败；如需启用 HyperOS 4 平板桌面大图标，请额外勾选可选作用域 `com.miui.home`。
3. 打开模块界面，确认显示「模块已激活」与「RemotePreferences 已就绪」。
4. 主题壁纸、智能助理与下载管理支持 LSPosed API 102 实时配置同步与自动热重载，修改开关、切换伪装机型或更新模块后会自动生效，无需手动重启应用（首次从不支持热重载的旧版本升级或首次勾选作用域时，需重启对应应用一次；已打开的缓存页面重新进入即可）。
5. HyperOS 4 平板桌面大图标（`com.miui.home`）通过 LSPosed `native_init` 注入 Native 模块实现（不走 Java 热重载），修改大图标开关需要 Root 权限写入配置，并在模块内点击「重启系统桌面」后生效；该功能已在 HyperOS 4 系统桌面 `RELEASE-8.01.03.1383` 上验证。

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
8. 下载管理 `android.security.net.config.ManifestConfigSource` 资源 ID 错位修复（解决无损挂载命名空间不一致导致的下载失败 `491` / `300005`）。
9. 智能助理横屏/紧凑窗口小部件编辑页预览区高度自适应（`EditMamlActivity`），避免遮挡下方编辑区域。
10. 主题壁纸横屏方向解锁（`OrientationFix`：在 `com.android.thememanager` 进程内通过 `UNSPECIFIED` 方向代理宿主路由与 `setRequestedOrientation` / `onCreate` 兜底消除竖屏锁死与闪竖屏），以及 API 102 实时配置同步与自动热重载（`HookRegistry`、`onHotReloading` / `onHotReloaded`、`RemotePreferences` 监听）。
11. 主题壁纸大图标入口解锁与横屏自定义页适配：`LargeIconSupportFix` 对 `com.miui.home.launcher.bigicon.iconsize` / `supportLargeIcon` 提供兜底返回值（桌面已明确支持时透传原值）；`LargeIconPickerLayoutFix` 在平板横屏下将自定义页居中收缩为屏幕宽度的 2/3，并同步尺寸选择项与下方主题推荐预览卡片宽度，避免内容裁切；同时将大图标相关 Activity 纳入方向代理。
12. HyperOS 4 平板桌面大图标 Native 模块（`libpadthemeunlock_bigicon.so`，作用于 `com.miui.home`）：通过动态指令与符号特征扫描在 `libapp_launcher.so` 与 `libapp.so` 中定位 8 个 Hook 点（针对 1383 版本适配，函数变动时可能失效）；支持 `2×1` / `1×2` / `2×2` 大图标尺寸、对齐桌面图标尺寸或填满模式，以及标题显示开关。

大图标 Native Hook 仅锁定经验证的 16 字节补丁所在代码页（含跨页情况），防止文件私有映射在 `MADV_DONTNEED` 后还原原始指令。启用大图标并写入配置时，会尝试提高桌面与已验证的 `hyos_spawner` 的锁页额度至至少 4 MiB，不降低已有额度，也不锁定整库。冷启动额度不足时先保留大图标 Hook，再由后台低频检查并补锁仍完整的补丁；如已被回收则提示重启桌面，不直接重写指令。仅在用户已成功启用大图标配置后，于系统启动完成时尝试刷新额度；显式重启桌面后再次检查新进程的额度。日志位于 `/data/user_de/0/com.miui.home/files/padthemeunlock-bigicon.log`。

智能助理的混淆方法由 DexKit 扫描当前安装包的 DEX，按字符串、签名及调用关系匹配。只有匹配结果唯一时才安装对应 Hook。界面入口和控件按稳定的类名及资源名定位。

## 构建方法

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
