package com.yin.podsdroid.react

import com.yin.podsdroid.aap.AapClient
import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AapMessage
import com.yin.podsdroid.aap.MotionFeed
import com.yin.podsdroid.aap.MotionSample
import com.yin.podsdroid.aap.PodPlacement
import com.yin.podsdroid.aap.Sensors
import com.yin.podsdroid.feedback.Diagnostics.Event
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp

/**
 * 练习页要显示的内容。一秒变几十次，所以不放进 UiState。
 * @param nod @param turn 头现在偏了多少度，停下来会慢慢回到 0
 * @param moving 头正在动
 * @param gesture 最近认出的手势，@param count 一共认出过几次
 */
data class HeadLive(
    val worn: Boolean = false,
    val feed: MotionFeed = MotionFeed.OFF,
    val nod: Float = 0f,
    val turn: Float = 0f,
    val moving: Boolean = false,
    val gesture: HeadGesture? = null,
    val count: Int = 0,
)

/** 没报过入耳状态时当作戴着：读得到动作就说明能用 */
internal fun mayBeWorn(ear: AapMessage.EarDetection?) =
    ear == null || ear.primary == PodPlacement.IN_EAR || ear.secondary == PodPlacement.IN_EAR

/** 把转动速度累加成角度。陀螺仪会慢慢漂，所以同时让它往 0 收 */
internal class HeadAngle {
    var nod = 0f
        private set
    var turn = 0f
        private set
    var moving = false
        private set
    private var at = 0L
    private var movedAt = 0L

    fun add(s: MotionSample) {
        val dt = (s.atUs - at) / 1e6f
        at = s.atUs
        if (dt <= 0f || dt > 0.5f) return reset()
        val keep = exp(-dt / RETURN_S)
        nod = (nod + s.nod * dt * DEGREES) * keep
        turn = (turn + s.turn * dt * DEGREES) * keep
        if (abs(s.nod) > MOVING_RATE || abs(s.turn) > MOVING_RATE) movedAt = s.atUs
        moving = movedAt != 0L && s.atUs - movedAt < STILL_US
    }

    fun reset() {
        nod = 0f
        turn = 0f
        movedAt = 0L
        moving = false
    }

    private companion object {
        const val DEGREES = 57.29578f
        const val RETURN_S = 0.8f
        const val MOVING_RATE = 0.35f
        const val STILL_US = 700_000L
    }
}

/**
 * 练习、来电和姿态监测共用耳机动作数据，最后一个使用者退出才停掉。
 * 单独监测姿态时不识别来电手势。
 */
class HeadGestures(
    private val aap: AapClient,
    private val scope: CoroutineScope,
    private val record: (Event, Int?) -> Unit,
    private val log: (String) -> Unit,
    /** 响铃时认出了手势 */
    private val onCall: (HeadGesture) -> Unit,
) {
    private val practice = MutableStateFlow(false)
    private val ringing = MutableStateFlow(false)
    private val detector = GestureDetector()
    private val angle = HeadAngle()
    private val _live = MutableStateFlow(HeadLive())
    val live: StateFlow<HeadLive> = _live.asStateFlow()

    fun start(posture: StateFlow<PostureLive>) {
        scope.launch {
            val wearing = aap.state.map { it.connection is AapConnection.Connected && mayBeWorn(it.ear) }.distinctUntilChanged()
            combine(practice, ringing, wearing, posture.map { it.phase }.distinctUntilChanged()) { p, r, worn, phase ->
                val interval = Sensors.requestedInterval(worn, p || r, phase.calibrating, phase == PosturePhase.TRACKING)
                Triple(worn, p || r, interval)
            }.distinctUntilChanged().collect { (worn, _, interval) ->
                detector.reset()
                angle.reset()
                _live.update { it.copy(worn = worn, nod = 0f, turn = 0f, moving = false) }
                aap.setMotion(interval)
            }
        }
        scope.launch { aap.motionFeed.collect { feed -> _live.update { it.copy(feed = feed) } } }
        scope.launch { aap.motion.collect(::onMotion) }
    }

    /** 练习页打开、离开 */
    fun setPractice(on: Boolean) {
        practice.value = on
        if (on) _live.update { it.copy(gesture = null, count = 0) }
    }

    fun setRinging(on: Boolean) {
        ringing.value = on
    }

    private fun onMotion(s: MotionSample) {
        if (!practice.value && !ringing.value) return
        val found = detector.add(s.atUs / 1000, s.nod, s.turn)
        angle.add(s)
        _live.update { it.copy(nod = angle.nod, turn = angle.turn, moving = angle.moving) }
        if (found != null) onGesture(found)
    }

    /** 认出了一个手势。调试包也会用 adb 直接调它，没戴耳机时测后面的步骤 */
    fun onGesture(gesture: HeadGesture) {
        record(if (gesture == HeadGesture.NOD) Event.HEAD_NOD else Event.HEAD_SHAKE, if (ringing.value) 1 else 0)
        log("头部动作：认出${if (gesture == HeadGesture.NOD) "点头" else "摇头"}")
        _live.update { it.copy(gesture = gesture, count = it.count + 1) }
        if (ringing.value) {
            // 一次来电只处理一次
            ringing.value = false
            onCall(gesture)
        }
    }
}
