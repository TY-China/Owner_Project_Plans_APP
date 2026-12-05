package cn.tychina.ownerplans

import android.app.Application
import android.content.Context
import cn.tychina.ownerplans.data.local.AppDatabase
import cn.tychina.ownerplans.data.remote.SupabaseModule
import cn.tychina.ownerplans.data.repository.ProjectRepository

/**
 * 手写依赖容器：替换 Hilt / Koin。
 * 只有两个单例（Room、Repository），用 Application 持有完全够用。
 */
class OwnerPlansApp : Application() {

    lateinit var repository: ProjectRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = ProjectRepository(
            dao = AppDatabase.get(this).projectDao(),
            client = SupabaseModule.client,
        )
        // 冷启动兜底拉取 + 建立 Realtime 订阅
        repository.start()
    }
}

/** 在 Composable 里拿 Application 级依赖 */
val Context.ownerPlansApp: OwnerPlansApp
    get() = applicationContext as OwnerPlansApp
