package cn.tychina.ownerplans.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import cn.tychina.ownerplans.data.model.ChangeType

/**
 * 更新日志四种变更类型的强调色。
 *
 * Miuix 的 Colors 里只有 primary / secondary / error 这类语义槽位，没有「绿/橙/蓝/红」四色，
 * 所以这里给变更类型单独定义一组固定色值（MIUI 风格的克制饱和度），
 * 浅色 / 深色模式下都保持可读。
 */
private val AddedGreen = Color(0xFF12A15B)
private val ChangedOrange = Color(0xFFE08A16)
private val FixedBlue = Color(0xFF3B7DED)
private val RemovedRed = Color(0xFFD93B3B)

@Composable
fun changeTypeColor(type: ChangeType): Color = when (type) {
    ChangeType.ADDED -> AddedGreen
    ChangeType.CHANGED -> ChangedOrange
    ChangeType.FIXED -> FixedBlue
    ChangeType.REMOVED -> RemovedRed
}
