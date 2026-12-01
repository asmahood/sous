package com.asmahood.sous.data.db

import androidx.room.TypeConverter
import com.asmahood.sous.engine.model.InventoryItem
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.json.Json

/**
 * Column conversions. Enums need none: Room stores them by constant name
 * (`GRAM`, `FRIDGE`), which is what the seed database uses.
 */
class Converters {

    @TypeConverter
    fun localDateToEpochDay(date: LocalDate?): Long? = date?.toEpochDay()

    @TypeConverter
    fun epochDayToLocalDate(epochDay: Long?): LocalDate? = epochDay?.let(LocalDate::ofEpochDay)

    @TypeConverter
    fun instantToEpochMillis(instant: Instant?): Long? = instant?.toEpochMilli()

    @TypeConverter
    fun epochMillisToInstant(millis: Long?): Instant? = millis?.let(Instant::ofEpochMilli)

    @TypeConverter
    fun inventoryItemToJson(item: InventoryItem?): String? = item?.let { snapshotJson.encodeToString(it) }

    @TypeConverter
    fun jsonToInventoryItem(json: String?): InventoryItem? = json?.let { snapshotJson.decodeFromString(it) }

    private companion object {
        /** Old snapshots must still load if InventoryItem later drops a field. */
        val snapshotJson = Json { ignoreUnknownKeys = true }
    }
}
