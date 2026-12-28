package com.yin.podsdroid

import android.bluetooth.BluetoothProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 同一轮查询的快照。读不到音频状态不代表耳机已断开。 */
internal data class HeadsetOption<T>(
    val device: T,
    val linked: Boolean?,
    val audio: Int?,
    val playing: Boolean?,
) {
    val hasAudio get() = playing == true || audio == BluetoothProfile.STATE_CONNECTED
    val effectiveLink get() = if (hasAudio) true else linked
}

/** 只比较符合 AirPods 匹配规则的设备。同级优先沿用当前设备，最后才按配对顺序。 */
internal fun <T> selectHeadset(options: List<HeadsetOption<T>>, current: T?): HeadsetOption<T>? =
    options.maxWithOrNull(compareBy<HeadsetOption<T>>(
        { it.playing == true },
        { it.hasAudio },
        { it.linked == true },
        { it.device == current },
    ))

/** 主线程串行处理连接入口。只有多设备查询会挂起，单设备和明确的连接广播当场交给原连接流程。 */
internal class HeadsetSelection(private val scope: CoroutineScope) {
    private var pending: Job? = null

    fun shouldReuse(targeted: Boolean, force: Boolean) = !targeted && !force && pending?.isActive == true

    fun cancel() {
        val old = pending
        pending = null
        old?.cancel()
    }

    fun <T : Any> select(
        candidates: Set<T>, target: T?, force: Boolean,
        direct: (T) -> Unit, query: suspend () -> Unit,
    ) {
        if (shouldReuse(target != null, force)) return
        val device = target ?: candidates.singleOrNull()
        if (device != null) {
            cancel()
            return direct(device)
        }
        // Main.immediate 可能同步执行，先登记再启动，避免覆盖重入的请求。
        val job = scope.launch(start = CoroutineStart.LAZY) { query() }
        val old = pending
        pending = job
        old?.cancel()
        job.start()
    }

    /** 查询被新请求替换时等最新一轮。蓝牙关闭、忽略或重置导致的取消不再唤醒服务。 */
    suspend fun awaitLinked(check: () -> Boolean): Boolean {
        while (true) {
            val job = pending ?: return check()
            job.join()
            if (pending === job || pending == null) return !job.isCancelled && check()
        }
    }
}

/** 系统复查失败或临时返回空列表时，逐个确认首轮候选的配对状态。 */
internal fun <T> recheckPaired(
    initial: Set<T>, read: () -> Set<T>?, stillPaired: (T) -> Boolean?,
): List<T>? {
    val paired = runCatching(read).getOrNull()
    if (!paired.isNullOrEmpty()) return initial.filter { it in paired }
    val status = initial.associateWith(stillPaired)
    val confirmed = initial.filter { status[it] == true }
    // 无法核实和确定已取消配对要分开，避免查询异常清掉当前设备。
    return confirmed.takeUnless { it.isEmpty() && null in status.values }
}
