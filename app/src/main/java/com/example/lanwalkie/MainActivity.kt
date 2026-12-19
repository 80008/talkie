package com.example.lanwalkie

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.net.NetworkInterface
import java.util.Collections

class MainActivity : ComponentActivity() {

    private val audioEngine = AudioEngine()

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "需要麦克风权限才能对讲", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 动态申请麦克风权限
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color(0xFFF5F5F5)
                ) {
                    WalkieTalkieScreen(audioEngine)
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        audioEngine.release()
    }
}

@Composable
fun WalkieTalkieScreen(engine: AudioEngine) {
    val context = LocalContext.current

    var localIp by remember { mutableStateOf(getLocalIpAddress(context)) }
    var status by remember { mutableStateOf("未连接") }
    var targetIp by remember { mutableStateOf("192.168.") }
    var portText by remember { mutableStateOf("8080") }
    var isSpeaking by remember { mutableStateOf(false) }

    // 绑定状态回调
    DisposableEffect(engine) {
        engine.onStatusChanged = { newStatus ->
            status = newStatus
        }
        engine.onLocalIpReady = { ip ->
            localIp = ip
        }
        onDispose {
            engine.onStatusChanged = null
            engine.onLocalIpReady = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // ===== 顶部状态区 =====
        Text(
            text = "LAN对讲",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF333333)
        )

        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "本机 IP: $localIp",
            fontSize = 14.sp,
            color = Color(0xFF555555)
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "状态: $status",
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = when {
                status.contains("已连接") -> Color(0xFF2E7D32)
                status.contains("等待") -> Color(0xFF1565C0)
                status.contains("失败") || status.contains("断开") -> Color(0xFFC62828)
                else -> Color(0xFF555555)
            }
        )

        Spacer(modifier = Modifier.height(20.dp))

        // ===== 输入行 =====
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "对方IP",
                fontSize = 13.sp,
                color = Color(0xFF666666),
                modifier = Modifier.width(48.dp)
            )
            SimpleTextField(
                value = targetIp,
                onValueChange = { targetIp = it },
                modifier = Modifier.weight(1f),
                keyboardType = KeyboardType.Decimal
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "端口",
                fontSize = 13.sp,
                color = Color(0xFF666666),
                modifier = Modifier.width(32.dp)
            )
            SimpleTextField(
                value = portText,
                onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) },
                modifier = Modifier.width(72.dp),
                keyboardType = KeyboardType.Number
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // ===== 按钮行 =====
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CompactButton(
                text = "开启监听",
                modifier = Modifier.weight(1f),
                backgroundColor = Color(0xFF1565C0)
            ) {
                val port = portText.toIntOrNull() ?: 8080
                engine.startServer(port)
            }
            CompactButton(
                text = "连接对方",
                modifier = Modifier.weight(1f),
                backgroundColor = Color(0xFF2E7D32)
            ) {
                val port = portText.toIntOrNull() ?: 8080
                if (targetIp.isBlank() || targetIp == "192.168.") {
                    Toast.makeText(context, "请输入完整的对方 IP", Toast.LENGTH_SHORT).show()
                } else {
                    engine.connectTo(targetIp.trim(), port)
                }
            }
            CompactButton(
                text = "断开",
                modifier = Modifier.weight(1f),
                backgroundColor = Color(0xFFC62828)
            ) {
                engine.disconnect()
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // ===== 底部按住说话区域 =====
        val speakColor = if (isSpeaking) Color(0xFFD32F2F) else Color(0xFF424242)
        val speakText = if (isSpeaking) "正在说话..." else "按住说话"

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(speakColor, RoundedCornerShape(12.dp))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            if (engine.isCurrentlyConnected()) {
                                isSpeaking = true
                                engine.startSpeaking()
                                tryAwaitRelease()
                                isSpeaking = false
                                engine.stopSpeaking()
                            } else {
                                // 未连接时给提示
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = speakText,
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun SimpleTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .background(Color.White, RoundedCornerShape(6.dp))
            .border(1.dp, Color(0xFFCCCCCC), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 14.sp,
                color = Color(0xFF333333)
            ),
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            cursorBrush = SolidColor(Color(0xFF1565C0)),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CompactButton(
    text: String,
    modifier: Modifier = Modifier,
    backgroundColor: Color,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = backgroundColor,
            contentColor = Color.White
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * 获取本机局域网 IPv4 地址
 */
fun getLocalIpAddress(context: Context): String {
    try {
        // 优先尝试 WifiManager
        val wifiManager = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wifiManager != null) {
            @Suppress("DEPRECATION")
            val ip = Formatter.formatIpAddress(wifiManager.connectionInfo.ipAddress)
            if (ip != null && ip != "0.0.0.0") {
                return ip
            }
        }
    } catch (_: Exception) {}

    // 回退到 NetworkInterface
    try {
        val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
        for (intf in interfaces) {
            val addrs = Collections.list(intf.inetAddresses)
            for (addr in addrs) {
                if (!addr.isLoopbackAddress && addr.hostAddress?.indexOf(':') == -1) {
                    val ip = addr.hostAddress
                    if (ip != null && (ip.startsWith("192.168.") ||
                                ip.startsWith("10.") ||
                                ip.startsWith("172."))
                    ) {
                        return ip
                    }
                }
            }
        }
    } catch (_: Exception) {}

    return "未知"
}
