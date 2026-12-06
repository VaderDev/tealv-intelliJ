package com.spacylab.teal

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service

/** Application-wide Teal settings, edited in [TealConfigurable]. */
@Service(Service.Level.APP)
@State(name = "TealSettings", storages = [Storage("teal.xml")])
class TealSettings : SimplePersistentStateComponent<TealSettings.SettingsState>(TealSettings.SettingsState()) {

    class SettingsState : BaseState() {
        var luaInterpreter by string()
    }

    /** Path of the Lua interpreter that runs the Teal server; blank to auto-detect. */
    var luaInterpreter: String
        get() = state.luaInterpreter.orEmpty()
        set(value) {
            state.luaInterpreter = value.trim().ifEmpty { null }
        }

    companion object {
        fun getInstance(): TealSettings = service()
    }
}
