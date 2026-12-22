package app.lightyin.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class LoginActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MiuixTheme(controller = remember { ThemeController(ColorSchemeMode.System) }) {
                LoginPage(onBack = ::finish, onOfficialLogin = ::openOfficialLogin)
            }
        }
    }

    private fun openOfficialLogin() {
        val packageName = "com.ss.android.yumme.video"
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        if (launch != null) {
            startActivity(launch)
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.douyin.com/download/")))
        }
    }
}

@Composable
private fun LoginPage(onBack: () -> Unit, onOfficialLogin: () -> Unit) {
    Scaffold(modifier = Modifier.fillMaxSize(), topBar = { SmallTopAppBar(title = "账号登录", navigationIcon = {
        Text("‹", style = MiuixTheme.textStyles.title2, modifier = Modifier.clickable(onClick = onBack).padding(horizontal = 16.dp, vertical = 8.dp))
    }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(22.dp), verticalArrangement = Arrangement.Center) {
            Text("使用抖音精选官方应用登录", style = MiuixTheme.textStyles.title2)
            Spacer(Modifier.height(12.dp))
            Text("轻音会打开抖音精选，由官方应用处理账号、密码和验证码。", style = MiuixTheme.textStyles.body1)
            Spacer(Modifier.height(8.dp))
            Text("官方应用的登录状态不会自动共享给轻音；推荐流仍按当前设备注册状态请求。", style = MiuixTheme.textStyles.body2)
            Spacer(Modifier.height(22.dp))
            Text("打开抖音精选", style = MiuixTheme.textStyles.subtitle.copy(color = MiuixTheme.colorScheme.primary),
                modifier = Modifier.clickable(onClick = onOfficialLogin).padding(vertical = 12.dp))
        }
    }
}
