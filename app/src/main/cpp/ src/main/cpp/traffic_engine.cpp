#include <jni.h>
#include <unordered_map>
#include <mutex>
#include <chrono>
#include <algorithm>
#include <cstdint>

using Clock = std::chrono::steady_clock;

struct AppTrafficRule {
    bool blocked = false;
    int64_t downLimitBytesPerSec = 0; // 0 = غير محدود
    int64_t upLimitBytesPerSec = 0;   // 0 = غير محدود

    double downTokens = 0.0;
    double upTokens = 0.0;
    Clock::time_point lastUpdate = Clock::now();

    // إحصائيات الاستهلاك التراكمي واللحظي
    uint64_t totalDownBytes = 0;
    uint64_t totalUpBytes = 0;
    uint64_t windowDownBytes = 0;
    uint64_t windowUpBytes = 0;
    uint64_t currentDownSpeed = 0; // Bytes/sec
    uint64_t currentUpSpeed = 0;   // Bytes/sec
    Clock::time_point lastSpeedCalc = Clock::now();
};

static std::unordered_map<int, AppTrafficRule> g_rules;
static std::mutex g_mutex;

static void updateStatsAndTokens(AppTrafficRule& rule, Clock::time_point now) {
    double elapsedSec = std::chrono::duration<double>(now - rule.lastUpdate).count();
    if (elapsedSec > 0.0) {
        if (rule.downLimitBytesPerSec > 0) {
            rule.downTokens = std::min<double>(
                rule.downLimitBytesPerSec,
                rule.downTokens + elapsedSec * rule.downLimitBytesPerSec
            );
        }
        if (rule.upLimitBytesPerSec > 0) {
            rule.upTokens = std::min<double>(
                rule.upLimitBytesPerSec,
                rule.upTokens + elapsedSec * rule.upLimitBytesPerSec
            );
        }
        rule.lastUpdate = now;
    }

    double speedWindowSec = std::chrono::duration<double>(now - rule.lastSpeedCalc).count();
    if (speedWindowSec >= 0.5) {
        rule.currentDownSpeed = static_cast<uint64_t>(rule.windowDownBytes / speedWindowSec);
        rule.currentUpSpeed = static_cast<uint64_t>(rule.windowUpBytes / speedWindowSec);
        rule.windowDownBytes = 0;
        rule.windowUpBytes = 0;
        rule.lastSpeedCalc = now;
    }
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_netlimiter_android_TrafficEngine_setAppRule(
        JNIEnv* env, jobject, jint uid, jboolean blocked, jlong downLimitKBps, jlong upLimitKBps) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto& rule = g_rules[uid];
    rule.blocked = blocked;
    rule.downLimitBytesPerSec = downLimitKBps > 0 ? downLimitKBps * 1024 : 0;
    rule.upLimitBytesPerSec = upLimitKBps > 0 ? upLimitKBps * 1024 : 0;
    if (rule.downLimitBytesPerSec > 0) rule.downTokens = rule.downLimitBytesPerSec;
    if (rule.upLimitBytesPerSec > 0) rule.upTokens = rule.upLimitBytesPerSec;
    rule.lastUpdate = Clock::now();
}

// يرجع: 0 = اسمح بمرور الحزمة، -1 = احظر/أسقط الحزمة، >0 = انتظر هذا العدد من المللي ثانية
JNIEXPORT jlong JNICALL
Java_com_netlimiter_android_TrafficEngine_processPacket(
        JNIEnv* env, jobject, jint uid, jint packetSize, jboolean isUpload) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto now = Clock::now();
    auto& rule = g_rules[uid];

    updateStatsAndTokens(rule, now);

    if (rule.blocked) {
        return -1; // حظر فوري
    }

    if (isUpload) {
        if (rule.upLimitBytesPerSec > 0) {
            if (rule.upTokens < packetSize) {
                double deficit = packetSize - rule.upTokens;
                long waitMs = static_cast<long>((deficit / rule.upLimitBytesPerSec) * 1000.0);
                if (waitMs > 250) return -1; // إسقاط الحزمة الزائدة لتفعيل TCP Congestion Control
                return std::max<long>(1, waitMs);
            }
            rule.upTokens -= packetSize;
        }
        rule.totalUpBytes += packetSize;
        rule.windowUpBytes += packetSize;
    } else {
        if (rule.downLimitBytesPerSec > 0) {
            if (rule.downTokens < packetSize) {
                double deficit = packetSize - rule.downTokens;
                long waitMs = static_cast<long>((deficit / rule.downLimitBytesPerSec) * 1000.0);
                if (waitMs > 250) return -1;
                return std::max<long>(1, waitMs);
            }
            rule.downTokens -= packetSize;
        }
        rule.totalDownBytes += packetSize;
        rule.windowDownBytes += packetSize;
    }

    return 0;
}

JNIEXPORT jlongArray JNICALL
Java_com_netlimiter_android_TrafficEngine_getAppStats(JNIEnv* env, jobject, jint uid) {
    std::lock_guard<std::mutex> lock(g_mutex);
    auto now = Clock::now();
    auto it = g_rules.find(uid);

    jlong stats[4] = {0, 0, 0, 0}; // [downSpeed, upSpeed, totalDown, totalUp]
    if (it != g_rules.end()) {
        updateStatsAndTokens(it->second, now);
        stats[0] = static_cast<jlong>(it->second.currentDownSpeed);
        stats[1] = static_cast<jlong>(it->second.currentUpSpeed);
        stats[2] = static_cast<jlong>(it->second.totalDownBytes);
        stats[3] = static_cast<jlong>(it->second.totalUpBytes);
    }

    jlongArray result = env->NewLongArray(4);
    env->SetLongArrayRegion(result, 0, 4, stats);
    return result;
}

}
