package cn.tychina.ownerplans.ui.about

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cn.tychina.ownerplans.BuildConfig
import cn.tychina.ownerplans.R
import cn.tychina.ownerplans.util.QqGroupLauncher
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 关于页：应用信息 + 加入讨论群。
 * 群号走 BuildConfig.QQ_GROUP_NUMBER（1136863260），协议用 uin 参数。
 */
@Composable
fun AboutScreen(
    modifier: Modifier = Modifier,
    onJoinGroup: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 应用图标（mipmap 里的 PNG，painterResource 可直接加载）
        Image(
            painter = painterResource(id = R.mipmap.ic_launcher),
            contentDescription = stringResource(id = R.string.app_name),
            modifier = Modifier
                .size(88.dp)
                .clip(RoundedCornerShape(22.dp)),
        )

        Spacer(Modifier.height(14.dp))

        Text(
            text = stringResource(id = R.string.app_name),
            style = MiuixTheme.textStyles.title1,
            color = scheme.onSurface,
        )

        Spacer(Modifier.height(6.dp))

        // 版本号来自 BuildConfig.VERSION_NAME（app/build.gradle.kts 的 versionName）
        Text(
            text = "版本 ${BuildConfig.VERSION_NAME}",
            style = MiuixTheme.textStyles.footnote1,
            color = scheme.onSurfaceVariantSummary,
        )

        Spacer(Modifier.height(12.dp))

        Text(
            text = "对外展示的项目看板：项目状态、版本与更新日志，\n全部来自 Supabase 实时同步。",
            style = MiuixTheme.textStyles.body2,
            color = scheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(32.dp))

        // “加入讨论群”—— 整张卡片可点
        Card(
            modifier = Modifier.fillMaxWidth(),
            insideMargin = PaddingValues(16.dp),
            pressFeedbackType = PressFeedbackType.Sink,
            onClick = onJoinGroup,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "加入讨论群",
                        style = MiuixTheme.textStyles.title3,
                        color = scheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "QQ 群 ${QqGroupLauncher.groupNumber}",
                        style = MiuixTheme.textStyles.footnote2,
                        color = scheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Image(
                    imageVector = Icons.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(scheme.onSurfaceVariantSummary),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = "点击后通过 mqqwpa 协议唤起 QQ；未安装 QQ 会提示「未检测到手机QQ」。",
            style = MiuixTheme.textStyles.footnote2,
            color = scheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(40.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "TY-China · Owner Project Plans",
                style = MiuixTheme.textStyles.footnote2,
                color = scheme.onSurfaceVariantSummary,
            )
            Text(
                text = "Jetpack Compose · Miuix · Supabase Realtime",
                style = MiuixTheme.textStyles.footnote2,
                color = scheme.onSurfaceVariantSummary,
            )
        }
    }
}
