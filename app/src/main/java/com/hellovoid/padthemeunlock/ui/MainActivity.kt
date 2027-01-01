package com.hellovoid.padthemeunlock.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hellovoid.padthemeunlock.BuildConfig
import com.hellovoid.padthemeunlock.config.BigIconConfigPublisher
import com.hellovoid.padthemeunlock.config.BigIconMemlockBootReceiver
import com.hellovoid.padthemeunlock.config.ModuleConfig
import com.hellovoid.padthemeunlock.service.XposedServiceHolder
import com.hellovoid.padthemeunlock.xposed.OrientationPolicy
import com.hellovoid.padthemeunlock.xposed.ThemeManifestScanner
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        XposedServiceHolder.init()

        setContent {
            val controller = remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller = controller) {
                PadThemeUnlockScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        XposedServiceHolder.refreshScope()
        XposedServiceHolder.refreshTargets()
    }
}

@Composable
private fun PadThemeUnlockScreen() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val xposedService by XposedServiceHolder.service.collectAsState()
    val scopeList by XposedServiceHolder.scopeList.collectAsState()
    val runningTargets by XposedServiceHolder.runningTargets.collectAsState()
    val scrollBehavior = MiuixScrollBehavior()

    var isRemotePrefs by remember { mutableStateOf(false) }
    var prefs by remember { mutableStateOf<SharedPreferences?>(null) }

    var enabled by remember { mutableStateOf(true) }
    var verboseLog by remember { mutableStateOf(false) }
    var bigIconEnabled by remember { mutableStateOf(false) }
    var bigIconAlignIcon by remember { mutableStateOf(true) }
    var bigIconTitleEnabled by remember { mutableStateOf(true) }
    var selectedPresetIndex by remember { mutableStateOf(0) }
    var deviceInput by remember { mutableStateOf(ModuleConfig.DEFAULT_DEVICE) }
    var modelInput by remember { mutableStateOf(ModuleConfig.DEFAULT_MODEL) }
    var marketNameInput by remember { mutableStateOf(ModuleConfig.DEFAULT_MARKET_NAME) }

    // Reload settings whenever XposedService binds or disconnects.
    LaunchedEffect(xposedService) {
        val (sp, remote) = XposedServiceHolder.getPreferences(context)
        prefs = sp
        isRemotePrefs = remote

        enabled = sp.getBoolean(ModuleConfig.KEY_ENABLED, true)
        verboseLog = sp.getBoolean(ModuleConfig.KEY_VERBOSE_LOG, false)
        bigIconEnabled = sp.getBoolean(ModuleConfig.KEY_BIG_ICON_ENABLED, false)
        bigIconAlignIcon = sp.getBoolean(ModuleConfig.KEY_BIG_ICON_ALIGN_ICON, true)
        bigIconTitleEnabled = sp.getBoolean(ModuleConfig.KEY_BIG_ICON_TITLE_ENABLED, true)

        val savedPresetId = sp.getString(ModuleConfig.KEY_PRESET_ID, ModuleConfig.DEFAULT_PRESET_ID)
        val idx = ModuleConfig.DEVICE_PRESETS.indexOfFirst { it.id == savedPresetId }.coerceAtLeast(0)
        selectedPresetIndex = idx
        val preset = ModuleConfig.DEVICE_PRESETS[idx]
        if (preset.id == ModuleConfig.PRESET_CUSTOM_ID) {
            deviceInput = sp.getString(ModuleConfig.KEY_CUSTOM_DEVICE, ModuleConfig.DEFAULT_DEVICE)
                ?: ModuleConfig.DEFAULT_DEVICE
            modelInput = sp.getString(ModuleConfig.KEY_CUSTOM_MODEL, ModuleConfig.DEFAULT_MODEL)
                ?: ModuleConfig.DEFAULT_MODEL
            marketNameInput = sp.getString(
                ModuleConfig.KEY_CUSTOM_MARKET_NAME,
                ModuleConfig.DEFAULT_MARKET_NAME,
            ) ?: ModuleConfig.DEFAULT_MARKET_NAME
        } else {
            deviceInput = preset.device
            modelInput = preset.model
            marketNameInput = preset.marketName
        }
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LaunchedEffect(Unit) {
        BigIconMemlockBootReceiver.migrateLegacyIfNeeded(context)
    }
    val hasTargetScope = ModuleConfig.TARGET_PACKAGE in scopeList
    val hasDownloadsScope = ModuleConfig.DOWNLOADS_PACKAGE in scopeList
    val hasAssistantScope = ModuleConfig.ASSISTANT_PACKAGE in scopeList
    val hasLauncherScope = ModuleConfig.LAUNCHER_PACKAGE in scopeList

    fun publishBigIcon(
        masterOn: Boolean,
        biOn: Boolean,
        align: Boolean,
        title: Boolean,
        notifyOnSuccess: Boolean = true,
    ) {
        coroutineScope.launch {
            val result = withContext(Dispatchers.IO) {
                BigIconConfigPublisher.publish(masterOn && biOn, align, title)
            }
            if (result.ok) {
                BigIconMemlockBootReceiver.setEnabled(context, masterOn && biOn)
                if (masterOn && biOn && !result.memlockReady) {
                    showToast(context, "大图标配置已写入，但锁页额度未确认")
                } else if (notifyOnSuccess) {
                    showToast(
                        context,
                        if (masterOn && biOn) {
                            "大图标配置已写入，重启系统桌面后生效"
                        } else {
                            "已关闭桌面大图标，重启系统桌面后生效"
                        },
                    )
                }
            } else {
                showToast(context, "写入桌面配置失败，请确认已授予本应用 Root 权限")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = "平板主题商店解锁",
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = navBottom + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 1. Status Card
            item {
                StatusCard(
                    service = xposedService,
                    isRemotePrefs = isRemotePrefs,
                    hasTargetScope = hasTargetScope,
                    hasAssistantScope = hasAssistantScope,
                    hasDownloadsScope = hasDownloadsScope,
                    hasLauncherScope = hasLauncherScope,
                    runningTargets = runningTargets,
                    onRequestScopes = { packages ->
                        XposedServiceHolder.requestScopes(packages) { _, msg ->
                            showToast(context, msg)
                        }
                    },
                    onHotReload = { targets ->
                        XposedServiceHolder.hotReloadTargets(targets) { msg ->
                            showToast(context, msg)
                        }
                    },
                )
            }

            // 2. Switches
            item {
                SmallTitle(text = "解锁选项")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = "启用解锁总开关",
                        summary = "开启主题壁纸解锁与机型伪装，修改后实时生效",
                        checked = enabled,
                        onCheckedChange = { checked ->
                            enabled = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_ENABLED, checked)?.apply()
                            if (bigIconEnabled) {
                                publishBigIcon(
                                    masterOn = checked,
                                    biOn = bigIconEnabled,
                                    align = bigIconAlignIcon,
                                    title = bigIconTitleEnabled,
                                    notifyOnSuccess = false,
                                )
                            }
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "输出详细调试日志",
                        summary = "在 LSPosed 日志中打印每次属性与特征拦截详情",
                        checked = verboseLog,
                        onCheckedChange = { checked ->
                            verboseLog = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_VERBOSE_LOG, checked)?.apply()
                        },
                    )
                }
            }

            // 2.5. Launcher Big Icon Card
            item {
                SmallTitle(text = "平板桌面大图标（HyperOS 4）")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SwitchPreference(
                        title = "启用平板桌面大图标",
                        summary = "解锁系统桌面 2×1 / 1×2 / 2×2 大图标（需勾选「系统桌面」作用域与 Root 权限）",
                        checked = bigIconEnabled,
                        enabled = enabled,
                        onCheckedChange = { checked ->
                            bigIconEnabled = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_BIG_ICON_ENABLED, checked)?.apply()
                            publishBigIcon(enabled, checked, bigIconAlignIcon, bigIconTitleEnabled)
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "对齐桌面图标尺寸",
                        summary = "开启：与周围 1×1 图标外缘对齐；关闭：居中占满（自动隐藏标题）",
                        checked = bigIconAlignIcon,
                        enabled = enabled && bigIconEnabled,
                        onCheckedChange = { checked ->
                            bigIconAlignIcon = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_BIG_ICON_ALIGN_ICON, checked)?.apply()
                            publishBigIcon(enabled, bigIconEnabled, checked, bigIconTitleEnabled)
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "显示大图标标题",
                        summary = "仅在开启「对齐桌面图标尺寸」时生效",
                        checked = bigIconAlignIcon && bigIconTitleEnabled,
                        enabled = enabled && bigIconEnabled && bigIconAlignIcon,
                        onCheckedChange = { checked ->
                            bigIconTitleEnabled = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_BIG_ICON_TITLE_ENABLED, checked)?.apply()
                            publishBigIcon(enabled, bigIconEnabled, bigIconAlignIcon, checked)
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        TextButton(
                            text = "重启「系统桌面」应用大图标配置",
                            colors = ButtonDefaults.textButtonColors(),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                coroutineScope.launch {
                                    val (pubOk, restarted) = withContext(Dispatchers.IO) {
                                        val pub = BigIconConfigPublisher.publish(
                                            enabled && bigIconEnabled,
                                            bigIconAlignIcon,
                                            bigIconTitleEnabled,
                                        )
                                        if (pub.ok) BigIconMemlockBootReceiver.setEnabled(context, enabled && bigIconEnabled)
                                        val rst = if (pub.ok) BigIconConfigPublisher.restartLauncher(enabled && bigIconEnabled) else null
                                        pub.ok to rst
                                    }
                                    showToast(
                                        context,
                                        when {
                                            !pubOk -> "写入桌面配置失败，请确认已授予本应用 Root 权限"
                                            restarted?.restarted != true -> "重启系统桌面失败，请确认已授予 Root 权限"
                                            !restarted.memlockReady -> "已重启桌面，但锁页额度未确认"
                                            else -> "已重启系统桌面"
                                        },
                                    )
                                }
                            },
                        )
                    }
                }
            }

            // 3. Device Spoof Card
            item {
                SmallTitle(text = "手机机型伪装")
                Card(modifier = Modifier.fillMaxWidth()) {
                    WindowDropdownPreference(
                        title = "机型预设",
                        summary = "切换后自动保存（自定义机型需点击下方保存按钮）",
                        items = ModuleConfig.DEVICE_PRESETS.map { it.label },
                        selectedIndex = selectedPresetIndex,
                        enabled = enabled,
                        onSelectedIndexChange = { index ->
                            selectedPresetIndex = index
                            val preset = ModuleConfig.DEVICE_PRESETS[index]
                            if (preset.id != ModuleConfig.PRESET_CUSTOM_ID) {
                                deviceInput = preset.device
                                modelInput = preset.model
                                marketNameInput = preset.marketName
                                prefs?.edit()?.apply {
                                    putString(ModuleConfig.KEY_PRESET_ID, preset.id)
                                    putString(ModuleConfig.KEY_CUSTOM_DEVICE, preset.device)
                                    putString(ModuleConfig.KEY_CUSTOM_MODEL, preset.model)
                                    putString(ModuleConfig.KEY_CUSTOM_MARKET_NAME, preset.marketName)
                                    apply()
                                }
                                showToast(context, "已切换为 ${preset.marketName}，配置已实时同步")
                            }
                        },
                    )

                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextField(
                            value = deviceInput,
                            onValueChange = { deviceInput = it },
                            label = "DEVICE 代号",
                            enabled = enabled,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextField(
                            value = modelInput,
                            onValueChange = { modelInput = it },
                            label = "MODEL 型号",
                            enabled = enabled,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextField(
                            value = marketNameInput,
                            onValueChange = { marketNameInput = it },
                            label = "MARKETNAME 名称",
                            enabled = enabled,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            text = "保存机型配置",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            enabled = enabled,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                val dev = deviceInput.trim()
                                val mod = modelInput.trim()
                                val mkt = marketNameInput.trim().ifEmpty { mod }
                                if (dev.isEmpty() || mod.isEmpty()) {
                                    showToast(context, "DEVICE 代号和 MODEL 型号不能为空")
                                    return@TextButton
                                }
                                val currentPreset = ModuleConfig.DEVICE_PRESETS[selectedPresetIndex]
                                val effectivePresetId = if (
                                    currentPreset.id != ModuleConfig.PRESET_CUSTOM_ID &&
                                    (dev != currentPreset.device ||
                                        mod != currentPreset.model ||
                                        mkt != currentPreset.marketName)
                                ) {
                                    val customIdx = ModuleConfig.DEVICE_PRESETS.indexOfFirst {
                                        it.id == ModuleConfig.PRESET_CUSTOM_ID
                                    }
                                    if (customIdx >= 0) selectedPresetIndex = customIdx
                                    ModuleConfig.PRESET_CUSTOM_ID
                                } else {
                                    currentPreset.id
                                }

                                prefs?.edit()?.apply {
                                    putString(ModuleConfig.KEY_PRESET_ID, effectivePresetId)
                                    putString(ModuleConfig.KEY_CUSTOM_DEVICE, dev)
                                    putString(ModuleConfig.KEY_CUSTOM_MODEL, mod)
                                    putString(ModuleConfig.KEY_CUSTOM_MARKET_NAME, mkt)
                                    apply()
                                }
                                val tip = if (isRemotePrefs) {
                                    "配置已实时同步至运行中的目标应用"
                                } else {
                                    "已保存至本地（服务未连接，请先在 LSPosed 中启用模块）"
                                }
                                showToast(context, tip)
                            },
                        )
                    }
                }
            }

            // 4. Quick Actions
            item {
                SmallTitle(text = "快捷操作")
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "打开「主题壁纸」主页",
                        summary = "直达完整版主题商店",
                        onClick = { openThemeStoreHome(context) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    ArrowPreference(
                        title = "打开「主题壁纸」应用详情",
                        summary = "需要清理缓存或手动强行停止时可快速进入",
                        onClick = { openAppInfo(context, ModuleConfig.TARGET_PACKAGE, "主题壁纸") },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    ArrowPreference(
                        title = "打开「智能助理」应用详情",
                        summary = "需要手动强行停止或查看权限时可快速进入",
                        onClick = { openAppInfo(context, ModuleConfig.ASSISTANT_PACKAGE, "智能助理") },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    ArrowPreference(
                        title = "打开「下载管理」应用详情",
                        summary = "需要手动强行停止或查看权限时可快速进入",
                        onClick = { openAppInfo(context, ModuleConfig.DOWNLOADS_PACKAGE, "下载管理") },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    ArrowPreference(
                        title = "打开「系统桌面」应用详情",
                        summary = "需要手动强行停止或查看权限时可快速进入",
                        onClick = { openAppInfo(context, ModuleConfig.LAUNCHER_PACKAGE, "系统桌面") },
                    )
                }
            }

            // 5. Guide Card
            item {
                SmallTitle(text = "使用说明")
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp),
                ) {
                    Text(
                        text = "1. 使用前需先安装手机版「主题壁纸」；如需使用完整桌面小部件，可一并安装手机版「智能助理」。\n" +
                            "2. 推荐在 LSPosed 中勾选「主题壁纸」「智能助理」「下载管理」作用域；如需在 HyperOS 4 平板桌面上启用大图标，请一并勾选「系统桌面」。\n" +
                            "3. 主题壁纸、智能助理与下载管理的配置和模块更新会自动生效，无需手动重启；修改平板桌面大图标选项会写入桌面配置（需 Root 权限），重启「系统桌面」后生效。\n" +
                            "4. 本模块仅适配平板与手机的形态差异，不含任何付费或 DRM 校验绕过。\n" +
                            "5. 当前版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

private data class ScopeItem(
    val packageName: String,
    val label: String,
    val granted: Boolean,
    val required: Boolean,
)

@Composable
private fun StatusCard(
    service: XposedService?,
    isRemotePrefs: Boolean,
    hasTargetScope: Boolean,
    hasAssistantScope: Boolean,
    hasDownloadsScope: Boolean,
    hasLauncherScope: Boolean,
    runningTargets: List<HookedTarget>,
    onRequestScopes: (List<String>) -> Unit,
    onHotReload: (List<HookedTarget>) -> Unit,
) {
    val active = service != null
    val accent = if (active) Color(0xFF16A34A) else Color(0xFFDC2626)
    val subText = if (service != null) {
        "${service.frameworkName} ${service.frameworkVersion} · API ${service.apiVersion}"
    } else {
        "未检测到 libxposed 服务，请在 LSPosed 管理器中启用本模块"
    }
    val prefsText = if (isRemotePrefs) {
        "配置同步：RemotePreferences 已就绪"
    } else {
        "配置同步：本地回退模式（启用模块后自动切换为远程同步）"
    }
    val scopes = listOf(
        ScopeItem(
            packageName = ModuleConfig.TARGET_PACKAGE,
            label = "主题壁纸",
            granted = hasTargetScope,
            required = true,
        ),
        ScopeItem(
            packageName = ModuleConfig.ASSISTANT_PACKAGE,
            label = "智能助理",
            granted = hasAssistantScope,
            required = false,
        ),
        ScopeItem(
            packageName = ModuleConfig.DOWNLOADS_PACKAGE,
            label = "下载管理",
            granted = hasDownloadsScope,
            required = false,
        ),
        ScopeItem(
            packageName = ModuleConfig.LAUNCHER_PACKAGE,
            label = "系统桌面",
            granted = hasLauncherScope,
            required = false,
        ),
    )
    val grantedScopes = scopes.filter { it.granted }
    val missingScopes = scopes.filterNot { it.granted }
    val scopeText = when {
        service == null -> "作用域：等待框架连接"
        missingScopes.isEmpty() -> "作用域：${scopes.joinToString("、") { it.label }}已授权"
        grantedScopes.isEmpty() -> "作用域：${scopes.joinToString("、") { it.label }}未勾选"
        else -> {
            val grantedLabels = grantedScopes.joinToString("、") { it.label }
            val missingLabels = missingScopes.joinToString("、") { it.label }
            "作用域：${grantedLabels}已授权 · ${missingLabels}未勾选"
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (active) "模块已激活" else "模块未激活",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = subText,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = prefsText,
            fontSize = 12.sp,
            color = if (isRemotePrefs) Color(0xFF16A34A) else Color(0xFFD97706),
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = scopeText,
            fontSize = 12.sp,
            color = when {
                service == null -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                missingScopes.isEmpty() -> Color(0xFF16A34A)
                !hasTargetScope -> Color(0xFFDC2626)
                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
            },
        )
        val staleTargets = runningTargets.filter {
            it.state == HookedTarget.State.STALE || it.state == HookedTarget.State.FAILED
        }
        if (service != null) {
            Spacer(modifier = Modifier.height(4.dp))
            val runningLabels = runningTargets.map { target ->
                when {
                    target.processName == ModuleConfig.TARGET_PACKAGE ||
                        target.processName.startsWith("${ModuleConfig.TARGET_PACKAGE}:") -> "主题壁纸"
                    target.processName == ModuleConfig.ASSISTANT_PACKAGE ||
                        target.processName.startsWith("${ModuleConfig.ASSISTANT_PACKAGE}:") -> "智能助理"
                    target.processName == "android.process.media" ||
                        target.processName == ModuleConfig.DOWNLOADS_PACKAGE ||
                        target.processName.startsWith("${ModuleConfig.DOWNLOADS_PACKAGE}:") -> "下载管理"
                    target.processName == ModuleConfig.LAUNCHER_PACKAGE ||
                        target.processName.startsWith("${ModuleConfig.LAUNCHER_PACKAGE}:") -> "系统桌面"
                    else -> target.processName
                }
            }.distinct().joinToString("、")
            val hotReloadText = when {
                runningTargets.isEmpty() -> "热重载：已就绪（等待目标应用运行）"
                staleTargets.isEmpty() -> "热重载：运行中（$runningLabels）· 均已最新"
                else -> "热重载：${staleTargets.size} 个运行中进程待更新"
            }
            Text(
                text = hotReloadText,
                fontSize = 12.sp,
                color = when {
                    runningTargets.isEmpty() -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                    staleTargets.isEmpty() -> Color(0xFF16A34A)
                    else -> Color(0xFFD97706)
                },
            )
        }
        if (service != null && staleTargets.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            TextButton(
                text = "一键热重载待更新进程",
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
                onClick = { onHotReload(staleTargets) },
            )
        }
        if (service != null && missingScopes.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            val needsAttention = missingScopes.any { it.required }
            val buttonText = if (missingScopes.size == 1) {
                "一键补充「${missingScopes.first().label}」作用域"
            } else {
                "一键申请未勾选作用域"
            }
            TextButton(
                text = buttonText,
                colors = if (needsAttention) {
                    ButtonDefaults.textButtonColorsPrimary()
                } else {
                    ButtonDefaults.textButtonColors()
                },
                modifier = Modifier.fillMaxWidth(),
                onClick = { onRequestScopes(missingScopes.map { it.packageName }) },
            )
        }
    }
}

private fun showToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun openThemeStoreHome(context: Context) {
    runCatching {
        val enabled = runCatching {
            XposedServiceHolder.getPreferences(context).first.getBoolean(ModuleConfig.KEY_ENABLED, true)
        }.getOrDefault(true)
        val catalog = if (enabled) ThemeManifestScanner.scan(context) else null
        val targetClass = catalog?.homeActivityName
            ?: context.packageManager.getLaunchIntentForPackage(ModuleConfig.TARGET_PACKAGE)?.component?.className
            ?: "${ModuleConfig.TARGET_PACKAGE}.ThemeResourceTabActivity"
        val stub = if (enabled && catalog != null) {
            val targetInfo = runCatching {
                context.packageManager.getActivityInfo(ComponentName(ModuleConfig.TARGET_PACKAGE, targetClass), 0)
            }.getOrNull()
            if (targetInfo != null && OrientationPolicy.rewriteRequestedOrientation(targetInfo.screenOrientation) != null) {
                catalog.exportedStubs.pick(isTranslucent = false)
            } else {
                null
            }
        } else {
            null
        }
        val intent = Intent().apply {
            if (stub != null) {
                component = ComponentName(ModuleConfig.TARGET_PACKAGE, stub)
                putExtra(OrientationPolicy.EXTRA_PROXY_TARGET, targetClass)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            } else {
                component = ComponentName(ModuleConfig.TARGET_PACKAGE, targetClass)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
    }.onFailure {
        showToast(context, "无法打开主题壁纸主页，请确认已安装手机版主题壁纸")
    }
}

private fun openAppInfo(context: Context, packageName: String, appLabel: String) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$packageName")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        showToast(context, "无法打开「$appLabel」应用详情，请手动进入系统设置")
    }
}
