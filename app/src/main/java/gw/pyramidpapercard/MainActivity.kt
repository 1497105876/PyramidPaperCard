package gw.pyramidpapercard

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gw.pyramidpapercard.engine.AutoPlayEngine
import gw.pyramidpapercard.ui.theme.PyramidPaperCardTheme

/** 构建标识：每次改识别/策略就更新，方便确认用户装的哪一版 */
const val BUILD_TAG = "r10-screenfix"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 先预加载点数模板，避免下面 MainScreen 访问 engine 时服务还没连上导致闪退
        EngineHolder.init(applicationContext)
        enableEdgeToEdge()
        setContent {
            PyramidPaperCardTheme { MainScreen() }
        }
    }
}

@Composable
fun MainScreen() {
    val context = LocalContext.current
    val engine = EngineHolder.engine
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { StatusCard() }
        item { FloatingWindowCard(context) }
        item { LiveRecognitionCard() }
        item { SettingsSection(engine) }
        item { LogSection() }
    }
}

@Composable
fun StatusCard() {
    val connected by ServiceHolder.connected
    val fg by ServiceHolder.foregroundPackage
    val capSize by ServiceHolder.lastCaptureSize
    val phase by ServiceHolder.enginePhase
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (connected) Color(0xFFE8F5E9) else Color(0xFFFFEBEE)
        ),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("无障碍服务：${if (connected) "已连接 ✓" else "未连接 ✗"}", fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("引擎状态：$phase", fontWeight = FontWeight.Medium)
            Text("版本：$BUILD_TAG", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF546E7A))
            Text("当前前台包名：$fg", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            Text("截屏尺寸：$capSize", fontSize = 12.sp)
            if (!connected) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "去系统设置开启无障碍权限，找到「金字塔纸牌自动玩」并打开",
                    fontSize = 12.sp, color = Color(0xFFC62828),
                )
            }
        }
    }
}

@Composable
fun FloatingWindowCard(context: android.content.Context) {
    val connected by ServiceHolder.connected
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFE3F2FD)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("悬浮窗控制", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                "点「显示悬浮窗」后切到游戏，点悬浮窗的「开始」自动玩。悬浮窗可拖动。切走游戏前先停止。",
                fontSize = 12.sp, color = Color(0xFF37474F),
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        if (connected) {
                            ServiceHolder.floatingWindow?.show()
                            ServiceHolder.floatingWindow?.refresh()
                        } else {
                            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (connected) "显示悬浮窗" else "去开无障碍")
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("无障碍设置")
                }
            }
            if (connected) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { ServiceHolder.floatingWindow?.hide() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF757575)),
                ) {
                    Text("隐藏悬浮窗", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
fun LiveRecognitionCard() {
    val summary by ServiceHolder.lastScreenState
    val frame by ServiceHolder.frameVersion
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("实时识别（第 $frame 帧）", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            Text(summary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = Color(0xFF455A64))
            Spacer(Modifier.height(8.dp))
            Text(
                "规则：两张点数和=13 消除，K 单消。优先消金字塔上的牌，卡住点 « 翻牌，牌堆循环三次。",
                fontSize = 11.sp, color = Color.Gray,
            )
        }
    }
}

@Composable
fun SettingsSection(engine: AutoPlayEngine) {
    val delay by ServiceHolder.stepDelayMs
    val stuck by ServiceHolder.flipStuckLimit
    val autoRestart by ServiceHolder.autoRestart
    val rDelay by ServiceHolder.restartDelayMs
    var targetPkg by remember { mutableStateOf("com.qcplay.sn") }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("设置", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))

            Text("每步间隔：${delay}ms（抓屏有系统限频，别调太小）", fontSize = 12.sp)
            Slider(
                value = delay.toFloat(),
                onValueChange = { ServiceHolder.stepDelayMs.value = it.toLong() },
                valueRange = 80f..600f,
            )

            Text("卡住阈值：连续翻牌 $stuck 次无消除则重开", fontSize = 12.sp)
            Slider(
                value = stuck.toFloat(),
                onValueChange = { ServiceHolder.flipStuckLimit.value = it.toInt() },
                valueRange = 10f..80f,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = autoRestart,
                    onCheckedChange = { ServiceHolder.autoRestart.value = it },
                )
                Spacer(Modifier.width(8.dp))
                Text("通关/死局后自动重开", fontSize = 12.sp)
            }

            Text("重开等待：${rDelay}ms", fontSize = 12.sp)
            Slider(
                value = rDelay.toFloat(),
                onValueChange = { ServiceHolder.restartDelayMs.value = it.toLong() },
                valueRange = 300f..2000f,
            )

            OutlinedTextField(
                value = targetPkg,
                onValueChange = { targetPkg = it.also { engine.targetPackage = it } },
                label = { Text("目标包名（留空=不检查）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
    }
}

@Composable
fun LogSection() {
    val logs = ServiceHolder.logs
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("日志", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            Column(
                modifier = Modifier.height(180.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            ) {
                if (logs.isEmpty()) {
                    Text("暂无日志", fontSize = 12.sp, color = Color.Gray)
                } else {
                    logs.take(60).forEach { line ->
                        Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }
}
