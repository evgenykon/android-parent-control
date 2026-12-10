package io.github.evgenykon.parentcontrol.parent.state

import io.github.evgenykon.parentcontrol.shared.DeviceView
import kotlinx.coroutines.flow.MutableStateFlow

object ParentState {
    val view = MutableStateFlow<DeviceView?>(null)
    val connected = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    fun apply(view: DeviceView?) {
        this.view.value = view
    }
}
