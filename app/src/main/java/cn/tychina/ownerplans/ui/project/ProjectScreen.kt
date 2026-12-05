package cn.tychina.ownerplans.ui.project

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.tychina.ownerplans.data.model.ProjectWithVersions
import cn.tychina.ownerplans.ui.components.StatusBadge
import cn.tychina.ownerplans.util.formatUpdatedAt
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 项目页：纯展示，没有新建 / 编辑 / 删除入口。
 * 点击卡片展开 / 折叠该项目的更新日志时间线（AnimatedVisibility）。
 */
@Composable
fun ProjectScreen(
    projects: List<ProjectWithVersions>,
    modifier: Modifier = Modifier,
    onOpenRelease: () -> Unit,
) {
    // 展开状态按 projectId 记录，跨旋转保留；用 List 是为了直接走 Bundle 的 Serializable 保存
    var expandedIds by rememberSaveable { mutableStateOf(listOf<String>()) }

    if (projects.isEmpty()) {
        EmptyProjects(modifier)
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "hint") {
            Text(
                text = "点击卡片展开更新日志 · 数据由 Realtime 推送",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
            )
        }

        items(items = projects, key = { it.project.id }) { item ->
            val id = item.project.id
            val expanded = expandedIds.contains(id)
            ProjectCard(
                item = item,
                expanded = expanded,
                onToggle = {
                    expandedIds = if (expanded) {
                        expandedIds - id
                    } else {
                        expandedIds + id
                    }
                },
                onOpenRelease = onOpenRelease,
            )
        }

        item(key = "footer") {
            Text(
                text = "数据源 Supabase · 本地缓存 Room",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ProjectCard(
    item: ProjectWithVersions,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenRelease: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme

    // Card 自带的 onClick 重载已经处理了圆角裁剪、内边距和点击语义，
    // 再叠一层 Modifier.clickable 会和它抢手势（且两个重载会产生歧义）。
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onToggle,
    ) {
        // 标题 + 状态标签
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.project.name,
                    style = MiuixTheme.textStyles.title3,
                    color = scheme.onSurface,
                )
                val updated = formatUpdatedAt(item.project.updatedAt)
                if (updated.isNotBlank()) {
                    Text(
                        text = updated,
                        style = MiuixTheme.textStyles.footnote2,
                        color = scheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            StatusBadge(status = item.project.status)
        }

        // 描述：收起时两行截断
        if (item.project.description.isNotBlank()) {
            Text(
                text = item.project.description,
                style = MiuixTheme.textStyles.body2,
                color = scheme.onSurfaceVariantSummary,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        // 版本号列表（简化展示，最新版本突出）
        VersionChips(
            versions = item.versionLabels,
            modifier = Modifier.padding(top = 12.dp),
        )

        // 展开区：更新日志时间线
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column {
                HorizontalDivider(modifier = Modifier.padding(top = 14.dp, bottom = 12.dp))
                ChangelogTimeline(versions = item.versions)
            }
        }

        HorizontalDivider(modifier = Modifier.padding(top = 14.dp))

        // 底部操作条：展开时在更新日志区域最下方给出「查看 Release / 下载」
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (expanded) {
                TextButton(
                    text = "查看 Release / 下载",
                    onClick = onOpenRelease,
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = if (expanded) "收起" else "展开日志",
                style = MiuixTheme.textStyles.footnote2,
                color = scheme.primary,
                modifier = Modifier.padding(end = 4.dp),
            )
        }
    }
}

@Composable
private fun VersionChips(
    versions: List<String>,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme

    if (versions.isEmpty()) {
        Text(
            text = "暂无版本记录",
            style = MiuixTheme.textStyles.footnote2,
            color = scheme.onSurfaceVariantSummary,
            modifier = modifier,
        )
        return
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        versions.take(3).forEachIndexed { index, label ->
            VersionChip(label = "v$label", highlighted = index == 0)
        }
        if (versions.size > 3) {
            Text(
                text = "+${versions.size - 3}",
                style = MiuixTheme.textStyles.footnote2,
                color = scheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun VersionChip(label: String, highlighted: Boolean) {
    val scheme = MiuixTheme.colorScheme
    val background = if (highlighted) scheme.primary.copy(alpha = 0.14f) else scheme.surfaceContainer
    val contentColor = if (highlighted) scheme.primary else scheme.onSurfaceVariantSummary

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote2,
            color = contentColor,
            fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun EmptyProjects(modifier: Modifier = Modifier) {
    val scheme = MiuixTheme.colorScheme

    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(scheme.surfaceContainer),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "暂无项目数据",
            style = MiuixTheme.textStyles.title4,
            color = scheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "请检查 Supabase 配置与网络，或等待首次同步完成",
            style = MiuixTheme.textStyles.footnote1,
            color = scheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
    }
}
