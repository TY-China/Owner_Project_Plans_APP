package cn.tychina.ownerplans.ui.project

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.tychina.ownerplans.data.model.ChangeItem
import cn.tychina.ownerplans.data.model.ChangeType
import cn.tychina.ownerplans.data.model.VersionWithChanges
import cn.tychina.ownerplans.ui.theme.changeTypeColor
import cn.tychina.ownerplans.util.formatReleaseDate
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 更新日志时间线：
 *   - 版本按 released_at 倒序（Repository 已排好）
 *   - 每个版本内部按 Added / Changed / Fixed / Removed 分组
 *   - 左侧圆点 + 竖线，最新版本高亮
 */
@Composable
fun ChangelogTimeline(
    versions: List<VersionWithChanges>,
    modifier: Modifier = Modifier,
) {
    if (versions.isEmpty()) {
        Text(
            text = "暂无更新日志",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = modifier,
        )
        return
    }

    Column(modifier = modifier.fillMaxWidth()) {
        versions.forEachIndexed { index, item ->
            VersionBlock(
                item = item,
                isLatest = index == 0,
                showLine = index != versions.lastIndex,
            )
        }
    }
}

@Composable
private fun VersionBlock(
    item: VersionWithChanges,
    isLatest: Boolean,
    showLine: Boolean,
) {
    val scheme = MiuixTheme.colorScheme

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
    ) {
        // 时间线轨道
        Column(
            modifier = Modifier.width(16.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .size(if (isLatest) 9.dp else 7.dp)
                    .clip(CircleShape)
                    .background(if (isLatest) scheme.primary else scheme.outline),
            )
            if (showLine) {
                Spacer(Modifier.height(2.dp))
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .weight(1f)
                        .background(scheme.dividerLine),
                )
            }
        }

        // 版本内容
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp, bottom = if (showLine) 18.dp else 0.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "v${item.version.version}",
                    style = MiuixTheme.textStyles.title4,
                    color = if (isLatest) scheme.primary else scheme.onSurface,
                )
                if (isLatest) {
                    Spacer(Modifier.width(6.dp))
                    LatestBadge()
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatReleaseDate(item.version.releasedAt),
                    style = MiuixTheme.textStyles.footnote2,
                    color = scheme.onSurfaceVariantSummary,
                )
            }

            item.version.notes?.takeIf { it.isNotBlank() }?.let { notes ->
                Text(
                    text = notes,
                    style = MiuixTheme.textStyles.footnote1,
                    color = scheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            item.groupedChanges.forEach { (type, changes) ->
                ChangeGroup(type = type, items = changes)
            }
        }
    }
}

@Composable
private fun LatestBadge() {
    val scheme = MiuixTheme.colorScheme

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(scheme.primary.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    ) {
        Text(
            text = "最新",
            style = MiuixTheme.textStyles.footnote2,
            color = scheme.primary,
        )
    }
}

@Composable
private fun ChangeGroup(type: ChangeType, items: List<ChangeItem>) {
    val scheme = MiuixTheme.colorScheme
    val accent = changeTypeColor(type)

    Column(modifier = Modifier.padding(top = 10.dp)) {
        Text(
            text = type.label,
            style = MiuixTheme.textStyles.footnote1,
            color = accent,
            fontWeight = FontWeight.SemiBold,
        )
        items.forEach { change ->
            Text(
                text = "· ${change.content}",
                style = MiuixTheme.textStyles.body2,
                color = scheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 2.dp, top = 3.dp),
            )
        }
    }
}
