# LAN对讲 - 纯局域网 TCP 对讲机

无云、无 UDP、纯 TCP 长连接半双工对讲 App。适用于对 UDP/广播/微信语音有限制的局域网环境。

## 功能

- **服务端模式**：开启监听，显示本机局域网 IP，等待对方连接
- **客户端模式**：输入对方 IP + 端口发起 TCP 连接
- **半双工按住说话**：按住底部按钮录音并通过 TCP 实时发送，松开停止
- **防粘包**：每帧音频前加 4 字节 Int 长度头
- **音频参数**：16000Hz / 单声道 / PCM 16bit（Android 原生 AudioRecord + AudioTrack）

## 项目结构

```
LANWalkieTalkie/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── codemagic.yaml
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/example/lanwalkie/
│       │   ├── MainActivity.kt
│       │   └── AudioEngine.kt
│       └── res/values/strings.xml
└── gradle/wrapper/gradle-wrapper.properties
```

## 本地构建

```bash
# 需要 JDK 17 + Android SDK
./gradlew assembleDebug
# APK 输出路径：app/build/outputs/apk/debug/app-debug.apk
```

## Codemagic 自动构建

1. 将整个项目推送到 Git 仓库
2. 在 Codemagic 中添加应用并选择该仓库
3. 使用项目根目录的 `codemagic.yaml`
4. 构建产物会自动包含 debug 与 release APK

## 使用说明

1. 两台手机连接同一局域网（Wi-Fi）
2. 设备 A 点击「开启监听」（默认端口 8080，可改）
3. 设备 B 输入 A 显示的本机 IP 和端口，点击「连接对方」
4. 连接成功后，任意一方按住底部「按住说话」即可对讲
5. 点击「断开」结束会话

## 注意事项

- 必须授予麦克风权限
- 部分路由器/防火墙可能拦截非常用端口，可尝试 443、53317 等
- 仅支持同一局域网内直连，不支持跨网段/公网
- 半双工设计：自己说话时不会播放对方声音，避免回声
