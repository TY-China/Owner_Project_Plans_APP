package cn.tychina.ownerplans.util

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import cn.tychina.ownerplans.BuildConfig

/**
 * QQ 群跳转。
 *
 * 协议格式固定为：
 *   mqqwpa://im/chat?chat_type=group&uin={群号}&version=1
 *
 * 注意 **必须用 uin 作为群号参数**，不要用 gid / group_uin —— 后者是 TIM / 内部协议字段，
 * QQ 客户端拿到会直接提示「参数错误」。群号来自 BuildConfig.QQ_GROUP_NUMBER（1136863260）。
 *
 * Android 11+ 的包可见性：AndroidManifest.xml 里已声明 <package android:name="com.tencent.mobileqq" />，
 * 否则这里的 resolveActivity() 恒为 null，会把已安装 QQ 的用户误判成「未安装」。
 */
object QqGroupLauncher {

    const val QQ_PACKAGE = "com.tencent.mobileqq"

    /** 群号，也就是 mqqwpa 里的 uin 参数 */
    val groupNumber: String get() = BuildConfig.QQ_GROUP_NUMBER

    /** uin 参数 = 群号 */
    fun buildUri(groupNumber: String = BuildConfig.QQ_GROUP_NUMBER): Uri =
        Uri.parse("mqqwpa://im/chat?chat_type=group&uin=$groupNumber&version=1")

    /** @return true 表示成功拉起 QQ；false 表示未安装 / 无法处理该协议 */
    fun open(
        context: Context,
        groupNumber: String = BuildConfig.QQ_GROUP_NUMBER,
    ): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, buildUri(groupNumber))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (!canHandle(context, intent)) return false

        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun canHandle(context: Context, intent: Intent): Boolean {
        val pm = context.packageManager
        // 首选需求里要求的 resolveActivity 判定
        if (pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null) return true
        // 部分 QQ 版本的 mqqwpa 过滤器没有声明 CATEGORY_DEFAULT，用 0 标志再兜一次
        if (pm.queryIntentActivities(intent, 0).isNotEmpty()) return true
        // 最后直接用包名判活（同样依赖 <queries> 声明）
        return runCatching { pm.getPackageInfo(QQ_PACKAGE, 0) }.isSuccess
    }
}
