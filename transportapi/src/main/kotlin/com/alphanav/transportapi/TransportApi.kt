package com.alphanav.transportapi

/**
 * Контракт будущей передачи данных в часы Suunto Ambit 1.
 *
 * ЭТАП ALPHA-NAV-02: здесь только интерфейсы. Никакой реализации USB/Bluetooth,
 * никакой собственной реализации протокола Suunto быть не должно. Реальный
 * транспорт подключается на следующем этапе и опирается на проверенный протокол
 * (libambit / наработки ambit-nav), а не на код этого модуля.
 */
interface AmbitTransport {

    /** Открыть соединение. Возвращает сведения об устройстве (модель, прошивка). */
    suspend fun connect(): AmbitDeviceInfo

    /** Прочитать точки навигации с часов. */
    suspend fun readWaypoints(): List<AmbitWaypoint>

    /** Записать точки навигации. На этапе 02 не вызывается. */
    suspend fun writeWaypoints(points: List<AmbitWaypoint>): AmbitWriteResult

    /** Установить время часов. */
    suspend fun setTime(epochMillis: Long)

    /** Закрыть соединение. */
    fun close()

    /** Признак открытого соединения. */
    val isConnected: Boolean
}

data class AmbitDeviceInfo(
    val model: String,
    val firmware: String,
    val serial: String? = null,
    val vendorId: Int = 0x1493,
    val productId: Int = 0x0010
)

/**
 * Точка навигации. Имя в протоколе Ambit ограничено 15 символами,
 * координаты передаются как int32 в единицах 1e-7 градуса.
 * Эти ограничения вынесены в контракт заранее, чтобы UI не создавал
 * заведомо непередаваемые имена.
 */
data class AmbitWaypoint(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val type: Int = AmbitWaypointType.WAYPOINT,
    val createdAtMillis: Long? = null
) {
    val wireName: String get() = name.take(15)
    val latE7: Int get() = Math.round(latitude * 1e7).toInt()
    val lonE7: Int get() = Math.round(longitude * 1e7).toInt()
}

object AmbitWaypointType {
    /** movescount_waypoint_type_poi = 26, movescount_waypoint_type_waypoint = 26 по факту
     *  контрольной точки SCHOOL29 (тип WAYPOINT, 26). */
    const val WAYPOINT = 26
}

sealed class AmbitWriteResult {
    data class Ok(val written: Int) : AmbitWriteResult()
    data class Failed(val reason: String) : AmbitWriteResult()
    object NotPermitted : AmbitWriteResult()
}
