# NFCGO

安卓原生 NFC 工具：读卡、卡包、复制、NDEF 写入，以及面向门禁 / 智能卡安全测试的攻击与模拟能力（需有授权）。
Jetpack Compose + Material 3，单 Activity。核心功能离线可用；仅「音乐 / 主流媒体」解析短链时按需联网。

- **作者**：荣荣（balloonHydra740）
- **源码**：https://github.com/balloonHydra740/NFCGO
- **许可证**：GNU General Public License v3.0 or later
- **包名**：`balloonHydra740.nfcgo.android.app`
- **版本**：1.3 正式版（versionCode 15）
- **minSdk / targetSdk**：26 / 37

## 功能

### 读取与卡包

- 读取 UID、ATQA/SAK、技术列表、NDEF（文本/URI）；
- MIFARE Classic 整卡转储（默认密钥逐扇区认证、尾块密钥、4K 支持）；
- MIFARE Ultralight / NTAG 按页读取；
- 本地卡包：保存、重命名、删除、详情查看。

### 写入工坊

- 卡片式选择 14 种内容，点卡片进入独立编辑页；
- 文本 / 网址 / 电话 / 短信 / 邮件 / Wi-Fi / 蓝牙 / 启动应用 / 应用捷径 / 音乐 / 名片 / 图片 / 音频 / 文件；
- 已安装应用列表选择或手动输入包名；
- 音乐分享链接 → 深链（网易云 `orpheus://song/<id>`、Spotify `spotify:track:<id>` 等）+ AAR；
- Wi-Fi 支持相机扫码解析二维码、填入当前 SSID、粘贴二维码内容；
- 蓝牙可从系统已配对设备选择，未开启时弹窗引导；
- 图片 WebP 压缩、音频 AAC 转码，按标签容量自动压缩；
- 写入路径 `Ndef` → `NdefFormatable`，写完回读校验。

### 攻击工作台（仅限自有/授权测试）

- 密钥扫描（字典 + UID 派生 + 同卡复用）、KeyA 读尾块取 KeyB；
- 有效期 / 权限位 / 计数伪造、同系统卡差异对比；
- Gen1a / Gen2 / CUID / Gen3 魔法卡写入，块 0 + BCC；
- 终端放行分级策略；
- 协议/PRNG 探测、离线 `mfkey64` 密钥恢复（Crypto1）。

### 设置与其它

- 设置页：深色模式（跟随系统 / 浅色 / 深色）、6 套主题色、关闭写入工坊「复制 / 克隆」建议；
- 「关于」整合在设置页底部（作者、源码、许可证、第三方组件、使用条款）；
- 格式化卡到初始状态（M1 恢复出厂密钥与访问位、NDEF 空白、门禁卡救砖）；
- 写入工坊支持连续写入（同内容连写多张）；
- 首次启动使用条款 + GPL-3.0 许可确认；
- HCE（ISO-DEP / NFC-F）模拟（仅对 CPU 卡终端有效）。

## 安装

发布版 APK 位于 [`app/1.3/NFCGO-v1.3.apk`](app/1.3/NFCGO-v1.3.apk)（含 SHA256SUMS 校验）。

```bash
adb install -r app/1.3/NFCGO-v1.3.apk
```

也可以把 APK 传到手机后手动安装（需允许安装未知来源）。

> 包名从早期内测版 `com.nfcgo.app` 变更为 `balloonHydra740.nfcgo.android.app`，
> 升级前请先卸载旧版；两版数据不互通。

首次启动会显示使用条款与许可证，勾选同意后进入；不同意会跳转系统卸载确认。

## 构建

要求：

- JDK 17+
- Android SDK Platform 37、Build-Tools 37
- Gradle 9.7（`source/` 内自带 wrapper）

```bash
cd source
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug
./gradlew assembleRelease
```

`assembleRelease` 默认使用 debug 签名，方便本地安装；发布签名请在 `source/` 下创建
`keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=signing/release.jks
storePassword=******
keyAlias=nfcgo
keyPassword=******
```

## 权限

| 权限                                | 用途                          |
| --------------------------------- | --------------------------- |
| `NFC`                             | 读取/写入 NFC 标签                |
| `VIBRATE`                         | 操作反馈                        |
| `CAMERA`                          | 扫描 Wi-Fi 二维码                |
| `ACCESS_FINE_LOCATION`            | 读取当前 Wi-Fi 名称（Android 系统限制） |
| `NEARBY_WIFI_DEVICES`             | Android 13+ Wi-Fi 相关        |
| `BLUETOOTH` / `BLUETOOTH_CONNECT` | 读取已配对蓝牙设备                   |
| `REQUEST_DELETE_PACKAGES`         | “不同意条款”时跳转卸载自身              |

## 目录

```
app/1.0/ app/1.1/ app/1.2/ app/1.2.1/ app/1.2.2/ app/1.2.3/ app/1.3/   各版本发布 APK、README 与 SHA256SUMS
source/            完整 Android 工程（可直接用 Android Studio 打开）
docs/              攻击与写入说明、界面截图
tools/             Crypto1 / mfkey64 Python 参考实现（交叉验证）
LICENSE            GPL-3.0 全文
```

## 许可证与免责声明

本项目以 **GNU GPL v3.0-or-later** 发布。你可以自由使用、修改、再分发，但需保留同样的许可证与
版权声明；完整条款见 [LICENSE](LICENSE)。

本应用仅供 NFC 学习、个人卡片管理与**已获授权**的安全测试。请勿用于未经授权的门禁、支付或
身份系统。软件按“现状”提供，不附带任何担保，使用风险由使用者自行承担。

## 第三方组件

- [ZXing Core](https://github.com/zxing/zxing) — Apache-2.0（二维码解码）
- AndroidX / Jetpack Compose — Apache-2.0
- Kotlin / kotlinx.coroutines — Apache-2.0
