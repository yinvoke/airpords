package com.yin.podsdroid.feedback

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * 把诊断日志同时写到本机文件里。App 被系统清理掉以后内存里的记录就没了，重新打开时从这里找回之前的。
 * 只写 [Diagnostics] 已经筛过的内容，不含名称、地址和原始包；用户提交反馈时才会发出去。
 *
 * 每来一条就追加一条：系统清理不会事先通知，攒着再写会正好丢掉最后几条。
 * 大小有上限：追加到 [REWRITE_AFTER] 条或文件到 [MAX_BYTES] 时，只留最近 [KEEP] 条重写一遍，旧的就丢掉。
 * @param runStart 这次运行的标题行，以 [RUN_START] 开头，写明几点启动的
 */
class DiagnosticsHistory(
    private val file: File,
    private val runStart: String,
    private val io: Executor = Executors.newSingleThreadExecutor { Thread(it, "diagnostics").apply { isDaemon = true } },
) {
    // 以下几个只在 io 里读写
    private val tail = ArrayDeque<String>()
    private var out: FileOutputStream? = null
    private var written = 0
    private var bytes = 0

    @Volatile private var earlier = emptyList<String>()

    init {
        later {
            // 断电等情况可能留下写坏的行，认不出的都不要
            val saved = runCatching { file.readLines() }.getOrDefault(emptyList()).filter(known::matches).map { it.take(MAX_LINE) }
            earlier = trimRuns(saved, KEEP)
            tail.addAll(earlier)
            tail.addLast(runStart)
            rewrite()
        }
    }

    fun append(line: String) = later {
        val short = line.take(MAX_LINE)
        val data = (short + "\n").toByteArray()
        tail.addLast(short)
        if (++written >= REWRITE_AFTER || bytes + data.size > MAX_BYTES) rewrite() else {
            bytes += data.size
            out?.write(data)
        }
    }

    fun clear() = later {
        earlier = emptyList()
        tail.clear()
        tail.addLast(runStart)
        rewrite()
    }

    /** 反馈里的完整日志：之前几次运行的最后一段，加上这次的 */
    fun report(current: String): String = (trimRuns(earlier, SHOW) + runStart + current).joinToString("\n")

    // 存不进去（空间满了之类）就算了，不能影响正常使用
    private fun later(block: () -> Unit) = io.execute { runCatching(block) }

    private fun rewrite() {
        out?.close()
        out = null
        written = 0
        val kept = trimRuns(tail, KEEP)
        tail.clear()
        tail.addAll(kept)
        val data = kept.joinToString("") { it + "\n" }.toByteArray()
        bytes = data.size
        val next = File(file.path + ".tmp")
        next.writeBytes(data)
        // 换名是一步完成的，中途被清理也不会留下半个文件
        if (next.renameTo(file)) out = FileOutputStream(file, true)
    }

    companion object {
        const val RUN_START = "RUN_START"
        private const val KEEP = 200
        private const val SHOW = 80
        private const val REWRITE_AFTER = 400
        // KEEP 条都写满 MAX_LINE 也不到 MAX_BYTES，重写之后一定放得下
        private const val MAX_LINE = 300
        internal const val MAX_BYTES = 64 * 1024
        private val known = Regex("""(RUN_START|\+\d+ms) [\x20-\x7E]+""")

        /** 只留最后 [max] 行。每次运行的标题行跟着它的内容走，不然剩下的那几条看不出是哪次的 */
        internal fun trimRuns(lines: Collection<String>, max: Int): List<String> {
            if (lines.size <= max) return lines.toList()
            val all = lines.toList()
            val cut = all.takeLast(max)
            if (cut.first().startsWith(RUN_START)) return cut
            val title = all.subList(0, all.size - max).lastOrNull { it.startsWith(RUN_START) } ?: return cut
            val rest = cut.drop(1)
            return if (rest.firstOrNull()?.startsWith(RUN_START) != false) rest else listOf(title) + rest
        }
    }
}

/**
 * 上次是怎么退出的。系统给的说明只取其中的原因词，例如小米的 SwipeUpClean（从最近任务划掉），
 * 它有时单独出现，有时写成「stop 包名 due to SwipeUpClean」。其余的可能带进程名或异常内容，不要。
 */
internal fun exitSummary(reason: Int, status: Int, description: String?): String {
    val name = exitReasons.getOrNull(reason) ?: "REASON_$reason"
    val detail = description?.let { exitCause.matchEntire(it)?.groupValues?.get(1) }?.takeIf { it != "null" }
    return name + (if (status != 0) " status=$status" else "") + (detail?.let { " $it" } ?: "")
}

private val exitCause = Regex("""(?:stop \S+ due to )?([A-Za-z]{3,40})""")

// 下标就是 ApplicationExitInfo.REASON_* 的值
private val exitReasons = listOf(
    "UNKNOWN", "EXIT_SELF", "SIGNALED", "LOW_MEMORY", "CRASH", "NATIVE_CRASH", "ANR", "INIT_FAILURE",
    "PERMISSION_CHANGE", "EXCESSIVE_RESOURCE", "USER_REQUESTED", "USER_STOPPED", "DEPENDENCY_DIED",
    "SYSTEM_CLEANED", "FREEZER", "PACKAGE_STATE_CHANGE", "PACKAGE_UPDATED",
)
