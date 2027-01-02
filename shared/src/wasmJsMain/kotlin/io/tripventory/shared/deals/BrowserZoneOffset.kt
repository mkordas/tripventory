package io.tripventory.shared.deals

internal actual fun browserZoneOffset(epochMillis: Double, id: String): String? =
    nativeAirportClock(epochMillis,id).substringAfter('|',"").ifEmpty { null }

@OptIn(ExperimentalWasmJsInterop::class)
@JsFun("""(epochMillis, zoneId) => {
  try {
    const parts = new Intl.DateTimeFormat('en-GB', {
      timeZone: zoneId, hour: '2-digit', minute: '2-digit', hourCycle: 'h23', timeZoneName: 'longOffset'
    }).formatToParts(new Date(epochMillis));
    const read = type => parts.find(part => part.type === type)?.value;
    const hour = read('hour'), minute = read('minute'), asGmt = read('timeZoneName');
    if (!/^(?:[01][0-9]|2[0-3])$/.test(hour) || !/^[0-5][0-9]$/.test(minute)) return '';
    const gmt = asGmt?.replace('−', '-');
    if (!/^GMT(?:[+-][0-9]{2}:[0-9]{2}(?::[0-9]{2})?)?$/.test(gmt)) return '';
    return hour + ':' + minute + '|UTC' + (gmt.slice(3) === '+00:00' ? '' : gmt.slice(3));
  } catch (_) {
    return '';
  }
}""")
private external fun nativeAirportClock(epochMillis: Double, zoneId: String): String

fun readBrowserAirportClock(epochMillis: Double, zoneId: String): String = nativeAirportClock(epochMillis,zoneId)
