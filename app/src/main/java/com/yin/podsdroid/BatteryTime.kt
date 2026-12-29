package com.yin.podsdroid

import com.yin.podsdroid.aap.AapConnection
import com.yin.podsdroid.aap.AirPodsModels
import com.yin.podsdroid.aap.ListeningMode
import com.yin.podsdroid.aap.PodPlacement
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** 一只耳机的「预计可用」 */
sealed interface EarTime {
    /** 按现在的模式还能用多久。0 表示不足 [MIN_ESTIMATE_MINUTES] 分钟 */
    data class Left(val minutes: Int) : EarTime
    /** 第一次用，要戴一段时间才能预估 */
    data object Learning : EarTime
    data object NotWorn : EarTime
    data object Charging : EarTime
}

/** 一只耳机的预估。主页只用 [time]，其余在「预计可用」页里显示 */
data class EarBattery(
    /** 分不清这只有没有戴着时为 null */
    val time: EarTime? = null,
    /** 换成每个模式各还能用几分钟，顺序同 [ListeningMode]。没在用、还没学会时为 null */
    val byMode: List<Int>? = null,
    /** 充满后照现在的模式能用几分钟；还没学会为 null */
    val full: Int? = null,
    /** 这次每掉 10% 平均用了几分钟；掉得还太少为 null */
    val perTen: Int? = null,
    /** 用得还少，以后会越来越准 */
    val rough: Boolean = false,
)

data class BatteryTime(val left: EarBattery, val right: EarBattery) {
    /** 至少有一只正在用，时间会往下走 */
    val counting get() = listOf(left.time, right.time).any { it is EarTime.Left || it == EarTime.Learning }

    /** 戴着，但要用一段时间才能预估 */
    val needsUse get() = listOf(left.time, right.time).let { all -> EarTime.Learning in all && all.none { it is EarTime.Left } }
}

/** 电量每 1% 用了多久：下标是 [ListeningMode] 的顺序，值是在这个模式下停留的秒数。没有降噪的型号全记在降噪里 */
private typealias Spent = DoubleArray

/**
 * 一只耳机的放电规律，左右耳各一份。
 * 剩余时间 ＝ 放电曲线（从当前电量加到 0）× 当前模式的比例 × 本次快慢。
 *
 * 耳机只报百分比，不报电压，所以曲线记的是「开着降噪时每 1% 能撑几秒」，电压、老化的影响都已经在里面。
 */
internal class DischargeCurve(model: String?) {
    private val official = OFFICIAL[model]
    /** 每段里 1% 能撑几秒；还没学过为 null */
    private var sec: DoubleArray? = null
    /** 每段学过几次 */
    private var count = IntArray(SEGMENTS)
    /** 模式的比例：这个模式下 1% 能撑的时间是降噪时的几倍，存对数。降噪固定是 0 */
    private var ratio = doubleArrayOf(ln(official?.offRatio ?: 1.2), 0.0, 0.0, 0.0)
    /** 没把握的程度：整体快慢、关闭、通透、自适应 */
    private var doubt = doubleArrayOf(if (official != null) .09 else 1.0, if (official?.offRatio != null) .01 else .0225, .0225, .0144)
    /** 整体快慢还没有把握：没有完整用过两次左右 */
    val rough get() = doubt[0] > .035

    private fun ref(levels: Iterable<Int>, sec: DoubleArray) = levels.sumOf { sec[segment(it)] }
    /** 换算成开着降噪时的秒数 */
    private fun anc(spent: Spent, ratio: DoubleArray) = spent.indices.sumOf { spent[it] / exp(ratio[it]) }
    /** 第一次用：默认形状 × 官方续航的速度，再由 [fit] 按这次的实际情况修正。没有官方数据的型号用这次的平均速度 */
    private fun first(cells: Map<Int, Spent>): DoubleArray {
        val u = if (official != null) official.anc * 3600 / ref(1..100, DEFAULT)
        else cells.values.sumOf { anc(it, ratio) } / ref(cells.keys, DEFAULT)
        return DoubleArray(SEGMENTS) { DEFAULT[it] * u }
    }

    /** [shift] 是整体快慢、关闭、通透、自适应、本次快慢各要修正多少 */
    private class Fit(val shift: DoubleArray, val doubt: DoubleArray)

    /**
     * 这次比预计快或慢了多少，按各自没把握的程度分摊。同一次里换过模式，两个模式之间的差就归到比例上；
     * 共同的部分归到本次和整体快慢上
     */
    private fun fit(cells: Map<Int, Spent>, sec: DoubleArray): Fit {
        val x = DoubleArray(5)
        val v = doubt + SPREAD * SPREAD
        val cov = Array(5) { i -> DoubleArray(5) { if (it == i) v[i] else 0.0 } }
        for (mode in 0 until MODES) {
            // 主要在这个模式下走完的格
            val levels = cells.filterValues { t -> t.indices.maxBy { t[it] } == mode }.keys
            val use = DoubleArray(MODES) { m -> levels.sumOf { cells.getValue(it)[m] } / exp(ratio[m]) }
            val total = use.sum()
            if (total <= 0) continue
            // 一格里换过模式，按份额分摊
            val h = doubleArrayOf(1.0, use[OFF] / total, use[TRANSPARENCY] / total, use[ADAPTIVE] / total, 1.0)
            val miss = ln(total / ref(levels, sec)) - x.indices.sumOf { h[it] * x[it] }
            val ph = DoubleArray(5) { i -> h.indices.sumOf { cov[i][it] * h[it] } }
            val n = levels.size
            val all = h.indices.sumOf { h[it] * ph[it] } + NOISE * NOISE / n + DRIFT * DRIFT * 30 / (30 + n)
            for (i in x.indices) x[i] += ph[i] / all * miss
            for (i in x.indices) for (j in x.indices) cov[i][j] -= ph[i] * ph[j] / all
        }
        return Fit(x, DoubleArray(4) { cov[it][it] })
    }

    private fun shifted(x: DoubleArray) = doubleArrayOf(ratio[OFF] + x[1], 0.0, ratio[TRANSPARENCY] + x[2], ratio[ADAPTIVE] + x[3])

    /**
     * 一直用 [mode] 还能用几秒。第一次用要先走完 5 格才有结果
     * @param cells 本次已走完的格：电量 -> 用时
     * @param here 当前这一格已经停留的时间
     */
    fun remaining(level: Int, cells: Map<Int, Spent>, mode: Int = ANC, here: Spent = DoubleArray(MODES)): Double? {
        if (level <= 0) return 0.0
        val sec = this.sec ?: if (cells.size < FIRST_CELLS) return null else first(cells)
        val x = fit(cells, sec).shift
        val ratio = shifted(x)
        var pace = exp(x[0] + x[4])
        // 中途调大音量、开始通话：最近 8 格和整场差得多时，改信最近 8 格
        if (cells.size >= 11) {
            val last = cells.keys.sorted().take(8)
            val z = ln(last.sumOf { anc(cells.getValue(it), ratio) } / ref(last, sec) / pace)
            pace *= exp(((abs(z) - .3) / .2).coerceIn(0.0, 1.0) * z)
        }
        val left = pace * ref(1..level, sec) - min(anc(here, ratio), pace * sec[segment(level)])
        return left * exp(ratio[mode])
    }

    /** 用完一次后，修正比例、曲线的形状和整体快慢。掉电不到 3% 的不算 */
    fun learn(cells: Map<Int, Spent>): Boolean {
        if (cells.size < 3) return false
        val old = sec ?: first(cells)
        val fit = fit(cells, old)
        ratio = shifted(fit.shift)
        // 耳机会老化、习惯会变，把握随时间略降
        doubt = DoubleArray(4) { fit.doubt[it] + if (it == 0) .0064 else .0004 }
        val d = cells.mapValues { anc(it.value, ratio) }
        val k = d.values.sum() / ref(d.keys, old)
        sec = DoubleArray(SEGMENTS) { i ->
            val levels = d.keys.filter { segment(it) == i }
            var s = old[i]
            if (levels.size >= .6 * SIZE[i]) {
                // 去掉这次整体的快慢，只留这一段的形状
                val r = levels.sumOf { d.getValue(it) } / ref(levels, old) / k
                s *= r.coerceIn(.37, 2.7).pow(1 / (min(count[i], 2) + 1.25))
                count[i]++
            }
            // 没走到的段也按整体快慢一起修正
            s * exp(fit.shift[0])
        }
        return true
    }

    /** 四个模式各是降噪的几倍，写日志用 */
    fun ratios(): List<Double> = ratio.map { exp(it) }

    fun encode(): String = listOf(sec?.joinToString(",").orEmpty(), count.joinToString(","), ratio.joinToString(","), doubt.joinToString(",")).joinToString(";")

    companion object {
        private const val OFF = 0
        const val ANC = 1
        private const val TRANSPARENCY = 2
        private const val ADAPTIVE = 3
        const val MODES = 4
        const val FIRST_CELLS = 5
        /** 每次使用之间、一次使用之内、单格抖动各有多大，取自真实记录 */
        private const val SPREAD = .22
        private const val DRIFT = .15
        private const val NOISE = .45

        /** 电量分 12 段：20% 以下变化快，每 5% 一段，以上每 10% 一段 */
        private const val SEGMENTS = 12
        private val SIZE = IntArray(SEGMENTS) { if (it < 4) 5 else 10 }
        private fun segment(level: Int) = if (level <= 20) (level - 1) / 5 else 4 + (level - 21) / 10
        /** 还没有记录时的默认形状：功率不变时每 1% 的时长和电池电压成正比，取锂电池典型电压曲线 */
        private val DEFAULT = doubleArrayOf(.87, .91, .93, .94, .95, .97, .98, 1.0, 1.02, 1.04, 1.06, 1.09)

        /**
         * 苹果公布的续航：充满电开着降噪、关闭降噪各能用几小时。没有降噪的型号填在 [anc] 里。
         * 没公布关闭的先按降噪的 1.2 倍；通透和自适应没有能比的数字，从和降噪一样开始学
         */
        private class Official(val anc: Double, off: Double? = null) { val offRatio = off?.div(anc) }

        /** 取自 support.apple.com 上各型号的技术规格 */
        private val OFFICIAL: Map<String?, Official> = listOf(
            listOf("A3439", "A3440", "A3441", "A3529") to Official(5.0, 7.0),
            listOf("A3530", "A3531", "A3532", "A3533") to Official(4.0, 6.0),
            listOf("A3055", "A3056", "A3057", "A3059") to Official(4.0, 5.0),
            listOf("A3050", "A3053", "A3054", "A3058") to Official(5.0),
            listOf("A2564", "A2565") to Official(6.0),
            listOf("A1523", "A1722", "A2031", "A2032") to Official(5.0),
            listOf("A3063", "A3064", "A3065") to Official(8.0),
            listOf("A2698", "A2699", "A2931", "A3047", "A3048", "A3049") to Official(6.0),
            listOf("A2083", "A2084") to Official(4.5, 5.0),
            listOf("A2096", "A3184", "A3454") to Official(20.0),
        ).flatMap { (models, hours) -> models.map { it to hours } }.toMap()

        /** 该型号官方标称的降噪（或标准）满电续航（分钟） */
        fun officialAncMinutes(model: String?): Int? = OFFICIAL[model]?.anc?.times(60.0)?.roundToInt()

        /** 存的内容坏了、还没学过，都从头开始 */
        fun decode(s: String?, model: String?) = DischargeCurve(model).apply {
            val parts = s?.split(';')?.takeIf { it.size == 4 && it[0].isNotEmpty() } ?: return@apply
            fun numbers(i: Int, size: Int) = parts[i].split(',').mapNotNull { n -> n.toDoubleOrNull()?.takeIf { it.isFinite() } }
                .takeIf { it.size == size }?.toDoubleArray()
            val counts = numbers(1, SEGMENTS) ?: return@apply
            val ratios = numbers(2, MODES) ?: return@apply
            val doubts = numbers(3, 4) ?: return@apply
            sec = numbers(0, SEGMENTS)?.takeIf { all -> all.all { it > 0 } } ?: return@apply
            count = IntArray(SEGMENTS) { counts[it].toInt() }
            ratio = ratios
            doubt = doubts
        }
    }
}

internal const val MIN_ESTIMATE_MINUTES = 10

/** 一小时起每 15 分钟一档，最后一小时细到 10 分钟。与上次相差超过四分之三档才换，避免来回跳。 */
internal fun shownMinutes(minutes: Double, last: Int?): Int {
    if (minutes < MIN_ESTIMATE_MINUTES) return 0
    val step = if (minutes < 60) MIN_ESTIMATE_MINUTES else 15
    // 跨过一小时后，只能沿用新档位也有的值，不能把 50 分钟留到一小时以上。
    if (last != null && last > 0 && last % step == 0 && abs(minutes - last) <= step * .75) return last
    return (minutes / step).roundToInt() * step
}

/** 一只耳机此刻的样子。只有戴着、没充电时 [active] 才为 true */
internal data class BudNow(val level: Int, val charging: Boolean, val worn: Boolean) {
    val active get() = worn && !charging
}

/**
 * 记下一只耳机每掉 1% 用了多久，用完一次就学一次。只算戴着、没充电的时间。
 * @param note 走完一格、学完一次时各写一行：给调试日志的话，给反馈诊断的数字（不是每次都有）
 */
internal class BudTimer(model: String?, saved: String?, private val note: (String, String?) -> Unit) {
    private val curve: DischargeCurve
    /** 本次已走完的格 */
    private val cells = sortedMapOf<Int, Spent>()
    private var here = DoubleArray(DischargeCurve.MODES)
    /** 最后一次读到的电量；没用过为 null */
    private var level: Int? = null
    /** 当前这一格是从头看着的。刚戴上时不知道这 1% 从何时开始，走完也不算数 */
    private var whole = false
    /** 最近一次掉电：从哪一格掉下来，一共用了多久，开头那一格是不是从头看着的 */
    private var from = 0
    private var total = DoubleArray(DischargeCurve.MODES)
    private var counted = false
    /** 上一次写诊断到现在，四个模式各用了几秒 */
    private var since = DoubleArray(DischargeCurve.MODES)
    var active = false
        private set

    init {
        val (curvePart, use) = saved.orEmpty().split('|').let { it[0] to it.getOrNull(1) }
        curve = DischargeCurve.decode(curvePart, model)
        // App 被系统清掉过：接着用上次没用完的记录
        val items = use.orEmpty().split(';')
        level = items[0].toIntOrNull()
        for (item in items.drop(1)) {
            val n = item.split(',').mapNotNull { it.toDoubleOrNull()?.takeIf { v -> v.isFinite() && v >= 0 } }
            if (n.size == 1 + DischargeCurve.MODES && n[0] in 1.0..100.0 && n.drop(1).sum() > 0) cells[n[0].toInt()] = n.drop(1).toDoubleArray()
        }
    }

    fun encode() = curve.encode() + "|" + (listOf("${level ?: ""}") + cells.map { (l, t) -> "$l," + t.joinToString(",") }).joinToString(";")

    /** 从上次到现在过了 [seconds] 秒，一直是 [mode]，而且一直戴着 */
    fun pass(seconds: Double, mode: Int) {
        if (!active) return
        here[mode] += seconds
        since[mode] += seconds
    }

    /**
     * @param mode 现在的模式，写诊断用
     * @return 要不要重新存一次
     */
    fun update(now: BudNow?, mode: Int = DischargeCurve.ANC): Boolean {
        if (now == null || !now.active) {
            active = false
            // 充上电就算用完一次
            return now?.charging == true && finish()
        }
        val old = level
        var changed = false
        if (!active || old == null) {
            // 再戴上时电量比上次高：中间充过电
            if (old != null && now.level > old) changed = finish()
            restart()
            from = 0
            active = true
        } else if (now.level > old) {
            // 没充电却涨了：读数在两格之间跳，这一格不算
            restart()
            from = 0
        } else if (now.level < old) {
            // App 被系统冻住时，攒下的包会一起到：几秒内接着又掉，和上一次并成一次算
            if (from <= old || here.sum() >= TOGETHER) {
                from = old
                total = DoubleArray(here.size)
                counted = whole
            }
            for (m in here.indices) total[m] += here[m]
            val steps = from - now.level
            // 掉得太多、用得太久都是中间没看着
            val ok = steps <= MAX_STEPS && total.sum() <= steps * MAX_SECONDS
            for (l in from downTo now.level + 1) {
                if (ok && counted) cells[l] = DoubleArray(here.size) { total[it] / steps }
                // 并起来才发现不能算：撤掉前面几个包刚写的，更早记好的不动
                else if (counted && l > old) cells.remove(l)
            }
            restart()
            whole = ok
        }
        if (level != now.level) {
            level = now.level
            changed = true
            report(now.level, mode)
        }
        return changed
    }

    /** 电量每到整十写一次诊断。min 是这一段里四个模式各用了几分钟，拿来和之前的 anc 对，就知道估得准不准 */
    private fun report(level: Int, mode: Int) {
        val ten = level % 10 == 0
        val anc = left(DischargeCurve.ANC)
        val now = left(mode)
        if (anc != null && now != null) {
            val code = ListeningMode.entries[mode].code
            note(
                "电量 $level%，照现在的模式预计还能用 ${minutes(now)} 分钟，开着降噪 ${minutes(anc)} 分钟",
                "$level% mode=$code left=${minutes(now)} anc=${minutes(anc)} min=${since.joinToString("/") { "${minutes(it)}" }}".takeIf { ten },
            )
        }
        if (ten) since = DoubleArray(DischargeCurve.MODES)
    }

    private fun minutes(seconds: Double) = (seconds / 60).roundToInt()

    private fun restart() {
        here = DoubleArray(DischargeCurve.MODES)
        whole = false
    }

    private fun finish(): Boolean {
        level = null
        since = DoubleArray(DischargeCurve.MODES)
        restart()
        if (cells.isEmpty()) return false
        if (curve.learn(cells)) {
            val spent = DoubleArray(DischargeCurve.MODES) { m -> cells.values.sumOf { it[m] } }.joinToString("/") { "${minutes(it)}" }
            val ratios = curve.ratios().joinToString("/") { "${(it * 100).roundToInt()}" }
            val span = "${cells.lastKey()}-${cells.firstKey()}%"
            note("用完一次，$span，关闭/降噪/通透/自适应各 $spent 分钟，比例 $ratios", "LEARNED $span min=$spent ratio=$ratios")
        }
        cells.clear()
        return true
    }

    fun left(mode: Int): Double? = level?.let { curve.remaining(it, cells, mode, here) }

    val rough get() = curve.rough

    /** 充满后能用几秒，按以前学到的算 */
    fun full(mode: Int): Double? = curve.remaining(100, emptyMap(), mode)

    /** 这次每掉 10% 平均用了几秒 */
    fun perTen(): Double? = if (cells.size < DischargeCurve.FIRST_CELLS) null else cells.values.sumOf { it.sum() } / cells.size * 10

    private companion object {
        /** 一次掉 2～3% 平分，掉得更多就不记 */
        const val MAX_STEPS = 3
        /** 几秒内接着掉的并成一次 */
        const val TOGETHER = 10
        /** 1% 最多算 15 分钟。入耳的型号开着降噪只要 5 分钟左右，AirPods Max 约 12 分钟 */
        const val MAX_SECONDS = 15 * 60
    }
}

/** 左右耳各算各的 */
internal class BatteryTimer(
    private val load: (address: String, left: Boolean) -> String?,
    private val save: (address: String, left: Boolean, value: String) -> Unit,
    private val note: (String, String?) -> Unit,
) {
    private class Headset(val address: String, val model: String?, val buds: List<BudTimer>)
    private var headset: Headset? = null
    private var mode = DischargeCurve.ANC
    private var at = 0L
    /** 左、右耳现在显示的分钟数 */
    private val shown = arrayOfNulls<Int>(2)

    /** 状态变了，或者过了一阵，都调一次。耳机没连着、还没报电量和佩戴状态时返回 null */
    fun update(s: UiState, now: Long): BatteryTime? {
        headset?.buds?.forEach { it.pass((now - at).coerceAtLeast(0) / 1000.0, mode) }
        at = now
        val address = (s.aap.connection as? AapConnection.Connected)?.address
        val info = s.aap.info
        val battery = s.aap.battery
        if (!s.settings.batteryTime || address == null || info == null || battery == null || s.aap.ear == null || (battery.left ?: battery.right) == null) {
            // 关闭开关或换通道断一下时暂停计入，之前记好的留着，恢复后继续
            headset?.buds?.forEach { it.update(null) }
            shown.fill(null)
            return null
        }
        val h = headset?.takeIf { it.address == address && it.model == info.modelNumber }
            ?: Headset(address, info.modelNumber, listOf(true, false).map { left ->
                BudTimer(info.modelNumber, load(address, left)) { text, short ->
                    note((if (left) "左耳" else "右耳") + text, short?.let { (if (left) "L " else "R ") + it })
                }
            }).also { headset = it; shown.fill(null) }
        val next = s.aap.reportedMode?.ordinal ?: DischargeCurve.ANC
        // 换模式马上按新的算，不等差出一档
        if (next != mode) shown.fill(null)
        mode = next
        val worn = wornEars(s)
        val (left, right) = h.buds.mapIndexed { i, bud ->
            val b = if (i == 0) battery.left else battery.right
            if (bud.update(b?.let { BudNow(it.level, it.charging, worn[i] == true) }, mode)) save(address, i == 0, bud.encode())
            shown[i] = if (bud.active) bud.left(mode)?.let { shownMinutes(it / 60, shown[i]) } else null
            EarBattery(
                time = when {
                    bud.active -> shown[i]?.let { EarTime.Left(it) } ?: EarTime.Learning
                    b?.charging == true -> EarTime.Charging
                    worn[i] == null -> null
                    else -> EarTime.NotWorn
                },
                // 现在这个模式和主页显示的一致
                byMode = shown[i]?.let { now -> List(DischargeCurve.MODES) { m -> if (m == mode) now else shownMinutes(bud.left(m)!! / 60, null) } },
                full = bud.full(mode)?.let { shownMinutes(it / 60, null) },
                perTen = bud.perTen()?.let { (it / 60).roundToInt() },
                rough = bud.rough,
            )
        }
        return BatteryTime(left, right)
    }
}

/** 从已保存的左右耳放电曲线算出各模式满电预计续航；耳机没连着时也能读取 */
internal fun fullChargeInfo(model: String?, leftSaved: String?, rightSaved: String?): FullChargeInfo? {
    fun byMode(saved: String?): Pair<List<Int>, Boolean>? {
        val curve = DischargeCurve.decode(saved?.substringBefore('|'), model)
        val anc = curve.remaining(100, emptyMap(), DischargeCurve.ANC) ?: return null
        val list = List(DischargeCurve.MODES) { m ->
            val sec = if (m == DischargeCurve.ANC) anc else curve.remaining(100, emptyMap(), m) ?: anc
            shownMinutes(sec / 60.0, null)
        }
        return list to curve.rough
    }
    val left = byMode(leftSaved)
    val right = byMode(rightSaved)
    val official = DischargeCurve.officialAncMinutes(model)
    if (left == null && right == null && official == null) return null
    return FullChargeInfo(
        leftByMode = left?.first,
        rightByMode = right?.first,
        officialAncMin = official,
        supportsAnc = AirPodsModels.supportsAnc(model),
        rough = (left?.second == true) || (right?.second == true),
        modelName = AirPodsModels.nameOf(model),
    )
}

/** 左、右耳各自是不是戴着。不知道主耳在哪边、两只又不一样时分不清是哪只，都是 null */
internal fun wornEars(s: UiState): List<Boolean?> {
    val ear = s.aap.ear ?: return listOf(false, false)
    val primary = ear.primary == PodPlacement.IN_EAR
    val secondary = ear.secondary == PodPlacement.IN_EAR
    if (primary == secondary) return listOf(primary, primary)
    return when (s.ble?.primaryIsLeft ?: s.aap.primaryLeft) {
        true -> listOf(primary, secondary)
        false -> listOf(secondary, primary)
        null -> listOf(null, null)
    }
}
