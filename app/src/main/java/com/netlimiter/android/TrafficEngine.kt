package com.netlimiter.android

object TrafficEngine {
    init {
        System.loadLibrary("netlimiter_engine")
    }

    external fun setAppRule(uid: Int, blocked: Boolean, downLimitKBps: Long, upLimitKBps: Long)
    external fun processPacket(uid: Int, packetSize: Int, isUpload: Boolean): Long
    external fun getAppStats(uid: Int): LongArray
}
