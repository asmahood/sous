package com.asmahood.sous.di

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * System clock that reads the device time zone on every call, so "today" follows
 * the user across zone and DST-rule changes without a process restart.
 * [Clock.systemDefaultZone] would capture the zone once instead.
 */
internal object DeviceClock : Clock() {
    override fun getZone(): ZoneId = ZoneId.systemDefault()

    override fun withZone(zone: ZoneId): Clock = system(zone)

    override fun instant(): Instant = Instant.now()

    override fun millis(): Long = System.currentTimeMillis()
}
