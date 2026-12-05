package cn.tychina.ownerplans

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import cn.tychina.ownerplans.ui.AppRoot
import cn.tychina.ownerplans.ui.theme.AppTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repository = ownerPlansApp.repository

        setContent {
            AppTheme {
                AppRoot(repository = repository)
            }
        }
    }
}
