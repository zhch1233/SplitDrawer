package com.splitdrawer.app.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import com.splitdrawer.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

enum class ShizukuState {
    NOT_INSTALLED_OR_STOPPED,
    PERMISSION_REQUIRED,
    BINDING,
    CONNECTED
}

object ShizukuController {

    private const val REQUEST_CODE_SHIZUKU = 2027

    private val _state = MutableStateFlow(ShizukuState.NOT_INSTALLED_OR_STOPPED)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val _diagnosticInfo = MutableStateFlow("未连接 Shizuku")
    val diagnosticInfo: StateFlow<String> = _diagnosticInfo.asStateFlow()

    @Volatile
    private var service: ISplitDrawerService? = null

    private val clientDeathToken = Binder()

    @Volatile
    private var listenersRegistered = false

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, SplitDrawerUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("shizuku_engine")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder != null && binder.pingBinder()) {
                val svc = ISplitDrawerService.Stub.asInterface(binder)
                service = svc
                if (svc != null) {
                    runCatching { svc.registerClientToken(clientDeathToken) }
                    _state.value = ShizukuState.CONNECTED
                    _diagnosticInfo.value = runCatching { svc.getDiagnosticInfo() }.getOrDefault("已连接")
                } else {
                    refreshState()
                }
            } else {
                service = null
                refreshState()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            refreshState()
            if (hasPermission()) {
                bindService()
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshState()
        if (_state.value == ShizukuState.BINDING || hasPermission()) {
            bindService()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        service = null
        _state.value = ShizukuState.NOT_INSTALLED_OR_STOPPED
        _diagnosticInfo.value = "Shizuku 服务已断开"
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU) {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindService()
                } else {
                    _state.value = ShizukuState.PERMISSION_REQUIRED
                    _diagnosticInfo.value = "用户拒绝了 Shizuku 授权"
                }
            }
        }

    fun init() {
        if (!listenersRegistered) {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = true
        }
        refreshState()
        if (hasPermission() && service == null) {
            bindService()
        }
    }

    fun refreshState() {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            service = null
            _state.value = ShizukuState.NOT_INSTALLED_OR_STOPPED
            _diagnosticInfo.value = "Shizuku 未运行或未安装"
            return
        }
        if (!hasPermission()) {
            _state.value = ShizukuState.PERMISSION_REQUIRED
            _diagnosticInfo.value = "等待授权 Shizuku"
            return
        }
        val svc = service
        if (svc != null && runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)) {
            _state.value = ShizukuState.CONNECTED
        } else {
            _state.value = ShizukuState.BINDING
        }
    }

    fun hasPermission(): Boolean {
        return runCatching {
            if (!Shizuku.pingBinder()) return false
            if (Shizuku.isPreV11()) return false
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission() {
        if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            _state.value = ShizukuState.NOT_INSTALLED_OR_STOPPED
            return
        }
        if (hasPermission()) {
            bindService()
        } else {
            runCatching { Shizuku.requestPermission(REQUEST_CODE_SHIZUKU) }
        }
    }

    fun bindService() {
        if (!hasPermission()) {
            _state.value = ShizukuState.PERMISSION_REQUIRED
            return
        }
        val existing = service
        if (existing != null && runCatching { existing.asBinder().pingBinder() }.getOrDefault(false)) {
            _state.value = ShizukuState.CONNECTED
            return
        }
        _state.value = ShizukuState.BINDING
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure {
            _diagnosticInfo.value = "绑定 UserService 失败: ${it.message}"
        }
    }

    fun unbindService() {
        runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        service = null
        refreshState()
    }

    fun getService(): ISplitDrawerService? {
        val svc = service ?: return null
        return if (runCatching { svc.asBinder().pingBinder() }.getOrDefault(false)) svc else null
    }
}
