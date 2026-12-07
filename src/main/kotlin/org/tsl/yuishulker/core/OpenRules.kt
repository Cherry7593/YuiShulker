package org.tsl.yuishulker.core

enum class OpenDenial {
    ALREADY_OPEN,
    BLACKLISTED_WORLD,
    NOT_SHULKER,

    /** 数量不为 1：拒绝打开，绝不静默修改玩家物品数量。 */
    STACKED,
    COOLDOWN,

    /** 物品带有当前仍存活会话的令牌，只可能是复制品。 */
    ACTIVE_TOKEN,
}

data class OpenRequest(
    val item: ItemFacts?,
    val hasOpenSession: Boolean = false,
    val worldBlocked: Boolean = false,
    val cooldownRemainingMs: Long = 0,
    val tokenState: TokenState = TokenState.NONE,
)

/** 打开前置校验（纯函数），按顺序返回第一个拒绝原因；通过时返回 `null`。 */
object OpenRules {
    fun check(request: OpenRequest): OpenDenial? {
        val item = request.item
        return when {
            request.hasOpenSession -> OpenDenial.ALREADY_OPEN
            request.worldBlocked -> OpenDenial.BLACKLISTED_WORLD
            item == null || !item.isShulker -> OpenDenial.NOT_SHULKER
            item.amount != 1 -> OpenDenial.STACKED
            request.cooldownRemainingMs > 0 -> OpenDenial.COOLDOWN
            request.tokenState == TokenState.ACTIVE -> OpenDenial.ACTIVE_TOKEN
            else -> null
        }
    }
}
