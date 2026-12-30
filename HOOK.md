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
12. HyperOS 4 平板桌面大图标 Native 模块（`libpadthemeunlock_bigicon.so`，作用于 `com.miui.home`）：优先从磁盘 APK 的 `.gnu_debugdata`（XZ 压缩符号表）与 Dart AOT `InstructionsTable` + ARM64 `BL imm26` 具名 callee 语义匹配解析 `libapp_launcher.so` 与 `libapp.so` 的全部具名函数、匿名闭包及动态字段偏移（含 `ShortcutIconController`、`BigShortcutIconWidget`、`ShortcutInfoModel`、`GridConfig` 与 Dock 1×1 / SF 飞行图偏移；无符号表时回退特征扫描，异常自动 fail-closed），已在 9 个 HyperOS 4 桌面版本（`8.01.02.8604`、`8.01.02.9261` 及 `8.01.03.{308,343,1029,1032,1036,1383,1675}`）验证通过；支持 `2×1` / `1×2` / `2×2` 大图标尺寸、对齐桌面图标尺寸或填满模式，以及标题显示开关。

大图标 Native Hook 仅锁定经验证的 16 字节补丁所在代码页（含跨页情况），防止文件私有映射在 `MADV_DONTNEED` 后还原原始指令。启用大图标并写入配置时，会尝试提高桌面与已验证的 `hyos_spawner` 的锁页额度至至少 4 MiB，不降低已有额度，也不锁定整库。冷启动额度不足时先保留大图标 Hook，再由后台低频检查并补锁仍完整的补丁；如已被回收则提示重启桌面，不直接重写指令。仅在用户已成功启用大图标配置后，于系统启动完成时尝试刷新额度；显式重启桌面后再次检查新进程的额度。日志位于 `/data/user_de/0/com.miui.home/files/padthemeunlock-bigicon.log`。

智能助理的混淆方法由 DexKit 扫描当前安装包的 DEX，按字符串、签名及调用关系匹配。只有匹配结果唯一时才安装对应 Hook。界面入口和控件按稳定的类名及资源名定位。
