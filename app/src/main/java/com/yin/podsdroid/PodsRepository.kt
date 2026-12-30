package com.yin.podsdroid

import android.app.ActivityManager
import android.app.LocaleManager
import android.os.PowerManager
import android.os.SystemClock
import android.os.Build
import com.yin.podsdroid.feedback.ConnectAction
import com.yin.podsdroid.feedback.DiagnosticSnapshot
import com.yin.podsdroid.feedback.Diagnostics
import com.yin.podsdroid.feedback.Diagnostics.Event
import com.yin.podsdroid.feedback.DiagnosticsHistory
import com.yin.podsdroid.feedback.deviceSummary
import com.yin.podsdroid.feedback.exitSummary
import com.yin.podsdroid.feedback.settingsSummary
import com.yin.podsdroid.update.AppUpdate
import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.yin.podsdroid.aap.displayName
import com.yin.podsdroid.aap.Aap
import com.yin.podsdroid.aap.AapClient
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.AapState
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.ble.BleScanner
import com.yin.podsdroid.ble.BleStatus
import com.yin.podsdroid.ble.CaseIdentity
import com.yin.podsdroid.ble.CaseRing
import com.yin.podsdroid.ble.CaseRinger
import com.yin.podsdroid.ble.caseFromBroadcast
import com.yin.podsdroid.ble.steady
import com.yin.podsdroid.firmware.Firmware
import com.yin.podsdroid.notify.AutoWake
import com.yin.podsdroid.notify.ConnectPopup
import com.yin.podsdroid.notify.Notifications
import com.yin.podsdroid.notify.PodsService
import com.yin.podsdroid.react.CallControl
import com.yin.podsdroid.react.HeadGesture
import com.yin.podsdroid.react.HeadGestures
import com.yin.podsdroid.react.HeadLive
import com.yin.podsdroid.react.MediaControl
import com.yin.podsdroid.react.PostureDetector
import com.yin.podsdroid.react.PostureLive
import com.yin.podsdroid.react.PosturePhase
import com.yin.podsdroid.react.checkPostureMotion
import com.yin.podsdroid.react.samplePosture
import com.yin.podsdroid.react.Reactions
import com.yin.podsdroid.react.Scheduler
import com.yin.podsdroid.widget.BatteryWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun worn(ear: AapMessage.EarDetection?) =
    ear != null && (ear.primary == PodPlacement.IN_EAR || ear.secondary == PodPlacement.IN_EAR)

/** 型号和动作能力可能分批到达。缺失时不启动传感器，也不把未识别的连接误报为不支持。 */
internal enum class PostureSupport { PENDING, SUPPORTED, UNSUPPORTED }

internal val AapState.postureSupport: PostureSupport
    get() = when {
        info?.modelNumber == null -> PostureSupport.PENDING
        !AirPodsModels.supportsPosture(info.modelNumber) -> PostureSupport.UNSUPPORTED
        capabilities != null && !capabilities.has(Aap.Cap.HEAD_GESTURES) -> PostureSupport.UNSUPPORTED
        motionSensor || capabilities != null -> PostureSupport.SUPPORTED
        else -> PostureSupport.PENDING
    }

internal val AapState.supportsPosture get() = postureSupport == PostureSupport.SUPPORTED

/** 左右主耳的坐标轴可能互为镜像，校准结果只按本机、型号和主耳复用。 */
internal fun AapState.postureKey(): String? {
    val headset = connection as? AapConnection.Connected ?: return null
    if (!supportsPosture || !worn(ear)) return null
    return "${headset.address}_${info?.modelNumber}_${primaryLeft ?: "unknown"}"
}

internal fun shouldConnect(linked: Boolean?, candidates: Int, force: Boolean) =
    candidates > 0 && (force || linked == true || (linked == null && candidates == 1))

/** 控制通道接通后要不要替用户请系统连音频：只在系统明确说这副耳机的音频没连着时。正在连、读不到状态都不动 */
internal fun audioMissing(a2dpState: Int?) = a2dpState == BluetoothProfile.STATE_DISCONNECTED

/** 从这个系统版本起，普通应用才能稳定打开 AirPods 的控制通道（Android 17）。 */
const val FULL_SUPPORT_SDK = 37

/** 同一副耳机在 [windowMs] 内又报了一次「连上了」：是同一次连接从另一条路报进来的 */
internal fun sameArrival(lastAddress: String?, lastAt: Long, address: String, now: Long, windowMs: Long = 10_000): Boolean =
    lastAddress != null && lastAddress.equals(address, ignoreCase = true) && now - lastAt in 0 until windowMs

/**
 * 控制通道接通后这么快又断开、期间一个包也没收到：是耳机（或系统）主动把它关了，不是偶尔的闪断。
 * 这样连续 [DROP_LIMIT] 次就不再自动重连，免得每隔几秒白连一次。
 */
internal fun earlyDrop(gotData: Boolean, lastedMs: Long) = !gotData && lastedMs in 0 until EARLY_DROP_MS
internal const val EARLY_DROP_MS = 5_000L
internal const val DROP_LIMIT = 2

/**
 * 这个系统的蓝牙协议栈是否已经修好控制通道。Android 17 起都修了；
 * 更早的只有 Android 16 QPR3 的 Pixel 和 OPPO 系（ColorOS / OxygenOS 16、realme UI 7），名单与 LibrePods 一致。
 * 这些机型连不上时按普通故障处理，不提示系统不兼容。
 */
internal fun controlChannelFixed(sdk: Int, manufacturer: String?, buildId: String?): Boolean = when {
    sdk >= FULL_SUPPORT_SDK -> true
    // QPR3 的版本号以 CP 开头（测试版 CP11、正式版 CP1A，之后的月度更新也是 CP 开头）
    manufacturer.orEmpty().lowercase() == "google" -> sdk == 36 && buildId.orEmpty().startsWith("CP")
    manufacturer.orEmpty().lowercase() in setOf("oneplus", "oppo", "realme") -> sdk >= 36
    else -> false
}

/**
 * 广播里的读数只在耳机连着这台手机时才拿来显示。广播的地址是随机的，认不出是哪一副：
 * 没连着时显示出来，界面会一边写「未连接」一边有电量，那个电量还可能是旁边别人的耳机。
 */
internal fun visibleBroadcast(ble: BleStatus?, linked: Boolean?, connection: AapConnection): BleStatus? =
    ble.takeIf { linked == true || connection is AapConnection.Connected }

data class UiState(
    val bluetoothOn: Boolean = true,
    val pairedDevice: String? = null,
    /** 耳机此刻是否连着手机，和控制通道通不通无关。null 表示系统不让读。 */
    val linked: Boolean? = null,
    /** 系统的蓝牙协议栈有缺陷，控制通道多半打不开。在这个系统版本上连成功过就不算。 */
    val oldSystem: Boolean = !controlChannelFixed(Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.ID),
    /** 这个系统版本上控制通道失败过。再次连接时直接按兼容模式显示，不让用户干等。 */
    val knownLimited: Boolean = false,
    /** 手机的定位服务关着：系统这时不把扫到的耳机广播交给 App，兼容模式下就读不到电量 */
    val locationOff: Boolean = false,
    /** 系统蓝牙记录的耳机电量（HFP 上报，一个总值）；HyperOS 等屏蔽 BLE 广播的系统靠它 */
    val systemBattery: Int? = null,
    /** 已经按 [visibleBroadcast] 筛过：耳机没连这台手机时为 null */
    val ble: BleStatus? = null,
    val aap: AapState = AapState(),
    /** 正在往耳机里播放"找耳机"的提示音 */
    val finding: Boolean = false,
    /** 让充电盒响铃的进展 */
    val caseRing: CaseRing = CaseRing.Idle,
    /** 以前连上时记下的充电盒；耳机没连着时靠它知道是什么型号 */
    val knownCase: CaseIdentity? = null,
    /** 耳机上次断开时手机的位置 */
    val place: Place? = null,
    /** 还能用多久；耳机没连着、还没给出电量时为 null */
    val batteryTime: BatteryTime? = null,
    /** 苹果固件清单里的最新版本（没查到为 null） */
    val latestFirmware: String? = null,
    val settings: Settings = Settings(),
    /** 上一次检查 App 更新的结果（还没查过为 null） */
    val appUpdate: AppUpdate.Result? = null,
    val checkingUpdate: Boolean = false,
) {
    /** GitHub 上有比现在装的更新的版本 */
    val newAppVersion: AppUpdate.Result.Available? get() = appUpdate as? AppUpdate.Result.Available

    /** 兼容模式：耳机连着手机，但系统打不开控制通道。只显示电量，不提供模式切换和设置。 */
    val limited: Boolean get() = oldSystem && linked == true && when (aap.connection) {
        is AapConnection.Failed -> true
        is AapConnection.Connecting -> knownLimited
        else -> false
    }

    /** 电量优化实际有没有在用。兼容模式的电量全靠广播，要一直扫：不提供这个开关，也固定不用 */
    val smartScan: Boolean get() = settings.smartScan && !oldSystem

    val caseHasSpeaker: Boolean get() = AirPodsModels.caseHasSpeaker(aap.info?.modelNumber ?: knownCase?.model)

    /** 有比耳机当前版本更新的固件 */
    val updateAvailable: Boolean get() = Firmware.isNewer(latestFirmware, aap.info?.firmware)
}

/** 始终保留最近 300 条。只通知有新内容，日志页在看时才按时间顺序复制一份。 */
internal class LogBuffer {
    private val lines = ArrayDeque<String>(CAPACITY)
    private val changed = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val snapshots = changed.map { synchronized(this) { lines.toList() } }

    @Synchronized fun append(line: String) {
        if (lines.size == CAPACITY) lines.removeFirst()
        lines.addLast(line)
        changed.tryEmit(Unit)
    }

    @Synchronized fun clear() {
        lines.clear()
        changed.tryEmit(Unit)
    }

    private companion object {
        const val CAPACITY = 300
    }
}

/**
 * 耳机的连接和状态，整个进程只有一份（见 [PodsApp.repo]）。
 * 界面关掉以后，前台服务还靠它维持连接、更新通知。
 */
@SuppressLint("MissingPermission")
class PodsRepository(private val app: Application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val prefs = Prefs(app)

    private val adapter: BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    private val logBuffer = LogBuffer()
    /**
     * 调试日志。故意不放进 [UiState]：收发每个数据包都会写一行，
     * 放进去的话每写一行，主页、弹窗、通知就都要跟着刷新一遍；现在只有打开「调试日志」页时才有人读。
     */
    val logs: StateFlow<List<String>> = logBuffer.snapshots
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), emptyList())
    private val pairedName = MutableStateFlow<String?>(null)
    private val btOn = MutableStateFlow(adapter?.isEnabled == true)
    private val systemBattery = MutableStateFlow<Int?>(null)
    private val linked = MutableStateFlow<Boolean?>(null)
    // 调试包可用 adb shell setprop debug.airpords.legacy 1 模拟旧系统，见 docs/debug-testing.md。
    private val simulateOldSystem = BuildConfig.DEBUG && runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
            .invoke(null, "debug.airpords.legacy") == "1"
    }.getOrDefault(false)
    // 名单之外的系统也可能已经修好：只要这个系统版本上连成功过一次，之后连不上就按普通故障处理
    private val oldSystem = MutableStateFlow(simulateOldSystem ||
        (!controlChannelFixed(Build.VERSION.SDK_INT, Build.MANUFACTURER, Build.ID) && prefs.workedBuild() != Build.FINGERPRINT))
    private val knownLimited = MutableStateFlow(oldSystem.value && prefs.limitedBuild() == Build.FINGERPRINT)
    private val locationOn = MutableStateFlow(readLocationOn())
    /** 和 [UiState.smartScan] 一样，给不经过界面状态的地方用 */
    private val smartScan get() = prefs.settings.value.smartScan && !oldSystem.value
    private val support = combine(oldSystem, knownLimited, locationOn) { old, known, loc -> Triple(old, old && known, !loc) }
    /** 控制通道连续几次一接通就被断开，见 [earlyDrop] */
    private var drops = 0
    private val finding = MutableStateFlow(false)
    private val latestFirmware = MutableStateFlow<String?>(null)
    private var currentDevice: BluetoothDevice? = null
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss") // 线程安全，日志会从多个线程写

    /** 界面是否在前台：在前台时不再弹"已连接"的提示 */
    @Volatile var uiVisible = false
        set(value) {
            val changed = value != field
            if (changed) diagnostics.record(if (value) Event.UI_FOREGROUND else Event.UI_BACKGROUND)
            field = value
            // 电量优化时扫描跟着界面开关；用户也可能刚从系统设置里给了定位权限回来
            if (changed) syncScan()
        }
    /** 这次连接已经提前弹过窗了（收到系统的已连接广播时），拿到电量后不用再弹 */
    @Volatile private var popupShown = false
    /** 最近一次处理过的「耳机连上了」：哪一副、什么时候（开机时长） */
    private var arrivalAddress: String? = null
    private var arrivalAt = 0L

    private fun log(msg: String) {
        android.util.Log.d("PodsDroid", msg)
        logBuffer.append("${LocalTime.now().format(timeFmt)}  $msg")
    }

    /** 月日和时间，用来和用户说的「刚才几点」对上 */
    private fun stamp(ms: Long) =
        DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    private val history = DiagnosticsHistory(
        File(app.noBackupFilesDir, "diagnostics.log"),
        "${DiagnosticsHistory.RUN_START} ${stamp(System.currentTimeMillis())} ${BuildConfig.VERSION_NAME}",
    )
    internal val diagnostics = Diagnostics(history::append, SystemClock::elapsedRealtime)
    private val aap = AapClient(scope, ::log, diagnostics, prefs::savedControls) { address, c ->
        prefs.saveControl(address, c.id, c.value, c.value2)
    }
    // 媒体控制和音量渐变串行执行，不等界面主线程，也不阻塞蓝牙读包。
    private val mediaDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val reactionTimer: Scheduler = { ms, block ->
        val job = scope.launch(mediaDispatcher) { delay(ms); block() }
        val cancel: () -> Unit = { job.cancel() }
        cancel
    }
    private val reactions = Reactions(
        MediaControl(app, reactionTimer, diagnostics::record, ::log), SystemClock::elapsedRealtime,
        schedule = reactionTimer, record = diagnostics::record, log = ::log,
    )
    private val calls: CallControl = CallControl(app, diagnostics::record, ::log) { head.setRinging(it) }
    private val head = HeadGestures(aap, scope, diagnostics::record, ::log, onCall = calls::act)
    /** 练习页上跟着用户的头动。变得很快，所以和日志一样不放进 [UiState] */
    val headLive: StateFlow<HeadLive> get() = head.live
    private val ble = adapter?.let { BleScanner(it, scope, ::log, diagnostics) }
    private val findSound = FindSound(app, prefs, scope, diagnostics, ::log)
    private val caseRinger = adapter?.let { CaseRinger(app, it, scope, ::log, diagnostics, prefs::lastCaseAddress, prefs::saveLastCaseAddress) }
    private val knownCase = MutableStateFlow<CaseIdentity?>(null)
    private val lastPlace = LastPlace(app, prefs, scope, ::log, diagnostics)
    private val batteryTime = MutableStateFlow<BatteryTime?>(null)
    private val batteryTimer = BatteryTimer(prefs::batteryUse, prefs::saveBatteryUse) { text, short ->
        log("预计可用：$text")
        short?.let(diagnostics::batteryTime)
    }
    private val usageStore = UsageStore(File(app.noBackupFilesDir, "usage_stats.txt"))
    private val usageTracker = UsageTracker(if (prefs.settings.value.usageAnalysis) usageStore.load() else emptyMap())
    private val usageWrites = Channel<() -> Unit>(Channel.UNLIMITED)
    private val clearingUsage = MutableStateFlow(false)
    private val _usage = MutableStateFlow(usageTracker.snapshot(LocalDate.now()))
    /** 使用分析快照。与日志一样不放进 [UiState]，采样时不触发主页、弹窗和通知重画 */
    val usage: StateFlow<UsageSnapshot> get() = _usage
    private val _posture = MutableStateFlow(PostureLive())
    val posture: StateFlow<PostureLive> get() = _posture
    private var postureJob: Job? = null

    private val base = combine(btOn, pairedName, systemBattery, linked, support) { on, paired, sys, link, (old, known, noLocation) ->
        UiState(bluetoothOn = on, pairedDevice = paired, systemBattery = sys, linked = link, oldSystem = old, knownLimited = known,
            locationOff = noLocation)
    }
    private val appUpdate = MutableStateFlow<AppUpdate.Result?>(null)
    private val checkingUpdate = MutableStateFlow(false)
    private var lastUpdateCheck = 0L
    private var updateJob: Job? = null
    // 等待代理期间，旧设备断开仍要继续挑选其他耳机。新请求、关蓝牙、忽略或重置时才取消。
    private val selection = HeadsetSelection(scope)
    private var audioRequest: Job? = null
    private var audioCheck: Job? = null
    private var checkAudioFor: String? = null
    private val find = combine(finding, caseRinger?.state ?: MutableStateFlow(CaseRing.Idle), knownCase, lastPlace.place, batteryTime) { f, ring, case, place, time ->
        UiState(finding = f, caseRing = ring, knownCase = case, place = place, batteryTime = time)
    }
    private val extra = combine(find, latestFirmware, prefs.settings, appUpdate, checkingUpdate) { f, fw, s, u, c ->
        f.copy(latestFirmware = fw, settings = s, appUpdate = u, checkingUpdate = c)
    }

    val state: StateFlow<UiState> = combine(
        base, ble?.status ?: MutableStateFlow(null), aap.state, extra,
    ) { base, b, a, e ->
        base.copy(ble = visibleBroadcast(b, base.linked, a.connection), aap = a, finding = e.finding, caseRing = e.caseRing,
            knownCase = e.knownCase, place = e.place, batteryTime = e.batteryTime, latestFirmware = e.latestFirmware, settings = e.settings,
            appUpdate = e.appUpdate, checkingUpdate = e.checkingUpdate)
    }
        .stateIn(scope, SharingStarted.Eagerly, UiState())

    private var started = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val on = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1) == BluetoothAdapter.STATE_ON
                    if (on != btOn.value) diagnostics.record(if (on) Event.BT_ON else Event.BT_OFF)
                    btOn.value = on
                    if (on) { syncScan(report = true); connect(0) } else {
                        selection.cancel()
                        cancelAudioRequests()
                        ble?.stop()
                        if (smartScan) ble?.clear()
                        stopFinding()
                        caseRinger?.stop()
                        caseRinger?.release()
                        aap.disconnect()
                    }
                }
                LocationManager.MODE_CHANGED_ACTION -> locationOn.value = readLocationOn()
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val d = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    if (d != null && d.address == currentDevice?.address) {
                        systemBattery.value = level.takeIf { it in 0..100 }
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val d = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    val cur = aap.state.value.connection
                    // 同一副耳机的低功耗（LE）链路断开不算：控制通道走的是经典蓝牙
                    val le = intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO) == BluetoothDevice.TRANSPORT_LE
                    if (d != null && !le && isAirPods(d)) {
                        popupShown = false
                        arrivalAddress = null
                    }
                    if (d != null && !le && d.address == currentDevice?.address) {
                        lastPlace.record(connected = false)
                        val waitingForAudio = audioRequest?.isActive == true
                        cancelAudioRequests()
                        linked.value = false
                        // 手动连接还在等音频时，取消后不会再有后续回调把「连接中」清掉。
                        if (waitingForAudio && cur is AapConnection.Connecting) aap.disconnect()
                        // 耳机已经离开手机：上一次的连接失败不再有意义，回到未连接
                        if (cur is AapConnection.Failed) aap.disconnect()
                        // 换通道的中途耳机走了：不取消的话会一直试着连它，界面停在「连接中」二十秒
                        if (cur is AapConnection.Connecting && aap.renewing) {
                            diagnostics.record(Event.ACL_DISCONNECTED)
                            log("${d.name} 在换通道时断开，不再继续")
                            aap.disconnect()
                        }
                    }
                    if (d != null && !le && cur is AapConnection.Connected && cur.address == d.address) {
                        diagnostics.record(Event.ACL_DISCONNECTED)
                        log("${d.name} 已断开")
                        stopFinding()
                        aap.disconnect()
                    }
                }
            }
        }
    }

    // 只取本应用上次退出的原因类别，不读取堆栈、描述、时间或系统日志。
    private var previousExit: String? = null

    init {
        scope.launch {
            previousExit = withContext(Dispatchers.IO) {
                runCatching {
                    app.getSystemService(ActivityManager::class.java)
                        .getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull()
                        ?.let { "${exitSummary(it.reason, it.status, it.description)} at ${stamp(it.timestamp)}" }
                }.getOrNull()
            }
            previousExit?.let(diagnostics::previousExit)
        }
        // 上次查到的新版本先显示出来，不用等这次联网；App 已经升上去了的话这里是 null
        prefs.cachedUpdate()?.let { (version, notes, url) ->
            appUpdate.value = AppUpdate.fromCache(version, notes, url, currentVersion())
        }
        scope.launch { watchConnection() }
        scope.launch { watchAudio() }
        scope.launch { watchFirmware() }
        scope.launch { rememberCase() }
        scope.launch { rememberCaseModel() }
        scope.launch { watchLowBattery() }
        scope.launch { watchBatteryTime() }
        scope.launch(Dispatchers.IO) {
            for (write in usageWrites) write()
        }
        // 启动时即清理过期记录，不依赖下一次佩戴。
        if (!prefs.settings.value.usageAnalysis) usageWrites.trySend { usageStore.clear() }
        scope.launch { watchUsage() }
        if (usage.value.days.values.any { it.posture.trackedSec > 0 }) prefs.showExistingPostureHistory()
        scope.launch { watchPostureWear() }
        scope.launch {
            while (true) {
                val now = java.time.ZonedDateTime.now()
                val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                delay(java.time.Duration.between(now, midnight).toMillis().coerceAtLeast(1))
                refreshUsageDate()
            }
        }
        scope.launch(mediaDispatcher) { reactions.watchEar(aap.state) }
        scope.launch(mediaDispatcher) { watchEvents() }
        scope.launch { watchFindVolume() }
        head.start(posture)
        calls.sync(prefs.settings.value.headGestures)
        scope.launch { BatteryWidget.watch(app, state, prefs) }
        scope.launch { oldSystem.collect { BatteryWidget.setModeWidgetAvailable(app, !it) } }
    }

    fun hasBluetoothPermission() =
        ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** 蓝牙权限到位后调用；重复调用没有副作用 */
    fun start() = start(connectImmediately = true)

    private fun start(connectImmediately: Boolean) {
        if (started || !hasBluetoothPermission()) return
        started = true
        diagnostics.record(Event.STARTUP)
        // "耳机已连接"的广播由清单里的 BluetoothReceiver 接收（App 没在运行时也能被叫醒）
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(LocationManager.MODE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        // 调试包可用 adb 直接给耳机写一个控制项，用来试还没做进界面的设置，见 docs/debug-testing.md
        if (BuildConfig.DEBUG) ContextCompat.registerReceiver(app, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == "${app.packageName}.DEBUG_CONNECT") {
                    // 不带参数：和界面上点连接一样；how=aap：跳过请系统连音频，直接拨控制通道（用来对比两种方式）
                    val direct = intent.getStringExtra("how") == "aap"
                    log("调试：主动连接${if (direct) "（直接拨控制通道）" else ""}")
                    connect(0, force = true, audioFirst = !direct)
                    return
                }
                if (intent.action == "${app.packageName}.DEBUG_HEAD") {
                    val shake = intent.getStringExtra("gesture") == "shake"
                    log("调试：当作认出了${if (shake) "摇头" else "点头"}")
                    head.onGesture(if (shake) HeadGesture.SHAKE else HeadGesture.NOD)
                    return
                }
                val id = intent.getIntExtra("id", -1)
                val value = intent.getIntExtra("value", -1)
                if (id !in 0..0xFF || value !in 0..0xFF) return
                log("调试：写控制 0x%02X = %d".format(id, value))
                aap.setControl(id, value, intent.getIntExtra("value2", 0))
            }
        }, IntentFilter("${app.packageName}.DEBUG_CONTROL").apply {
            addAction("${app.packageName}.DEBUG_CONNECT")
            addAction("${app.packageName}.DEBUG_HEAD")
        },
            ContextCompat.RECEIVER_EXPORTED)
        btOn.value = adapter?.isEnabled == true
        if (adapter?.isEnabled == true) {
            syncScan(report = true)
            if (connectImmediately) connect(0)
        } else {
            diagnostics.record(Event.BT_OFF)
            log("蓝牙未开启")
        }
    }

    /**
     * 按当前状态开始或停止 BLE 扫描。BLE 电量广播是可选的：没有权限就不扫，其他功能照常。
     * 没有精确定位权限时系统一条广播也不给，扫了只是白费电。
     * 电量优化（默认）：界面开着才扫。关掉它、或者在兼容模式下：蓝牙开着就一直扫。
     * @param report 没有权限时记一条诊断（只在启动和开蓝牙时记，免得每次进出界面都记）
     */
    private fun syncScan(report: Boolean = false) {
        val scanner = ble ?: return
        if (!started) return
        val smart = smartScan
        val granted = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_FINE_LOCATION)
            .all { ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED }
        if (!granted && report) diagnostics.record(Event.SCAN_PERMISSION_MISSING)
        when {
            !granted || !btOn.value -> scanner.stop()
            !smart || uiVisible -> scanner.start(smart)
            else -> scanner.stop()
        }
    }

    /** 电量优化的开关；马上按新的方式重新安排扫描 */
    fun setSmartScan(on: Boolean) {
        diagnostics.record(Event.SET_SMART_SCAN, if (on) 1 else 0)
        prefs.setSmartScan(on)
        syncScan()
    }

    fun setBatteryTime(on: Boolean) = prefs.setBatteryTime(on)

    fun setUsageAnalysis(on: Boolean) {
        if (on) prefs.setUsageAnalysis(true) else clearUsage(disable = true)
    }

    /** 摘戴只结束这一段采样。重新戴好后，如果主耳有匹配的校准结果就恢复间歇采样。 */
    private suspend fun watchPostureWear() {
        aap.state.map { it.postureKey() to it.ear }.distinctUntilChanged().collect { (key, _) ->
            if (posture.value.phase != PosturePhase.OFF) stopPosture()
            val settings = prefs.settings.value
            if (key == null || clearingUsage.value || !settings.usageAnalysis || !settings.postureEnabled) return@collect
            val detector = PostureDetector.restore(prefs.postureFrame(key)) ?: return@collect
            postureJob = scope.launch { trackPosture(detector) }
        }
    }

    fun setPosture(on: Boolean) {
        if (!on) {
            // 返回或切到后台只取消本次校准，不改变已开启的历史展示。
            if (!posture.value.preparing) prefs.setPostureEnabled(false)
            return stopPosture()
        }
        val settings = prefs.settings.value
        if (clearingUsage.value || !settings.usageAnalysis || posture.value.active) return
        val key = aap.state.value.postureKey()
        if (key == null) {
            if (settings.postureCalibrated || usage.value.days.values.any { it.posture.trackedSec > 0 }) {
                prefs.setPostureEnabled(true)
            }
            return
        }

        _posture.value = PostureLive(PosturePhase.CHECKING)
        log("姿态监测：检查耳机动作数据")
        postureJob = scope.launch {
            if (!checkPostureMotion(aap.motion)) {
                log("姿态监测：未收到连续有效的动作数据")
                return@launch stopPosture(PosturePhase.NO_DATA)
            }
            if (key != aap.state.value.postureKey()) return@launch stopPosture()
            if (!settings.postureEnabled) {
                PostureDetector.restore(prefs.postureFrame(key))?.let {
                    prefs.setPostureEnabled(true)
                    return@launch trackPosture(it)
                }
            }
            // 准备页不占用传感器。保持对连接和佩戴状态的监听，点开始后再建立平视基准。
            _posture.value = PostureLive(PosturePhase.READY)
            log("姿态监测：动作数据可用，等待开始校准")
            posture.first { it.phase == PosturePhase.LEVEL }
            val detector = PostureDetector()
            log("姿态监测：开始校准")
            var stepStarted = SystemClock.elapsedRealtime()
            var lastSample = stepStarted
            val calibrationTimeout = launch {
                while (true) {
                    delay(1_000L)
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastSample >= 7_000L) return@launch stopPosture(PosturePhase.NO_DATA)
                    if (now - stepStarted >= 30_000L) return@launch stopPosture(PosturePhase.RETRY)
                }
            }
            aap.motion.first { sample ->
                lastSample = SystemClock.elapsedRealtime()
                detector.add(sample)
                if (detector.live.phase != posture.value.phase) {
                    stepStarted = lastSample
                    when (detector.live.phase) {
                        PosturePhase.BOW -> log("姿态监测：等待低头")
                        PosturePhase.LEFT -> log("姿态监测：等待向左歪头")
                        PosturePhase.TRACKING -> log("姿态监测：校准完成，开始间歇采样")
                        else -> Unit
                    }
                }
                _posture.value = detector.live
                !detector.live.calibrating
            }
            calibrationTimeout.cancel()
            if (!detector.live.active) return@launch stopPosture(detector.live.phase)
            if (key != aap.state.value.postureKey()) return@launch stopPosture()
            prefs.savePostureFrame(key, detector.calibration())
            trackPosture(detector)
        }
    }

    private suspend fun trackPosture(detector: PostureDetector) {
        _posture.value = detector.live
        val reason = samplePosture(detector, aap.motion, SystemClock::elapsedRealtime, { _posture.value = it }) { delta ->
            val date = LocalDate.now()
            usageTracker.recordPosture(date, delta)
            _usage.value = usageTracker.snapshot(date)
            if (delta.longDown > 0 || delta.longTilt > 0) {
                saveUsage(usage.value)
                Notifications.showPosture(app, state.value, delta)
            }
        }
        stopPosture(reason)
    }

    fun calibratePosture() {
        if (posture.value.phase == PosturePhase.READY) _posture.value = PostureLive(PosturePhase.LEVEL)
    }

    private fun stopPosture(reason: PosturePhase = PosturePhase.OFF) {
        postureJob?.cancel()
        postureJob = null
        if (posture.value.active) {
            if (posture.value.phase == PosturePhase.TRACKING) {
                _usage.value = usageTracker.snapshot(LocalDate.now())
                saveUsage(usage.value)
            }
            log("姿态监测：已停止")
        }
        _posture.value = PostureLive(reason)
        Notifications.cancelPosture(app)
    }

    private fun saveUsage(snapshot: UsageSnapshot) {
        if (!clearingUsage.value && prefs.settings.value.usageAnalysis) {
            usageWrites.trySend { usageStore.save(snapshot.days, snapshot.today) }
        }
    }

    private fun refreshUsageDate() {
        val today = LocalDate.now()
        if (_usage.value.today == today) return
        _usage.value = usageTracker.snapshot(today)
        saveUsage(_usage.value)
    }

    /** 与保存共用一个先进先出队列，清除期间暂停采样，删除成功后才更新界面。 */
    fun clearUsage(disable: Boolean = false) {
        if (!clearingUsage.compareAndSet(false, true)) return
        stopPosture()
        usageWrites.trySend {
            val deleted = usageStore.clear()
            scope.launch {
                if (deleted) {
                    prefs.clearPosture()
                    if (disable) prefs.setUsageAnalysis(false)
                    usageTracker.clear()
                    _usage.value = usageTracker.snapshot(LocalDate.now())
                } else {
                    android.widget.Toast.makeText(app, R.string.usage_clear_failed, android.widget.Toast.LENGTH_LONG).show()
                }
                clearingUsage.value = false
            }
        }
    }

    private fun currentVersion() =
        runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull().orEmpty()

    /**
     * 系统广播：有蓝牙设备连上了。
     * @return 是不是 AirPods（是的话调用方可以趁系统给的后台启动窗口拉起前台服务）
     */
    fun onDeviceConnected(d: BluetoothDevice): Boolean {
        if (!hasBluetoothPermission() || !isAirPods(d)) return false
        lastPlace.record(connected = true)
        // 同一次连接可能从两条路报进来（连接广播和伴生设备），后到的那条不再重复连
        val now = SystemClock.elapsedRealtime()
        if (sameArrival(arrivalAddress, arrivalAt, d.address, now)) return true
        arrivalAddress = d.address
        arrivalAt = now
        drops = 0
        // 冷启动时也只走下面等待链路加密的连接，避免 start() 抢先发起一次。
        diagnostics.record(Event.ACL_CONNECTED)
        lastPopupResult = null
        start(connectImmediately = false)
        log("检测到 ${d.name} 已连接，链路加密后连接控制通道（最多等 ${READY_MAX_MS} 毫秒）")
        // 弹窗不等控制通道：耳机一连上手机就弹，电量读到后再填进去
        pairedName.value = displayName(d.name)
        if (!popupShown && !uiVisible && prefs.settings.value.connectPopup && !aap.isConnected) popupShown = tryPopup()
        // 耳机刚连上时链路还没加密，这时去连控制通道会和耳机自己发起的加密撞车。
        // 加密一般几百毫秒就好，好了就连。等满 [READY_MAX_MS] 还没好也去连：耳机自己连过来时，
        // 有时接通后就停在那里，既不加密也不连音频，要手机这边先动，它才继续
        connect(delayMs = READY_MAX_MS, force = true, target = d, ready = { isDeviceEncrypted(d) })
        return true
    }

    /**
     * 伴生设备（见 AutoWake）：系统说登记过的这副耳机出现了。
     * @return 耳机确实连着手机，调用方可以拉起常驻通知的服务
     */
    fun onCompanionAppeared(address: String): Boolean {
        if (!hasBluetoothPermission()) return false
        val d = runCatching { adapter?.getRemoteDevice(address.uppercase()) }.getOrNull() ?: return false
        // 读得到连接状态时以它为准：系统在收到耳机的低功耗广播时也会报「出现」
        if (deviceLink(d) == false) return false
        diagnostics.record(Event.COMPANION_APPEARED)
        // 刚打开开关时耳机本来就连着，系统会马上报一次：已经在连或连着这一副就不用再来一遍
        val cur = aap.state.value.connection
        if (d.address == currentDevice?.address && (cur is AapConnection.Connected || cur is AapConnection.Connecting)) return true
        return onDeviceConnected(d)
    }

    /**
     * 伴生设备：系统重新绑定了服务但没有报「出现」，也就是耳机还连着时进程被杀后又被拉起来。
     * 这不是一次新的连接，悄悄把控制通道接回去，不弹窗。
     * @return 耳机确实连着手机
     */
    suspend fun onCompanionRebound(): Boolean {
        if (!hasBluetoothPermission()) return false
        diagnostics.record(Event.COMPANION_REBOUND)
        popupShown = true
        if (!started) start() else if (aap.state.value.connection is AapConnection.Idle) connect(0)
        return selection.awaitLinked {
            hasBluetoothPermission() && btOn.value && currentDevice?.let { deviceLink(it) ?: linked.value } == true
        }
    }

    /** 「关联启动」登记的是哪一副：当前这副，没有的话取第一副已配对的 AirPods。要有蓝牙权限 */
    fun wakeTarget(): String? {
        if (!hasBluetoothPermission()) return null
        return currentDevice?.address
            ?: runCatching { adapter?.bondedDevices.orEmpty().firstOrNull(::isAirPods)?.address }.getOrNull()
    }

    fun autoWakeChanged(on: Boolean) = diagnostics.record(Event.SET_AUTO_WAKE, if (on) 1 else 0)

    /** 耳机此刻是不是还连着手机（和控制通道通不通无关）。要在主线程调用 */
    fun isHeadsetLinked(): Boolean = currentDevice?.let(::deviceLink) == true

    /** 界面回到前台：如果耳机连着但常驻通知的服务没在跑（比如之前从后台启动被系统拒绝），补起来 */
    fun onUiVisible() {
        uiVisible = true
        refreshUsageDate()
        locationOn.value = readLocationOn()
        // 系统设置里刚配对，或切到后台时漏收了连接广播。首次启动由 start() 处理。
        if (!hasBluetoothPermission()) {
            diagnostics.record(Event.CONNECT_PERMISSION_MISSING)
        } else if (started && aap.state.value.connection.let { it is AapConnection.Idle || (it is AapConnection.Failed && it.taken) }) {
            // 控制权让给别的程序后，用户又打开了这个应用：接回来，和点「重试」一样
            diagnostics.record(Event.FOREGROUND_CHECK)
            connect(0, byUser = true)
        } else if (started) {
            // 切到后台时可能漏掉断开广播：回来时核对一次，免得还显示上次的状态
            linked.value = currentDevice?.let(::deviceLink)
            if (linked.value == false && aap.state.value.connection is AapConnection.Failed) aap.disconnect()
        }
        if (aap.isConnected && prefs.settings.value.batteryNotification) PodsService.start(app, ::log)
        // 打开界面时顺便看一眼有没有新版本，半天最多一次。
        // 这次进程里查过（不管成没成）按开机时长算；进程重启后按上次查成功时存下来的时间算
        val checkedHere = lastUpdateCheck != 0L && SystemClock.elapsedRealtime() - lastUpdateCheck <= UPDATE_CHECK_MS
        if (!checkedHere && !AppUpdate.isFresh(System.currentTimeMillis(), prefs.updateCheckedAt(), UPDATE_CHECK_MS)) {
            checkAppUpdate(silent = true)
        }
    }

    /** 自动检查期间手动点检查，复用同一个请求。 */
    fun checkAppUpdate(silent: Boolean = false) {
        if (checkingUpdate.value) return
        lastUpdateCheck = SystemClock.elapsedRealtime()
        if (!silent) {
            checkingUpdate.value = true
            diagnostics.record(Event.UPDATE_CHECK)
        }
        if (updateJob?.isActive == true) return
        updateJob = scope.launch {
            val r = AppUpdate.check(currentVersion())
            // 查成功了才记时间和结果：下次启动不用马上再查，查到的新版本也能直接显示
            val now = System.currentTimeMillis()
            when (r) {
                is AppUpdate.Result.Available -> prefs.saveUpdateCheck(now, r.version, r.notes, r.downloadUrl)
                is AppUpdate.Result.UpToDate -> prefs.saveUpdateCheck(now, r.latest)
                AppUpdate.Result.NoRelease -> prefs.saveUpdateCheck(now, null)
                is AppUpdate.Result.Failed -> Unit
            }
            val manual = checkingUpdate.value
            if (manual) when (r) {
                is AppUpdate.Result.Available -> diagnostics.record(Event.UPDATE_AVAILABLE)
                is AppUpdate.Result.UpToDate -> diagnostics.record(Event.UP_TO_DATE)
                AppUpdate.Result.NoRelease -> diagnostics.record(Event.NO_RELEASE)
                is AppUpdate.Result.Failed -> when (r.reason) {
                    AppUpdate.Failure.HTTP -> diagnostics.record(Event.UPDATE_HTTP, r.code)
                    AppUpdate.Failure.NETWORK -> diagnostics.record(Event.UPDATE_NETWORK)
                    AppUpdate.Failure.RATE_LIMITED -> diagnostics.record(Event.UPDATE_RATE_LIMITED)
                }
            }
            appUpdate.value = AppUpdate.visibleResult(appUpdate.value, r, silent = !manual)
            checkingUpdate.value = false
        }
    }

    /** 界面上手动点的连接：即使系统说耳机没连着也试一次 */
    fun connect(action: ConnectAction) {
        diagnostics.record(action)
        drops = 0
        connect(0, force = true, byUser = true)
    }

    /** @param target 指定要连哪一副（来自系统广播）；不指定就从已配对的 AirPods 里挑 */
    private fun connect(
        delayMs: Long, force: Boolean = false, target: BluetoothDevice? = null, ready: (() -> Boolean?)? = null,
        audioFirst: Boolean = true, byUser: Boolean = false,
    ) {
        if (!hasBluetoothPermission()) return diagnostics.record(Event.CONNECT_PERMISSION_MISSING)
        val a = adapter ?: return log("本机没有蓝牙")
        if (!a.isEnabled) {
            diagnostics.record(Event.BT_OFF)
            return log("蓝牙未开启")
        }
        if (selection.shouldReuse(target != null, force)) return
        diagnostics.record(Event.A2DP_STATE, audioProfileState())
        val paired = runCatching { a.bondedDevices }.getOrNull()
            ?: return diagnostics.record(Event.PAIRING_QUERY_FAILED)
        val candidates = paired.mapNotNull { device ->
            matchAirPods(device)?.let { device to it }
        }.toMap()
        diagnostics.record(Event.PAIRED_MATCHES, candidates.size)
        if (target != null && target !in candidates) {
            diagnostics.record(Event.TARGET_NOT_PAIRED)
            // 广播早于配对列表刷新时，不要把强制连接误发给另一副耳机。
            if (candidates.isNotEmpty()) return
        }
        fun noCandidates() {
            selection.cancel()
            cancelAudioRequests()
            diagnostics.forgetHeadset()
            currentDevice = null
            knownCase.value = null
            systemBattery.value = null
            pairedName.value = null
            linked.value = null
            if (smartScan) ble?.clear()
            log("没有找到已配对的 AirPods，请先在系统蓝牙设置里配对")
        }
        if (candidates.isEmpty()) return noCandidates()

        fun connectSelected(device: BluetoothDevice, link: Boolean?, count: Int) {
            diagnostics.record(candidates.getValue(device))
            pairedName.value = displayName(device.name)
            val newLink = currentDevice != device || linked.value != true
            if (currentDevice != null && currentDevice != device) {
                cancelAudioRequests()
                diagnostics.record(Event.TARGET_CHANGED)
                // 换了一副耳机：之前收到的广播读数不能算到新的这副头上
                if (smartScan) ble?.clear()
            }
            currentDevice = device
            knownCase.value = prefs.caseIdentity(device.address)
            systemBattery.value = readSystemBattery(device)
            linked.value = link
            diagnostics.record(when (link) {
                true -> Event.LINK_UP
                false -> Event.LINK_DOWN
                null -> Event.LINK_UNKNOWN
            })
            // 隐藏接口不可用时不等同于断开。只有一副候选时允许尝试控制通道。
            if (!shouldConnect(link, count, force)) {
                diagnostics.record(Event.CONNECT_SKIPPED)
                // 耳机没连着手机时硬连只会失败；等系统的"已连接"广播再接控制通道
                log("${device.name} 已配对但当前未连接（打开耳机盒或戴上耳机）")
                aap.disconnect()
                return
            }
            if (simulateOldSystem) return aap.markUnavailable()
            // 只对新到的耳机或用户主动发起的连接核对一次。控制通道自己恢复时不干预媒体音频。
            if (force && audioFirst && (target == null || newLink)) {
                cancelAudioRequests()
                checkAudioFor = device.address
                checkAudioIfReady()
            }
            // 手动连接、而系统明确说耳机没连着：先请系统把音频连上，控制通道等它连好再接
            if (force && audioFirst && target == null && link == false) {
                return requestAudio(a, device) { aap.connect(a, device, delayMs, byUser, ready) }
            }
            aap.connect(a, device, delayMs, byUser, ready)
        }

        selection.select(candidates.keys, target, force, direct = { device ->
            connectSelected(device, deviceLink(device), candidates.size)
        }) {
            val options = withAudioProxy(a) { proxy ->
                if (!hasBluetoothPermission() || !a.isEnabled) return@select
                withContext(Dispatchers.IO) {
                    recheckPaired(candidates.keys, { a.bondedDevices }) { device ->
                        diagnostics.record(Event.PAIRING_RECHECK)
                        runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrNull()
                    }?.map { device ->
                        val audio = runCatching { proxy?.getConnectionState(device) }.getOrNull()
                        val playing = runCatching { (proxy as? BluetoothA2dp)?.isA2dpPlaying(device) }.getOrNull()
                        HeadsetOption(device, deviceLink(device), audio, playing)
                    }
                }
            }
            if (!hasBluetoothPermission() || !a.isEnabled) return@select
            if (options == null) return@select diagnostics.record(Event.PAIRING_QUERY_FAILED)
            val best = selectHeadset(options, currentDevice) ?: run {
                diagnostics.record(Event.CONNECT_SKIPPED)
                noCandidates()
                return@select
            }
            diagnostics.record(Event.CANDIDATES_LINKED, options.count { it.linked == true })
            diagnostics.record(Event.CANDIDATES_AUDIO, options.count { it.hasAudio })
            diagnostics.record(Event.SELECTED_A2DP, best.audio ?: -1)
            diagnostics.record(Event.SELECTED_PLAYING, best.playing?.let { if (it) 1 else 0 } ?: -1)
            connectSelected(best.device, best.effectiveLink, options.size)
        }
    }

    /**
     * 耳机没连着手机时主动去连。耳机出盒后常常不会自己连回手机；只拨控制通道的话，耳机要过二十多秒才把音频连上来，
     * 这段时间界面显示已连接却没有声音，也读不到模式。请系统连音频则一两秒就好，通话通道系统会自己跟着连。
     * 用的是隐藏接口：被系统拦掉，或者请求了却没连上，就走 [fallback] 直接拨控制通道，和以前一样。
     */
    private fun requestAudio(a: BluetoothAdapter, device: BluetoothDevice, fallback: () -> Unit) {
        // 这是一次新的连接：不要因为几秒前刚连过同一副耳机，就把接下来的「已连接」当成重复的丢掉
        arrivalAddress = null
        aap.markConnecting(device)
        audioRequest = scope.launch {
            var accepted = false
            val up = withAudioProxy(a) { proxy ->
                accepted = proxy != null && askAudio(proxy, device)
                diagnostics.record(Event.AUDIO_REQUEST, if (accepted) 1 else 0)
                if (accepted) log("请系统连接 ${device.name} 的音频")
                // 控制通道只需要链路，音频有没有跟上由 watchAudio 再核对
                proxy != null && accepted && awaitAudio(proxy, device, linkCounts = true)
            }
            if (!btOn.value || currentDevice != device || !hasBluetoothPermission() || !a.isEnabled) return@launch
            audioRequest = null
            if (up) {
                diagnostics.record(Event.AUDIO_LINK_UP)
                // 系统的「已连接」广播通常已经先到了；这里再报一次，重复的会被忽略
                onDeviceConnected(device)
            } else {
                log(if (accepted) "系统没能连上音频，改为直接连控制通道" else "系统不接受应用请求音频连接，直接连控制通道")
                fallback()
            }
        }
    }

    /** 请系统连这副耳机的音频（隐藏接口）。@return 系统接没接这次请求 */
    private fun askAudio(proxy: BluetoothProfile, device: BluetoothDevice): Boolean = runCatching {
        proxy.javaClass.getMethod("connect", BluetoothDevice::class.java).invoke(proxy, device) as? Boolean
    }.getOrNull() == true

    /** 请求发出后等音频连上。@param linkCounts 耳机连上手机（链路起来）就算数，不等音频本身 */
    private suspend fun awaitAudio(proxy: BluetoothProfile, device: BluetoothDevice, linkCounts: Boolean): Boolean {
        var connecting = false
        var waited = 0L
        while (waited < AUDIO_WAIT_MS) {
            val state = runCatching { proxy.getConnectionState(device) }.getOrNull()
            if (state == BluetoothProfile.STATE_CONNECTED || (linkCounts && deviceLink(device) == true)) return true
            if (state == BluetoothProfile.STATE_CONNECTING) connecting = true
            // 连过又掉回未连接是没连上；一直没开始连是系统没理这次请求
            else if (connecting || waited >= AUDIO_START_MS) return false
            delay(AUDIO_POLL_MS)
            waited += AUDIO_POLL_MS
        }
        return false
    }

    private fun cancelAudioRequests() {
        audioRequest?.cancel()
        audioCheck?.cancel()
        checkAudioFor = null
    }

    private suspend fun watchAudio() {
        aap.state.map { it.connection }.distinctUntilChanged().collect { connection ->
            if (connection !is AapConnection.Connected) audioCheck?.cancel()
            if (connection is AapConnection.Failed) checkAudioFor = null
            if (connection is AapConnection.Connected) checkAudioIfReady()
        }
    }

    /** 手动重试时控制通道可能已经连着，不一定会再收到一次连接事件。 */
    private fun checkAudioIfReady() {
        val connection = aap.state.value.connection as? AapConnection.Connected ?: return
        if (connection.address != checkAudioFor) return
        checkAudioFor = null
        audioCheck = scope.launch {
            delay(AUDIO_CHECK_MS)
            if (aap.state.value.connection === connection) ensureAudio(connection.address)
        }
    }

    private suspend fun ensureAudio(address: String) {
        if (!hasBluetoothPermission()) return
        val a = adapter ?: return
        val device = currentDevice?.takeIf { it.address == address } ?: return
        withAudioProxy(a) { proxy ->
            val state = runCatching { proxy?.getConnectionState(device) }.getOrNull()
            diagnostics.record(Event.AUDIO_CHECK, state ?: -1)
            if (proxy == null || !audioMissing(state)) return log("核对音频：" + when (state) {
                BluetoothProfile.STATE_CONNECTED -> "已连上"
                null -> "读不到状态"
                else -> "正在连接或断开"
            })
            val accepted = askAudio(proxy, device)
            diagnostics.record(Event.AUDIO_REQUEST, if (accepted) 1 else 0)
            if (!accepted) return log("${device.name} 已连接但音频没连上，系统不接受应用请求音频连接")
            log("${device.name} 已连接但音频没连上，请系统连接音频")
            if (awaitAudio(proxy, device, linkCounts = false)) {
                diagnostics.record(Event.AUDIO_LINK_UP)
                log("音频已连上")
            } else {
                diagnostics.record(Event.AUDIO_TIMEOUT)
                log("系统没能连上音频")
            }
        }
    }

    /** 请求被替换、轮询被取消或等待代理超时时，也要归还已经拿到的代理。 */
    private suspend inline fun <T> withAudioProxy(a: BluetoothAdapter, block: (BluetoothProfile?) -> T): T {
        var acquired: BluetoothProfile? = null
        try {
            val proxy = withTimeoutOrNull(AUDIO_PROXY_MS) { a2dpProxy(a).also { acquired = it } }
            return block(proxy)
        } finally {
            acquired?.let { runCatching { a.closeProfileProxy(BluetoothProfile.A2DP, it) } }
        }
    }

    private suspend fun a2dpProxy(a: BluetoothAdapter): BluetoothProfile? = suspendCancellableCoroutine { cont ->
        val asked = runCatching {
            a.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (cont.isActive) {
                        cont.resume(proxy) { _, unused, _ -> runCatching { a.closeProfileProxy(profile, unused) } }
                    } else runCatching { a.closeProfileProxy(profile, proxy) }
                }
                override fun onServiceDisconnected(profile: Int) {}
            }, BluetoothProfile.A2DP)
        }.getOrDefault(false)
        if (!asked && cont.isActive) cont.resume(null)
    }

    fun setListeningMode(shown: ListeningMode?, target: ListeningMode, pending: ListeningMode?) {
        diagnostics.modeTap(shown, target, pending)
        aap.setListeningMode(target)
    }
    fun onModeShown(mode: ListeningMode) = diagnostics.record(Event.MODE_SHOWN, mode.code)
    fun onIgnoredModeTap(mode: ListeningMode, busy: Boolean) =
        diagnostics.record(if (busy) Event.MODE_TAP_BUSY else Event.MODE_TAP_SELECTED, mode.code)

    /** 桌面小组件上点了模式：和主页的模式条同一套规则，正在显示的就是它时不再发给耳机 */
    fun widgetModeTap(target: ListeningMode) {
        val pending = state.value.aap.pendingMode?.mode
        val shown = pending ?: state.value.aap.reportedMode
        log("小组件：切换到 $target")
        if (target == shown) onIgnoredModeTap(target, pending != null) else setListeningMode(shown, target, pending)
    }

    fun setControl(id: Int, value: Int, value2: Int = 0) = aap.setControl(id, value, value2)
    fun setEq(low: Int, mid: Int, high: Int) = aap.setEq(low, mid, high)

    /** 改名：同时写进耳机和手机系统蓝牙里的别名 */
    fun rename(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        aap.rename(n)
        runCatching { currentDevice?.setAlias(n) }.onFailure {
            diagnostics.record(Event.ALIAS_FAILED)
            log("设置系统别名失败: $it")
        }
        pairedName.value = n
        log("已改名为 $n")
    }

    /** @return false 表示没找到可以出声的蓝牙耳机 */
    fun startFinding(): Boolean {
        diagnostics.record(Event.FIND_REQUEST)
        val result = runCatching { currentDevice?.address?.let { findSound.start(it, loud = !worn(aap.state.value.ear)) } ?: false }.onFailure { log("播放查找提示音失败: $it") }
        val ok = result.getOrDefault(false)
        diagnostics.record(when {
            ok -> Event.FIND_STARTED
            result.isFailure -> Event.FIND_FAILED
            else -> Event.FIND_NO_OUTPUT
        })
        finding.value = ok
        log(if (ok) "开始播放查找提示音" else "没有可用的蓝牙音频输出，无法播放查找提示音")
        return ok
    }

    fun stopFinding() {
        if (!finding.value) return
        findSound.stop()
        diagnostics.record(Event.FIND_STOPPED)
        log("停止播放查找提示音")
        finding.value = false
    }

    /** 现在就能看出来没法让充电盒响的原因 */
    private fun caseRingBlocked(): CaseRing.Reason? {
        fun granted(name: String) = ContextCompat.checkSelfPermission(app, name) == PackageManager.PERMISSION_GRANTED
        return when {
            !btOn.value -> CaseRing.Reason.BLUETOOTH_OFF
            !hasBluetoothPermission() || !granted(Manifest.permission.BLUETOOTH_SCAN) || !LastPlace.hasForeground(app) -> CaseRing.Reason.NO_PERMISSION
            // 定位服务关着时系统不给扫描结果
            !readLocationOn() -> CaseRing.Reason.LOCATION_OFF
            else -> null
        }
    }

    /** 让充电盒响铃；耳机连没连着手机都可以 */
    fun startCaseRing() {
        caseRinger?.start(knownCase.value, caseRingBlocked())
    }

    /** 「查找」页开着时先把充电盒连好，点响铃马上就响 */
    fun prepareCaseRing(on: Boolean) {
        if (!on) caseRinger?.release() else if (caseRingBlocked() == null) caseRinger?.prepare(knownCase.value)
    }

    fun stopCaseRing() {
        caseRinger?.stop()
    }

    fun setRecordPlace(on: Boolean) {
        diagnostics.record(Event.SET_PLACE, if (on) 1 else 0)
        prefs.setRecordPlace(on)
        // 关掉就把记下的也删掉。打开时耳机正连着，先记一次，不用等到下次连接或断开才看得到
        if (!on) lastPlace.clear() else if (isHeadsetLinked()) lastPlace.record(connected = true)
    }

    fun resolvePlaceName() = lastPlace.resolveName()

    /** 系统广播：有蓝牙设备断开了。返回还没做完的定位任务，调用方等它做完再放系统回收进程 */
    fun onDeviceDisconnected(d: BluetoothDevice): Job? =
        if (hasBluetoothPermission() && isAirPods(d)) lastPlace.record(connected = false) else null

    /** 只在后台借用已经运行的电量服务，不为定位单独启动服务。 */
    internal suspend fun awaitDisconnectPlace() {
        if (!uiVisible && prefs.settings.value.recordPlace && LastPlace.canRecord(app)) lastPlace.awaitDisconnect()
    }

    fun clearLogs() {
        logBuffer.clear()
        diagnostics.clear()
        history.clear()
    }

    fun feedbackSnapshot(): DiagnosticSnapshot {
        val permission = hasBluetoothPermission()
        val version = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})"
        val state = aap.state.value
        val settings = prefs.settings.value
        val broadcast = ble?.status?.value
        fun granted(name: String) = ContextCompat.checkSelfPermission(app, name) == PackageManager.PERMISSION_GRANTED
        fun status(check: () -> Boolean?) = runCatching(check).getOrNull()?.toString() ?: "?"
        return DiagnosticSnapshot(
            deviceSummary(
                version, "${Build.MANUFACTURER} ${Build.MODEL}", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                Build.VERSION.INCREMENTAL, permission, btOn.value, currentDevice != null,
                if (permission) currentDevice?.let(::deviceLink) else null, state,
                if (permission) audioProfileState() else null, diagnostics.lastHeadset(),
            ) + buildString {
                appendLine()
                previousExit?.let { appendLine("Previous app exit (system)=$it") }
                append("BLE scanPermission=${granted(Manifest.permission.BLUETOOTH_SCAN)}")
                appendLine(" finePermission=${granted(Manifest.permission.ACCESS_FINE_LOCATION)} location=${locationOn.value} available=${broadcast != null}")
                // available 是扫描收没收到广播，sources 是界面实际用了哪一个，两者可以不同
                val shown = visibleBroadcast(broadcast, linked.value, state.connection)
                appendLine("Battery sources L/R/C=${batterySources(state.battery, shown)} system=${systemBattery.value ?: "?"}")
                if (this@PodsRepository.state.value.limited) appendLine("Limited mode=true")
                appendLine(settings.settingsSummary(smartScan, prefs.widgetGlass()))
                appendLine("App language=${feedbackLanguage()} compatScan=${oldSystem.value} posturePhase=${posture.value.phase}")
                append("System overlay=${status { ConnectPopup.canShow(app) }} notifications=${status { Notifications.canPost(app) }}")
                append(" batteryExempt=${status { KeepAlive.isIgnoringBatteryOptimizations(app) }} autoStart=${status { KeepAlive.isAutoStartAllowed(app) }}")
                append(" autoWake=${status { wakeTarget()?.let { AutoWake.isOn(app, it) } }}")
                append(" backgroundRestricted=${status { app.getSystemService(ActivityManager::class.java).isBackgroundRestricted }}")
                append(" powerSave=${status { app.getSystemService(PowerManager::class.java).isPowerSaveMode }}")
                append(" placePermission=${status { LastPlace.canRecord(app) }} callPermission=${status { CallControl.hasPermission(app) }}")
                if (KeepAlive.isXiaomi) {
                    append(" fastConnect=${status { KeepAlive.isFastConnectOn(app) }}")
                    append(" shortcut=${status { KeepAlive.isShortcutAllowed(app) }}")
                }
                diagnostics.totals()?.let { append("\nSince app start: $it") }
            },
            history.report(diagnostics.snapshot(state.connection is AapConnection.Connected && state.needsModeRetry())),
        )
    }

    private fun feedbackLanguage(): String {
        if (Build.VERSION.SDK_INT < 33) return "system"
        return runCatching {
            val locales = app.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) "system" else locales[0].language.takeIf { it == "zh" || it == "en" }
        }.getOrNull() ?: "?"
    }

    // 系统音频状态覆盖所有已连接设备，只作对照，不能据此选择耳机。
    private fun audioProfileState() = runCatching {
        adapter?.getProfileConnectionState(BluetoothProfile.A2DP)
    }.getOrNull() ?: -1

    fun setBatteryNotification(on: Boolean) {
        diagnostics.record(Event.SET_NOTIFICATION, if (on) 1 else 0)
        prefs.setBatteryNotification(on)
        if (on && aap.isConnected) PodsService.start(app, ::log)
    }

    /** 恢复初始状态：清空 App 的全部数据和权限，系统随后会把 App 关掉 */
    fun resetApp() {
        selection.cancel()
        cancelAudioRequests()
        aap.disconnect()
        app.getSystemService(ActivityManager::class.java).clearApplicationUserData()
    }

    fun setConnectPopup(on: Boolean) {
        diagnostics.record(Event.SET_POPUP, if (on) 1 else 0)
        prefs.setConnectPopup(on)
    }
    fun setLowBatteryAlert(on: Boolean) {
        diagnostics.record(Event.SET_LOW_BATTERY, if (on) 1 else 0)
        prefs.setLowBatteryAlert(on)
    }
    fun setDebug(on: Boolean) = prefs.setDebug(on)
    fun setHideRecents(on: Boolean) = prefs.setHideRecents(on)

    fun setHomeLayout(layout: HomeLayout) = prefs.setHomeLayout(layout)
    fun setHomeItemVisible(item: HomeItem, visible: Boolean) = prefs.setHomeItemVisible(item, visible)
    fun moveHomeItem(item: HomeItem, toIndex: Int) = prefs.moveHomeItem(item, toIndex)
    fun resetHomeItems() = prefs.resetHomeItems()
    fun setThemeMode(mode: ThemeMode) = prefs.setThemeMode(mode)

    /** 调用前要先拿到 [CallControl.PERMISSIONS] */
    fun setHeadGestures(on: Boolean) {
        diagnostics.record(Event.SET_HEAD, if (on) 1 else 0)
        prefs.setHeadGestures(on)
        calls.sync(on)
    }

    fun practiceHead(on: Boolean) = head.setPractice(on)
    fun headLearned() = prefs.setHeadLearned()

    // 状态刷新时可能反复重试，仅记录结果变化。
    private var lastPopupResult: Event? = null
    private fun tryPopup(): Boolean {
        val result = ConnectPopup.show(app, ::log)
        if (lastPopupResult != result) diagnostics.record(result)
        lastPopupResult = result
        return result == Event.POPUP_SHOWN
    }

    /** 连上耳机：启动常驻通知；拿到电量后弹一次"已连接" */
    private suspend fun watchConnection() {
        var wasConnected = false
        var wasLimited = false
        var announced = false
        var notificationBlocked = false
        var connectedAt = 0L
        var gotData = false
        var renewing = false
        state.collect { s ->
            val connected = s.aap.connection is AapConnection.Connected
            val limited = s.limited
            if (connected && !wasConnected) {
                connectedAt = SystemClock.elapsedRealtime()
                gotData = false
            }
            if (connected && !gotData && (s.aap.battery != null || s.aap.info != null)) {
                gotData = true
                drops = 0
            }
            if (connected != wasConnected || limited != wasLimited) {
                // 电量优化按每次连接判断收不收得到广播；上次放弃过的话，这里重新开始。
                // 兼容模式下收不到广播会换成批量扫描
                ble?.setHeadsetConnected(connected || limited, limited)
                if (smartScan) syncScan()
            }
            // 记住这个系统版本打不开控制通道；系统升级后指纹会变，自动重新判断
            if (s.oldSystem && s.linked == true && s.aap.connection is AapConnection.Failed && !knownLimited.value) {
                prefs.setLimitedBuild(Build.FINGERPRINT)
                knownLimited.value = true
            }
            if (connected && gotData && oldSystem.value && !simulateOldSystem) {
                // 连上并且收到了耳机的数据，说明这个系统版本没有问题
                prefs.setWorkedBuild(Build.FINGERPRINT)
                prefs.setLimitedBuild(null)
                knownLimited.value = false
                oldSystem.value = false
                // 不再是兼容模式，电量优化开始起作用。电量已经由控制通道给了，之前扫到的读数不留
                if (smartScan) {
                    ble?.clear()
                    syncScan()
                }
            }
            if (limited && !wasLimited) {
                diagnostics.record(Event.LIMITED_MODE)
                log("这个系统版本打不开控制通道：进入兼容模式，只显示电量")
                if (s.locationOff) diagnostics.record(Event.LOCATION_OFF)
                if (s.settings.batteryNotification) PodsService.start(app, ::log)
            }
            wasLimited = limited
            if (connected && !wasConnected) {
                announced = false
                notificationBlocked = false
                if (s.settings.batteryNotification) PodsService.start(app, ::log)
            }
            if (connected && !announced && s.aap.battery != null) {
                // 界面开着、或者用户关了提示：这次连接不用再弹。
                // 优先弹底部卡片；没有悬浮窗权限就发横幅通知；两样都不行则下次有机会再试
                announced = when {
                    popupShown -> true
                    uiVisible || !s.settings.connectPopup -> {
                        diagnostics.record(if (uiVisible) Event.POPUP_FOREGROUND else Event.POPUP_DISABLED)
                        true
                    }
                    tryPopup() -> true
                    else -> {
                        val posted = Notifications.showConnected(app, s, ::log)
                        if (posted || !notificationBlocked) {
                            diagnostics.record(if (posted) Event.CONNECT_NOTIFIED else Event.NOTIFICATION_BLOCKED)
                        }
                        notificationBlocked = !posted
                        posted
                    }
                }
            }
            // 正在换一条控制通道：耳机没走，弹窗留着，接好后把电量填进去；没接成再收
            if (!connected && (wasConnected || renewing)) {
                renewing = s.aap.connection is AapConnection.Connecting
                if (!renewing) {
                    Notifications.cancelConnected(app)
                    ConnectPopup.dismiss()
                    popupShown = false
                    lastPopupResult = null
                    stopFinding()
                }
            } else renewing = false
            if (!connected && wasConnected) {
                // 自己换通道（连接中）、控制权被别的程序接管（失败）都不算耳机断开的
                val early = s.aap.connection is AapConnection.Idle && earlyDrop(gotData, SystemClock.elapsedRealtime() - connectedAt) && btOn.value && isHeadsetLinked()
                if (early) diagnostics.record(Event.EARLY_DROP, ++drops)
                if (early && drops >= DROP_LIMIT) {
                    diagnostics.record(Event.RETRY_STOPPED)
                    log("控制通道连续 $drops 次一接通就被断开：不再自动重连")
                    aap.markDropped()
                }
                // 控制通道偶尔会自己断开而耳机还连着手机：过几秒再接一次（耳机真断开了这里什么也不做）
                else if (btOn.value) scope.launch {
                    delay(RECONNECT_MS)
                    // 已经接回来、正在接，或者控制权让给了别的程序：不用再连
                    val now = aap.state.value.connection
                    if (now is AapConnection.Connected || now is AapConnection.Connecting) return@launch
                    if (now is AapConnection.Failed && now.taken) return@launch
                    diagnostics.record(Event.AUTO_RETRY)
                    connect(0)
                }
            }
            wasConnected = connected
        }
    }

    /** 算还能用多久。戴着时每分钟重算一次，电量没掉到下一格时间也会往下走 */
    private suspend fun watchBatteryTime() {
        state.distinctUntilChangedBy {
            if (!it.settings.batteryTime) listOf(false)
            else listOf(true, it.aap.connection, it.aap.info, it.aap.battery, it.aap.reportedMode, wornEars(it))
        }.collectLatest { s ->
            while (true) {
                val time = batteryTimer.update(s, SystemClock.elapsedRealtime())
                batteryTime.value = time
                if (time?.counting != true) break
                delay(60_000)
            }
        }
    }

    /** 记录每日使用时长与播放音量，并刷新满电续航 */
    private suspend fun watchUsage() {
        val am = app.getSystemService(AudioManager::class.java)
        fun readAudio(proxy: BluetoothA2dp?, device: BluetoothDevice?): Pair<Boolean, Int?> {
            if (finding.value || device == null || currentDevice != device || proxy == null) return false to null
            val playing = runCatching { am.isMusicActive && proxy.isA2dpPlaying(device) }.getOrDefault(false)
            if (!playing) return false to null
            val pct = runCatching {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                if (max <= 0) null else (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).toInt().coerceIn(0, 100)
            }.getOrNull()
            return true to pct
        }
        fun resolveFullCharge(s: UiState): FullChargeInfo? {
            val connAddr = (s.aap.connection as? AapConnection.Connected)?.address
            val connModel = s.aap.info?.modelNumber
            if (connAddr != null) prefs.saveLastHeadset(connAddr, connModel)
            val saved = prefs.lastHeadset()
            val addr = connAddr ?: saved?.first ?: prefs.savedBatteryUseAddress()
            val model = connModel ?: saved?.second ?: addr?.let { prefs.caseIdentity(it)?.model }
            return fullChargeInfo(
                model = model,
                leftSaved = addr?.let { prefs.batteryUse(it, true) },
                rightSaved = addr?.let { prefs.batteryUse(it, false) },
            )
        }
        fun record(active: Boolean, playing: Boolean = false, volume: Int? = null) {
            val now = LocalDateTime.now()
            val today = now.toLocalDate()
            val changedDay = today != _usage.value.today
            val flush = usageTracker.record(SystemClock.elapsedRealtime(), today, now.toLocalTime(), active, playing, volume)
            _usage.value = usageTracker.snapshot(today)
            if (flush || changedDay) saveUsage(_usage.value)
        }

        state.distinctUntilChangedBy {
            listOf(
                it.settings.usageAnalysis, it.aap.connection, it.aap.info?.modelNumber,
                worn(it.aap.ear), it.limited, it.pairedDevice,
                it.batteryTime?.left?.full, it.batteryTime?.right?.full,
            )
        }.combine(clearingUsage) { s, clearing -> s to clearing }.collectLatest { (s, clearing) ->
            usageTracker.updateFullCharge(resolveFullCharge(s))
            val wearing = s.aap.connection is AapConnection.Connected && worn(s.aap.ear)
            if (clearing || !prefs.settings.value.usageAnalysis || (!wearing && !s.limited)) {
                record(false)
                return@collectLatest
            }
            if (wearing) record(true)
            val device = currentDevice
            val bluetooth = adapter
            while (true) {
                if (bluetooth == null) {
                    record(wearing)
                    delay(15_000)
                    continue
                }
                // 一次佩戴复用同一代理。无法确认目标设备播放时只计已知的佩戴时长。
                withAudioProxy(bluetooth) { proxy ->
                    do {
                        val (playing, volume) = readAudio(proxy as? BluetoothA2dp, device)
                        record(wearing || playing, playing, volume)
                        delay(15_000)
                    } while (proxy != null)
                }
            }
        }
    }

    /** 查找提示音仍由主线程管理，取下后拉满音量，又戴上就降回来。 */
    private suspend fun watchFindVolume() {
        aap.state.distinctUntilChangedBy { it.ear }.collect { s ->
            if (finding.value) currentDevice?.address?.let { findSound.loud(it, !worn(s.ear)) }
        }
    }

    /** 对话感知、入睡检测：耳机只发通知，压低音量和暂停由手机来做 */
    private suspend fun watchEvents() {
        aap.events.collect { msg ->
            val controls = aap.state.value.controls
            when (msg) {
                is AapMessage.Conversation -> reactions.onConversation(msg.status, controls[Aap.Ctl.CONVERSATION_DETECT] == 1)
                AapMessage.Sleep -> reactions.onSleep(controls[Aap.Ctl.SLEEP_DETECTION] == 1)
                else -> Unit
            }
        }
    }

    /**
     * 低电量提醒：左耳、右耳、充电盒各自降到 10% 和 5% 时提醒一次。
     * 只看控制通道报的电量（精确到 1%，也知道是不是在充电）。
     */
    private suspend fun watchLowBattery() {
        val labels = listOf(R.string.left, R.string.right, R.string.case_label)
        // 每一项已经提醒到哪一档：0 没提醒过，1 提醒过 10%，2 提醒过 5%。
        // 断开重连不清零，否则控制通道闪断一下就会重复提醒；充上电或电量回到 15% 以上才清
        val stages = IntArray(3)
        state.distinctUntilChangedBy {
            Triple(it.aap.battery, it.settings.lowBatteryAlert, it.aap.connection is AapConnection.Connected)
        }.collect { s ->
            if (s.aap.connection !is AapConnection.Connected) {
                Notifications.cancelLowBattery(app)
                return@collect
            }
            val bat = s.aap.battery ?: return@collect
            val parts = listOf(bat.left, bat.right, bat.case)
            var dropped = false
            parts.forEachIndexed { i, b ->
                if (b == null) return@forEachIndexed // 这一项暂时没有读数（比如合上了盒盖）：保留之前的记录
                val stage = when {
                    b.charging || b.level > LOW_RESET -> 0
                    b.level <= LOW_SECOND -> 2
                    b.level <= LOW_FIRST -> maxOf(1, stages[i])
                    else -> stages[i] // 在 10% 上下跳动时不反复提醒
                }
                if (stage > stages[i]) dropped = true
                stages[i] = stage
            }
            when {
                !s.settings.lowBatteryAlert || stages.all { it == 0 } -> Notifications.cancelLowBattery(app)
                // 界面开着时电量环已经变红了，不用再弹
                dropped && !uiVisible -> {
                    val text = parts.withIndex()
                        .filter { (i, b) -> b != null && stages[i] > 0 }
                        .joinToString(" · ") { (i, b) -> "${app.getString(labels[i])} ${b!!.level}%" }
                    log("低电量提醒：$text")
                    val posted = Notifications.showLowBattery(app, s, text, ::log)
                    diagnostics.record(if (posted) Event.LOW_BATTERY_NOTIFIED else Event.LOW_BATTERY_BLOCKED)
                }
            }
        }
    }

    /** 记下充电盒的型号和固件：耳机断开后要靠它认出自己的充电盒 */
    private suspend fun rememberCase() {
        aap.state.map { it.connection to CaseIdentity.of(it.info?.modelNumber, it.info?.caseFirmwareInternal) }
            .distinctUntilChanged().collect { (connection, case) ->
                val address = (connection as? AapConnection.Connected)?.address ?: return@collect
                if (case == null || case == prefs.caseIdentity(address)) return@collect
                prefs.saveCaseIdentity(address, case)
                if (address == currentDevice?.address) knownCase.value = case
            }
    }

    /**
     * 兼容模式没有设备信息，型号要从耳机的广播里看。广播认不出是谁的，[BleScanner] 给的是信号最强的那一副：
     * 连着一段时间都是同一种型号才记，免得把旁边路过的人的当成自己的。
     */
    private suspend fun rememberCaseModel() {
        state.map { s -> s.ble?.modelId.takeIf { s.limited } }.steady(SAME_MODEL_MS).collect { modelId ->
            val address = currentDevice?.address ?: return@collect
            val case = caseFromBroadcast(modelId, prefs.caseIdentity(address)) ?: return@collect
            prefs.saveCaseIdentity(address, case)
            knownCase.value = case
            log("兼容模式：从广播里认出了耳机型号 ${case.model}")
        }
    }

    /** 知道型号后查一次最新固件，一天最多联网查一次 */
    private suspend fun watchFirmware() {
        // 断开时型号变回 null，所以同一副耳机每次重连都会再走一遍；换了耳机时 collectLatest 会取消上一次查询
        aap.state.map { it.info?.modelNumber }.distinctUntilChanged().collectLatest { model ->
            if (model == null) {
                latestFirmware.value = null
                return@collectLatest
            }
            val (cached, at) = prefs.cachedFirmware(model)
            latestFirmware.value = cached
            val now = System.currentTimeMillis()
            val (failedAt, failures) = prefs.firmwareFailure(model)
            if (!Firmware.shouldQuery(now, at, failedAt, failures)) return@collectLatest
            val latest = Firmware.fetchLatest(model, ::log)
            if (latest == null) {
                // 没查到（没网、没有清单）也记一笔，隔一段时间再试，不用每次重连都去问
                prefs.saveFirmwareFailure(model, now, failures + 1)
                return@collectLatest
            }
            prefs.saveFirmware(model, latest, now)
            latestFirmware.value = latest
        }
    }

    private fun readLocationOn(): Boolean = runCatching {
        app.getSystemService(LocationManager::class.java).isLocationEnabled
    }.getOrDefault(true)

    private fun isAirPods(d: BluetoothDevice) = matchAirPods(d) != null

    private fun matchAirPods(d: BluetoothDevice): Event? = when {
        d.uuids?.contains(aapUuid) == true -> Event.MATCH_UUID
        d.name?.contains("AirPods", ignoreCase = true) == true -> Event.MATCH_NAME
        else -> null
    }

    /** BluetoothDevice.getBatteryLevel() 是隐藏 API，返回 -1 表示未知 */
    private fun readSystemBattery(d: BluetoothDevice): Int? = runCatching {
        d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int
    }.onSuccess { log("系统电量 getBatteryLevel = $it") }
        .onFailure { log("读取系统电量失败: ${it.cause ?: it}") }
        .getOrNull()?.takeIf { it in 0..100 }

    /** BluetoothDevice.isConnected() 是隐藏 API */
    private fun deviceLink(d: BluetoothDevice): Boolean? = runCatching {
        d.javaClass.getMethod("isConnected").invoke(d) as Boolean
    }.getOrNull()

    /** 读不到加密状态也要等待，但日志中与明确返回 false 区分。 */
    private fun isDeviceEncrypted(d: BluetoothDevice): Boolean? = runCatching {
        d.javaClass.getMethod("isEncrypted").invoke(d) as Boolean
    }.getOrNull()

    private companion object {
        val aapUuid: ParcelUuid = ParcelUuid.fromString(Aap.SERVICE_UUID)
        const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"
        const val LOW_FIRST = 10
        const val LOW_SECOND = 5
        const val LOW_RESET = 15
        const val RECONNECT_MS = 3000L
        /** 等系统给出音频服务的时间 */
        const val AUDIO_PROXY_MS = 1500L
        /** 请求发出后这么久还没开始连，就当系统没理 */
        const val AUDIO_START_MS = 1500L
        /** 等音频连上的上限；耳机不在身边时系统自己约 5 秒就会放弃 */
        const val AUDIO_WAIT_MS = 8000L
        const val AUDIO_POLL_MS = 250L
        /** 耳机刚连上手机时最多等链路加密多久。真机上耳机自己发起的加密都在 0.65 秒内完成 */
        const val READY_MAX_MS = 1000L
        /** 控制通道接通后过这么久核对音频。耳机自己会连的话，这时已经连上或正在连，不会重复请求 */
        const val AUDIO_CHECK_MS = 500L
        /** 兼容模式：广播里连着多久都是同一种型号，才当作用户自己的 */
        const val SAME_MODEL_MS = 10_000L
        const val UPDATE_CHECK_MS = 12 * 60 * 60 * 1000L
    }
}
