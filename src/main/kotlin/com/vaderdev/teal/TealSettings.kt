package com.vaderdev.teal

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.vaderdev.teal.debug.HostEndpoint

/** Application-wide Teal settings, edited in [TealConfigurable]. */
@Service(Service.Level.APP)
@State(name = "TealSettings", storages = [Storage("teal.xml")])
class TealSettings : SimplePersistentStateComponent<TealSettings.SettingsState>(TealSettings.SettingsState()) {

    class SettingsState : BaseState() {
        var luaInterpreter by string()
        var tlSource by enum(TlLibrary.Source.AUTO)
        var tlFile by string()
        var hostWaitSeconds by property(HostEndpoint.DEFAULT_WAIT_SECONDS)
        var hostWaitUntilStopped by property(false)
    }

    /** Path of the Lua interpreter that runs the Teal server; blank to auto-detect. */
    var luaInterpreter: String
        get() = state.luaInterpreter.orEmpty()
        set(value) {
            state.luaInterpreter = value.trim().ifEmpty { null }
        }

    var tlSource: TlLibrary.Source
        get() = state.tlSource
        set(value) {
            state.tlSource = value
        }

    /** The tl.lua for [TlLibrary.Source.FILE]; kept while another source is chosen. */
    var tlFile: String
        get() = state.tlFile.orEmpty()
        set(value) {
            state.tlFile = value.trim().ifEmpty { null }
        }

    val tlLibrary: TlLibrary
        get() = TlLibrary(tlSource, tlFile)

    /** The debugger's wait for a Teal run configuration that uses the IDE's; kept while [hostWaitUntilStopped]. */
    var hostWaitSeconds: Int
        get() = state.hostWaitSeconds
        set(value) {
            state.hostWaitSeconds = value
        }

    var hostWaitUntilStopped: Boolean
        get() = state.hostWaitUntilStopped
        set(value) {
            state.hostWaitUntilStopped = value
        }

    /** As [HostEndpoint.waitSeconds] takes it: null waits until stopped. */
    val hostWait: Int?
        get() = hostWaitSeconds.takeUnless { hostWaitUntilStopped }

    companion object {
        fun getInstance(): TealSettings = service()
    }
}
