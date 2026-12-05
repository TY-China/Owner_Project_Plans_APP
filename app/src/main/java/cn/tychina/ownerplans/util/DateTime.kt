package cn.tychina.ownerplans.util

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val releaseDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd")

/** released_at 兼容 "2024-05-01T10:00:00+08:00" 和 "2024-05-01T02:00:00Z" 两种写法 */
fun parseInstantOrNull(raw: String?): Instant? {
    if (raw.isNullOrBlank()) return null
    return runCatching { OffsetDateTime.parse(raw).toInstant() }
        .recoverCatching { Instant.parse(raw) }
        .getOrNull()
}

fun formatReleaseDate(raw: String?): String {
    val instant = parseInstantOrNull(raw)
        ?: return raw?.take(10).orEmpty()
    return instant.atZone(ZoneId.systemDefault()).toLocalDate().format(releaseDateFormatter)
}

fun formatUpdatedAt(raw: String?): String {
    val date = formatReleaseDate(raw)
    return if (date.isBlank()) "" else "更新于 $date"
}
