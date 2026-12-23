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
import com.hellovoid.padthemeunlock.config.ModuleConfig
import com.hellovoid.padthemeunlock.service.XposedServiceHolder
import io.github.libxposed.service.XposedService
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
    }
}

@Composable
private fun PadThemeUnlockScreen() {
    val context = LocalContext.current
    val xposedService by XposedServiceHolder.service.collectAsState()
    val scopeList by XposedServiceHolder.scopeList.collectAsState()
    val scrollBehavior = MiuixScrollBehavior()

    var isRemotePrefs by remember { mutableStateOf(false) }
    var prefs by remember { mutableStateOf<SharedPreferences?>(null) }

    var enabled by remember { mutableStateOf(true) }
    var spoofDevice by remember { mutableStateOf(true) }
    var spoofAssistant by remember { mutableStateOf(false) }
    var verboseLog by remember { mutableStateOf(false) }
    var unlockWidgets by remember { mutableStateOf(true) }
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
        spoofDevice = sp.getBoolean(ModuleConfig.KEY_SPOOF_DEVICE, true)
        spoofAssistant = sp.getBoolean(ModuleConfig.KEY_SPOOF_ASSISTANT, false)
        verboseLog = sp.getBoolean(ModuleConfig.KEY_VERBOSE_LOG, false)
        unlockWidgets = sp.getBoolean(ModuleConfig.KEY_UNLOCK_WIDGETS, true)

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
    val hasTargetScope = ModuleConfig.TARGET_PACKAGE in scopeList
    val hasAssistantScope = ModuleConfig.ASSISTANT_PACKAGE in scopeList
    val canEditDevice = spoofDevice || spoofAssistant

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
                    onRequestScope = {
                        XposedServiceHolder.requestTargetScope { _, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
                        summary = "控制主题壁纸和智能助理的模块功能",
                        checked = enabled,
                        onCheckedChange = { checked ->
                            enabled = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_ENABLED, checked)?.apply()
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "主题壁纸机型伪装",
                        summary = "将 DEVICE / MODEL / mod_device 伪装为手机（保留 _global 等后缀）",
                        checked = spoofDevice,
                        onCheckedChange = { checked ->
                            spoofDevice = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_SPOOF_DEVICE, checked)?.apply()
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "智能助理机型伪装",
                        summary = if (hasAssistantScope) {
                            "请求使用下方机型预设，保留平板界面。重启智能助理后生效"
                        } else {
                            "需在 LSPosed 模块作用域勾选智能助理"
                        },
                        checked = spoofAssistant,
                        onCheckedChange = { checked ->
                            spoofAssistant = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_SPOOF_ASSISTANT, checked)?.apply()
                        },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    SwitchPreference(
                        title = "开放「小部件」分类",
                        summary = "让主题壁纸识别桌面小部件能力（需桌面支持付费小部件，生效需强停主题壁纸）",
                        checked = unlockWidgets,
                        onCheckedChange = { checked ->
                            unlockWidgets = checked
                            prefs?.edit()?.putBoolean(ModuleConfig.KEY_UNLOCK_WIDGETS, checked)?.apply()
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

            // 3. Device Spoof Card
            item {
                SmallTitle(text = "手机机型伪装")
                Card(modifier = Modifier.fillMaxWidth()) {
                    WindowDropdownPreference(
                        title = "机型预设",
                        summary = "切换后自动保存（自定义机型需点击下方保存按钮）",
                        items = ModuleConfig.DEVICE_PRESETS.map { it.label },
                        selectedIndex = selectedPresetIndex,
                        enabled = canEditDevice,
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
                                showToast(context, "已切换为 ${preset.marketName}，重启对应应用后生效")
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
                            enabled = canEditDevice,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextField(
                            value = modelInput,
                            onValueChange = { modelInput = it },
                            label = "MODEL 型号",
                            enabled = canEditDevice,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextField(
                            value = marketNameInput,
                            onValueChange = { marketNameInput = it },
                            label = "MARKETNAME 名称",
                            enabled = canEditDevice,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            text = "保存机型配置",
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            enabled = canEditDevice,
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
                                    "已保存至 RemotePreferences，强行停止对应应用后生效"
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
                        title = "直接打开「主题壁纸」主页",
                        summary = "直达手机版 ThemeResourceTabActivity",
                        onClick = { openThemeStoreHome(context) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    ArrowPreference(
                        title = "打开「主题壁纸」应用详情",
                        summary = "修改配置后可在此强行停止或清除缓存",
                        onClick = { openThemeManagerAppInfo(context) },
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
                        text = "1. 本模块基于 libxposed API 102（支持 API 101+），按需勾选「主题壁纸」和「智能助理」作用域。\n" +
                            "2. 修改选项或伪装机型后，请强行停止对应应用后重开。\n" +
                            "3. 已自动拦截 ro.miui.support.system.app.uninstall.v2，避免平板未预装壳应用时跳转 Play 商店。\n" +
                            "4. 本模块仅解锁平板/手机形态差异导致的分类与入口，不含任何付费/DRM 校验绕过。\n" +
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

@Composable
private fun StatusCard(
    service: XposedService?,
    isRemotePrefs: Boolean,
    hasTargetScope: Boolean,
    onRequestScope: () -> Unit,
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
    val scopeText = when {
        service == null -> "作用域：等待框架连接"
        hasTargetScope -> "作用域：${ModuleConfig.TARGET_PACKAGE} 已授权"
        else -> "作用域：尚未勾选 ${ModuleConfig.TARGET_PACKAGE}"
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
            color = if (hasTargetScope) Color(0xFF16A34A) else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (service != null && !hasTargetScope) {
            Spacer(modifier = Modifier.height(12.dp))
            TextButton(
                text = "一键申请主题壁纸作用域",
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
                onClick = onRequestScope,
            )
        }
    }
}

private fun showToast(context: Context, message: String) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}

private fun openThemeStoreHome(context: Context) {
    runCatching {
        val intent = Intent().apply {
            component = ComponentName(
                ModuleConfig.TARGET_PACKAGE,
                "${ModuleConfig.TARGET_PACKAGE}.ThemeResourceTabActivity",
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        showToast(context, "无法打开主题壁纸主页，请确认已安装手机版主题壁纸")
    }
}

private fun openThemeManagerAppInfo(context: Context) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${ModuleConfig.TARGET_PACKAGE}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        showToast(context, "无法打开应用详情，请手动进入系统设置")
    }
}
