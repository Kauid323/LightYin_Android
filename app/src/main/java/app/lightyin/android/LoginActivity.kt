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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class LoginActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DouyinApi.initialize(this)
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
    val context = LocalContext.current
    DouyinApi.initialize(context)
    val scope = rememberCoroutineScope()
    val mobileState = rememberTextFieldState()
    val codeState = rememberTextFieldState()
    var sending by remember { mutableStateOf(false) }
    var loggingIn by remember { mutableStateOf(false) }
    var countdown by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageOk by remember { mutableStateOf(false) }
    var loggedIn by remember { mutableStateOf(DouyinApi.isLoggedIn()) }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1_000)
            countdown -= 1
        }
    }

    fun requestCode() {
        if (sending || countdown > 0) return
        scope.launch {
            sending = true
            message = null
            val result = DouyinApi.sendSmsCode(mobileState.text.toString())
            sending = false
            message = result.message
            messageOk = result.ok
            if (result.ok) countdown = 60 else if (result.retryAfterSeconds > 0) countdown = result.retryAfterSeconds
        }
    }

    fun login() {
        if (loggingIn || sending) return
        scope.launch {
            loggingIn = true
            message = null
            val result = DouyinApi.loginByCode(mobileState.text.toString(), codeState.text.toString())
            loggingIn = false
            message = result.message
            messageOk = result.ok
            if (result.ok) {
                loggedIn = true
                countdown = 0
            } else if (result.retryAfterSeconds > 0) {
                countdown = result.retryAfterSeconds
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            SmallTopAppBar(
                title = "账号登录",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painter = rememberSymbolPainter(MiuixIcons.Symbol.Back), contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 16.dp),
        ) {
            Text("手机号验证码登录", style = MiuixTheme.textStyles.title2)
            Spacer(Modifier.height(6.dp))
            Text(
                "使用抖音精选 App 的通行证接口发送验证码；请求被频控时，请等待提示的秒数后再试。",
                style = MiuixTheme.textStyles.body2,
            )
            Spacer(Modifier.height(16.dp))
            TextField(
                state = mobileState,
                label = "手机号",
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextField(
                    state = codeState,
                    label = "短信验证码",
                    useLabelAsPlaceholder = true,
                    modifier = Modifier.weight(1f),
                )
                ActionText(
                    text = when {
                        sending -> "发送中…"
                        countdown > 0 -> "重新获取(${formatCountdown(countdown)})"
                        else -> "获取验证码"
                    },
                    enabled = !sending && !loggingIn && countdown == 0,
                    onClick = ::requestCode,
                )
            }
            Spacer(Modifier.height(12.dp))
            ActionText(
                text = if (loggingIn) "登录中…" else "登录",
                enabled = !loggingIn && !sending,
                primary = true,
                onClick = ::login,
            )
            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = it,
                    style = MiuixTheme.textStyles.body2.copy(
                        color = if (messageOk) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    ),
                )
            }
            if (loggedIn) {
                Spacer(Modifier.height(8.dp))
                Text("当前已登录，可直接返回浏览。", style = MiuixTheme.textStyles.footnote1)
            }
            Spacer(Modifier.height(26.dp))
            Text("其他方式", style = MiuixTheme.textStyles.subtitle)
            Spacer(Modifier.height(6.dp))
            ActionText(text = "打开抖音精选官方应用登录", enabled = true, onClick = onOfficialLogin)
            if (loggedIn) {
                ActionText(
                    text = "退出登录",
                    enabled = true,
                    onClick = {
                        DouyinApi.logout()
                        loggedIn = false
                        message = "已退出登录。"
                        messageOk = false
                    },
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                "轻音与抖音精选官方客户端互不共享登录状态；登录会话只保存在本机，可以随时退出。",
                style = MiuixTheme.textStyles.footnote1,
            )
        }
    }
}

private fun formatCountdown(seconds: Int): String =
    if (seconds >= 60) "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    else "${seconds}s"

@Composable
private fun ActionText(
    text: String,
    enabled: Boolean,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val style = when {
        !enabled -> MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        primary -> MiuixTheme.textStyles.body2.copy(color = MiuixTheme.colorScheme.primary)
        else -> MiuixTheme.textStyles.body2
    }
    Text(
        text = text,
        style = style,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
    )
}
