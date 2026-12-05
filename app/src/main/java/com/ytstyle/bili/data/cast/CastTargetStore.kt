package com.ytstyle.bili.data.cast

/**
 * The television this session is "connected" to.
 *
 * 投屏 used to start from the player only: the home header's cast button raised
 * a "尚未实现" notice left over from before DLNA existed. The requested
 * behaviour is the one the official app has — connect once from the header, then
 * every video played afterwards goes to that screen by itself — so the choice is
 * kept here, outside any ViewModel, and both screens read it.
 *
 * In memory only: a device found by SSDP is addressed by its `LOCATION` URL,
 * which changes across restarts, so persisting it would produce a row that can
 * never connect.
 */
object CastTargetStore {
    @Volatile
    var renderer: DlnaRenderer? = null
        private set

    val isConnected: Boolean
        get() = renderer != null

    val name: String
        get() = renderer?.name.orEmpty()

    fun connect(device: DlnaRenderer) {
        renderer = device
    }

    fun disconnect() {
        renderer = null
    }
}
