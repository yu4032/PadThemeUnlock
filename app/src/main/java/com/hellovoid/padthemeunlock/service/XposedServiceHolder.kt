package com.hellovoid.padthemeunlock.service

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.hellovoid.padthemeunlock.config.ModuleConfig
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object XposedServiceHolder {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val registered = AtomicBoolean(false)
    private val _service = MutableStateFlow<XposedService?>(null)
    val service: StateFlow<XposedService?> = _service.asStateFlow()

    private val _scopeList = MutableStateFlow<List<String>>(emptyList())
    val scopeList: StateFlow<List<String>> = _scopeList.asStateFlow()

    private val _runningTargets = MutableStateFlow<List<HookedTarget>>(emptyList())
    val runningTargets: StateFlow<List<HookedTarget>> = _runningTargets.asStateFlow()

    fun init() {
        if (!registered.compareAndSet(false, true)) return
        XposedServiceHelper.registerListener(object : XposedServiceHelper.OnServiceListener {
            override fun onServiceBind(service: XposedService) {
                _service.value = service
                _scopeList.value = runCatching { service.scope }.getOrDefault(emptyList())
                _runningTargets.value = queryRunningTargets(service)
            }

            override fun onServiceDied(service: XposedService) {
                if (_service.value === service) {
                    _service.value = null
                    _scopeList.value = emptyList()
                    _runningTargets.value = emptyList()
                }
            }
        })
    }

    fun refreshScope() {
        val current = _service.value ?: return
        _scopeList.value = runCatching { current.scope }.getOrDefault(emptyList())
    }

    fun refreshTargets() {
        val current = _service.value ?: return
        _runningTargets.value = queryRunningTargets(current)
    }

    private fun queryRunningTargets(service: XposedService): List<HookedTarget> {
        if (service.apiVersion < XposedService.API_102) return emptyList()
        return runCatching { service.runningTargets }.getOrDefault(emptyList())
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

    fun hotReloadTargets(targets: List<HookedTarget>, onComplete: (String) -> Unit) {
        val current = _service.value
        if (current == null) {
            onComplete("Xposed 服务未连接")
            return
        }
        if (current.apiVersion < XposedService.API_102) {
            onComplete("当前框架版本不支持热重载")
            return
        }
        if (targets.isEmpty()) {
            onComplete("没有需要热重载的运行中进程")
            return
        }

        val total = targets.size
        val remaining = AtomicInteger(total)
        val okCount = AtomicInteger(0)
        val failCount = AtomicInteger(0)

        fun finishOne(succeeded: Boolean) {
            if (succeeded) okCount.incrementAndGet() else failCount.incrementAndGet()
            if (remaining.decrementAndGet() == 0) {
                refreshTargets()
                val ok = okCount.get()
                val fail = failCount.get()
                val msg = if (fail == 0) {
                    "热重载完成：成功 $ok 个"
                } else {
                    "热重载完成：成功 $ok 个，失败 $fail 个"
                }
                mainHandler.post { onComplete(msg) }
            }
        }

        for (target in targets) {
            runCatching {
                current.hotReloadModule(
                    target,
                    Bundle.EMPTY,
                    object : XposedService.HotReloadCallback {
                        override fun onHotReloadResult(
                            target: HookedTarget,
                            result: HotReloadResult,
                        ) {
                            finishOne(result.status() == HotReloadResult.Status.SUCCEEDED)
                        }
                    },
                )
            }.onFailure {
                finishOne(false)
            }
        }
    }
}
