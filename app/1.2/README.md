# NFCGO 1.2（正式版）

| 项目 | 内容 |
|---|---|
| 应用名 | NFCGO |
| 包名 | `balloonHydra740.nfcgo.android.app` |
| 版本 | 1.2（versionCode 11） |
| 构建时间 | 2026-12-13 |
| 文件 | `NFCGO-v1.2.apk` |
| 文件大小 | 约 1.6 MB |
| minSdk / targetSdk | 26 / 37 |
| 签名证书 | CN=balloonHydra740, OU=NFCGO, O=NFCGO, L=CN, ST=CN, C=CN |
| 证书 SHA-256 | `313908a39ed662e10de7e4b37b6478b2fce01565bc3716e1e85afde1b8aac9b1` |
| APK SHA-256 | `4ad0f025a6db9a9fe9dc38657297805d3356bd17c214f49f0e3808095ded5ec5` |

## 安装

```bash
adb install -r NFCGO-v1.2.apk
```

或把 APK 传到手机手动安装。与 1.0 / 1.1 包名、签名一致，可直接覆盖升级，数据保留。

## 校验

```bash
sha256sum -c SHA256SUMS.txt
apksigner verify --print-certs NFCGO-v1.2.apk
```

## 更新内容

见仓库根目录 [CHANGELOG.md](../../CHANGELOG.md) 的 1.2 章节。

## 已知限制

- 手机 HCE 只能模拟 ISO-DEP（CPU 卡）终端，无法模拟 MIFARE Classic 门禁；
  M1 门禁请使用 UID 可写卡（Gen1a / CUID）。
- Android 10+ 不允许应用读取已保存 Wi-Fi 的密码；请用系统分享二维码扫码，或手动填写。
- 492B 的 NTAG213 放不下图片（WebP 编码下限约 600B），图片请用 NTAG215 以上。
- 音乐 / 主流媒体碰卡跳转：默认走标准 https + App Links（最稳）；如只打开 App 不跳内容，
  是 Android AAR 机制与各家 App 的 intent 过滤器所致，可在编辑页切换「强制进 App」模式实测。
- 核心功能离线可用；仅解析分享短链时按需联网。
