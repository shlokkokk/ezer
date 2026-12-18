package com.shlok.ezer.core.model

enum class GroupStrategy(val wire: String) {
    
    Failover("failover"),

    
    Weighted("weighted"),

    
    LeastLatency("least-latency"),

    
    CostFirst("cost-first");

    companion object {
        fun of(wire: String?): GroupStrategy = entries.firstOrNull { it.wire == wire } ?: Failover
    }
}

data class GroupMember(
    val configId: String,
    
    val priority: Int = 0,
    
    val weight: Int = 1,
    val enabled: Boolean = true,
    
    val reasoningEffort: String? = null,
    
    val costRank: Int? = null,
)

data class GroupLimits(
    val requestsPerMinute: Int? = null,
    val maxConcurrent: Int? = null,
    val dailyTokens: Long? = null,
    val dailyCostMicros: Long? = null,
)

data class ModelGroup(
    val id: String,
    val name: String,
    val strategy: GroupStrategy = GroupStrategy.Failover,
    val members: List<GroupMember> = emptyList(),
    
    val sticky: Boolean = true,
    
    val raceReadOnly: Boolean = false,
    val limits: GroupLimits = GroupLimits(),
) {
    val enabledMembers: List<GroupMember> get() = members.filter { it.enabled }

    
    fun usableFor(role: ModelRole, capsOf: (String) -> Capabilities?): Boolean {
        val caps = enabledMembers.mapNotNull { capsOf(it.configId) }
        if (caps.isEmpty()) return false
        return when (role) {
            ModelRole.Main -> caps.all { it.toolCalls }
            ModelRole.Vision -> caps.any { it.vision }
            ModelRole.Light -> true
        }
    }
}

data class MemberKey(val providerId: String, val model: String) {
    override fun toString(): String = if (providerId.isEmpty()) model else "$providerId/$model"
}

data class ModelNeed(
    val toolCalls: Boolean = false,
    val vision: Boolean = false,
    val images: Int = 0,
    
    val estimatedTokens: Int = 0,
)
