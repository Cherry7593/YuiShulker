package org.tsl.yuishulker.core

import java.util.UUID

/**
 * 运行期临时会话令牌：`<serverBootId>:<sessionUuid>`。
 * bootId 每次插件启用随机生成，因此崩服残留的旧令牌一定与当前 bootId 不一致。
 */
data class SessionToken(val bootId: String, val sessionId: UUID) {

    fun encode(): String = "$bootId:$sessionId"

    override fun toString(): String = encode()

    companion object {
        fun parse(raw: String?): SessionToken? {
            if (raw.isNullOrBlank()) return null
            val idx = raw.lastIndexOf(':')
            if (idx <= 0 || idx == raw.length - 1) return null
            val sessionId = runCatching { UUID.fromString(raw.substring(idx + 1)) }.getOrNull() ?: return null
            return SessionToken(raw.substring(0, idx), sessionId)
        }

        fun newBootId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
    }
}

enum class TokenState {
    /** 物品上没有令牌。 */
    NONE,

    /** 令牌属于当前启动周期内仍存活的会话：物品正被打开，禁止再次打开/放置/发射/丢弃。 */
    ACTIVE,

    /** 旧启动周期、格式损坏或会话已不存在：崩服/异常残留，可安全剥离。 */
    STALE,
}

object TokenClassifier {
    fun classify(raw: String?, currentBootId: String, isLiveSession: (UUID) -> Boolean): TokenState {
        if (raw == null) return TokenState.NONE
        val token = SessionToken.parse(raw) ?: return TokenState.STALE
        if (token.bootId != currentBootId) return TokenState.STALE
        return if (isLiveSession(token.sessionId)) TokenState.ACTIVE else TokenState.STALE
    }
}
