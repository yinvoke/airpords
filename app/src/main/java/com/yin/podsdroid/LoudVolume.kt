package com.yin.podsdroid

/**
 * 找耳机时把耳机的媒体音量拉到最大，找完恢复。
 * 每个输出设备的音量由系统分开记着，所以只在声音确实走这副耳机时才动；
 * 响到一半断开就先欠着，等耳机重新连上再恢复，不能让下次戴上时还是最大声。
 */
internal class LoudVolume(private val io: Io) {
    interface Io {
        /** 拉高之前的音量；存在本机，App 被杀掉也不丢 */
        var saved: Saved?
        var volume: Int
        val max: Int
        /** 现在的媒体声音是不是从这副耳机出来 */
        fun playsOn(address: String): Boolean
    }

    data class Saved(val address: String, val volume: Int) {
        fun encode() = "$address|$volume"

        companion object {
            fun decode(s: String?): Saved? {
                val volume = s?.substringAfter('|', "")?.toIntOrNull() ?: return null
                return Saved(s.substringBefore('|'), volume)
            }
        }
    }

    fun raise(address: String) {
        if (!io.playsOn(address)) return
        // 上次欠着的还没恢复：那才是用户自己的音量，不能被现在的盖掉
        if (io.saved?.address != address) io.saved = Saved(address, io.volume)
        io.volume = io.max
    }

    /** @return 不用再管了；false 表示耳机不在，等它连上再试 */
    fun restore(): Boolean {
        val s = io.saved ?: return true
        if (!io.playsOn(s.address)) return false
        // 用户中途自己调得更低，就听用户的
        io.volume = minOf(s.volume, io.volume)
        io.saved = null
        return true
    }
}
