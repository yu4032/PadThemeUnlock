package com.hellovoid.padthemeunlock.service

import android.content.Context
import android.content.SharedPreferences
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

object XposedServiceHolder {

    private val registered = AtomicBoolean(false)
    private val _service = MutableStateFlow<XposedService?>(null)
    val service: StateFlow<XposedService?> = _service.asStateFlow()

    private val _scopeList = MutableStateFlow<List<String>>(emptyList())
    val scopeList: StateFlow<List<String>> = _scopeList.asStateFlow()

    fun init() {
        if (!registered.compareAndSet(false, true)) return
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                _service.value = service
                _scopeList.value = runCatching { service.scope }.getOrDefault(emptyList())
            }

            override fun onServiceDied(service: XposedService) {
                if (_service.value === service) {
                    _service.value = null
                    _scopeList.value = emptyList()
                }
            }
        })
    }

    fun refreshScope() {
        val current = _service.value ?: return
        _scopeList.value = runCatching { current.scope }.getOrDefault(emptyList())
    }

    fun getPreferences(context: Context): Pair<SharedPreferences, Boolean> {
        val remote = runCatching {
            _service.value?.getRemotePreferences(ModuleConfig.PREFS_NAME)
        }.getOrNull()
        return if (remote != null) {
            remote to true
        } else {
            context.getSharedPreferences(ModuleConfig.PREFS_NAME, Context.MODE_PRIVATE) to false
        }
    }

    fun requestScopes(packages: List<String>, onResult: (granted: Boolean, message: String) -> Unit) {
        val current = _service.value
        if (current == null) {
            onResult(false, "Xposed 服务未连接")
            return
        }
        val missing = packages.distinct().filterNot { it in _scopeList.value }
        if (missing.isEmpty()) {
            onResult(true, "所选作用域均已授权")
            return
        }
        runCatching {
            current.requestScope(
                missing,
                object : XposedService.OnScopeEventListener {
                    override fun onScopeRequestApproved(approved: MutableList<String>) {
                        refreshScope()
                        val granted = approved.toSet() + _scopeList.value
                        val ok = missing.all { it in granted }
                        onResult(ok, if (ok) "作用域已授权" else "作用域申请已响应")
                    }

                    override fun onScopeRequestFailed(message: String) {
                        refreshScope()
                        onResult(false, "申请失败：$message")
                    }
                },
            )
        }.onFailure {
            onResult(false, "申请异常：${it.message}")
        }
    }
}
