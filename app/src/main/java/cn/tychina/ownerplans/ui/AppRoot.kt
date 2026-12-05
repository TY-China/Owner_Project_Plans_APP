package cn.tychina.ownerplans.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.tychina.ownerplans.BuildConfig
import cn.tychina.ownerplans.data.repository.ProjectRepository
import cn.tychina.ownerplans.ui.about.AboutScreen
import cn.tychina.ownerplans.ui.project.ProjectScreen
import cn.tychina.ownerplans.util.QqGroupLauncher
import cn.tychina.ownerplans.util.openInBrowser
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 底部两个 Tab，不引 Navigation Compose，直接 when (selectedTab) 切换。
 * 索引 0 = 项目，索引 1 = 关于（与需求一致）。
 */
private enum class HomeTab(val label: String, val icon: ImageVector) {
    PROJECTS("项目", Icons.Filled.Home),
    ABOUT("关于", Icons.Filled.Info),
}

@Composable
fun AppRoot(
    repository: ProjectRepository,
    modifier: Modifier = Modifier,
) {
    val projects by repository.projects.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val tabs = HomeTab.entries

    Scaffold(
        modifier = modifier,
        topBar = {
            // SmallTopAppBar 只有 title / navigationIcon / actions，没有 subtitle 参数
            SmallTopAppBar(
                title = tabs[selectedTab].label,
                actions = {
                    Text(
                        text = when (tabs[selectedTab]) {
                            HomeTab.PROJECTS -> "${projects.size} 个"
                            HomeTab.ABOUT -> "v${BuildConfig.VERSION_NAME}"
                        },
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(end = 16.dp),
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = tab.icon,
                        label = tab.label,
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(state = snackbarHostState) },
    ) { innerPadding ->
        when (tabs[selectedTab]) {
            HomeTab.PROJECTS -> ProjectScreen(
                projects = projects,
                modifier = Modifier.padding(innerPadding),
                // 不调 GitHub API，直接交给浏览器 / GitHub App
                onOpenRelease = { context.openInBrowser(BuildConfig.RELEASES_URL) },
            )

            HomeTab.ABOUT -> AboutScreen(
                modifier = Modifier.padding(innerPadding),
                onJoinGroup = {
                    if (!QqGroupLauncher.open(context)) {
                        scope.launch { snackbarHostState.showSnackbar("未检测到手机QQ") }
                    }
                },
            )
        }
    }
}
