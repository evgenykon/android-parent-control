package io.github.evgenykon.parentcontrol.child.policy

import android.content.Context
import io.github.evgenykon.parentcontrol.child.core.Prefs
import io.github.evgenykon.parentcontrol.shared.PolicyMsg
import io.github.evgenykon.parentcontrol.shared.Protocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Последняя политика: кэш в prefs + Flow для UI. */
object PolicyStore {
    private val state = MutableStateFlow<PolicyMsg?>(null)
    val policy: StateFlow<PolicyMsg?> = state

    fun load(context: Context): PolicyMsg? {
        val cached = Prefs.of(context).lastPolicyJson ?: return null
        val parsed = runCatching { Protocol.json.decodeFromString(PolicyMsg.serializer(), cached) }.getOrNull() ?: return null
        state.value = parsed
        return parsed
    }

    fun save(context: Context, policy: PolicyMsg) {
        Prefs.of(context).lastPolicyJson = Protocol.json.encodeToString(PolicyMsg.serializer(), policy)
        state.value = policy
    }
}
