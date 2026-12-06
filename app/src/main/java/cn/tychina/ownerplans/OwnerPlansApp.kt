package cn.tychina.ownerplans

import android.app.Application
import android.content.Context
import cn.tychina.ownerplans.data.local.AppDatabase
import cn.tychina.ownerplans.data.remote.ApiClient
import cn.tychina.ownerplans.data.repository.ProjectRepository

/**
 * 手写依赖容器：替换 Hilt / Koin。
 *
 * 依赖链只有三件：Room、ApiClient（指向 Go 后端）、Repository。
 * 客户端不再持有任何 Supabase 客户端或密钥。
 */
class OwnerPlansApp : Application() {

    lateinit var repository: ProjectRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = ProjectRepository(
            dao = AppDatabase.get(this).projectDao(),
            api = ApiClient(),
        )
        // 冷启动拉一次快照 + 建立 SSE 长连接
        repository.start()
    }
}

/** 在 Composable 里拿 Application 级依赖 */
val Context.ownerPlansApp: OwnerPlansApp
    get() = applicationContext as OwnerPlansApp
