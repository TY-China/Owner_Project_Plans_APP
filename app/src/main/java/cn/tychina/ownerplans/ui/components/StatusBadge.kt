package cn.tychina.ownerplans.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import cn.tychina.ownerplans.data.model.ProjectStatus
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 状态标签：活跃 / 维护中 / 归档。
 * 颜色直接取 Miuix 语义槽位（primary / secondary / onSurfaceVariantSummary），
 * 背景用同色 12% 透明度，深浅色模式都自动跟随。
 */
@Composable
fun StatusBadge(
    status: ProjectStatus,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val accent: Color = when (status) {
        ProjectStatus.ACTIVE -> scheme.primary
        ProjectStatus.MAINTAINING -> scheme.secondary
        ProjectStatus.ARCHIVED -> scheme.onSurfaceVariantSummary
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(accent.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(
            text = status.label,
            style = MiuixTheme.textStyles.footnote2,
            color = accent,
        )
    }
}
