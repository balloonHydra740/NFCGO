# NFCGO 1.1

| 项目 | 内容 |
|---|---|
| 应用名 | NFCGO |
| 包名 | `balloonHydra740.nfcgo.android.app` |
| 版本 | 1.1（versionCode 8） |
| 构建时间 | 2026-12-11 |
| 文件 | `NFCGO-v1.1.apk` |
| 文件大小 | 约 1.7 MB |
| minSdk / targetSdk | 26 / 37 |
| 签名证书 | CN=balloonHydra740, OU=NFCGO, O=NFCGO, L=CN, ST=CN, C=CN |
| 证书 SHA-256 | `313908a39ed662e10de7e4b37b6478b2fce01565bc3716e1e85afde1b8aac9b1` |
| APK SHA-256 | `d901ec617c4f6a3d6562c6266f1b1f5c8001fd9cba5c44509cb3d107acf6cf65` |

## 安装

```bash
adb install -r NFCGO-v1.1.apk
```

或把 APK 传到手机手动安装。与 1.0 包名一致，可直接覆盖升级，数据保留。

## 校验

```bash
apksigner verify --print-certs NFCGO-v1.1.apk
```

## 更新内容

见仓库根目录 [CHANGELOG.md](../../CHANGELOG.md) 的 1.1 章节。

## 已知限制

- 手机 HCE 只能模拟 ISO-DEP（CPU 卡）终端，无法模拟 MIFARE Classic 门禁；
  M1 门禁请使用 UID 可写卡（Gen1a / CUID）。
- Android 10+ 不允许应用读取已保存 Wi-Fi 的密码；请用系统分享二维码扫码，或手动填写。
- 492B 的 NTAG213 放不下图片（WebP 编码下限约 600B），图片请用 NTAG215 以上。
- 音频转码后是否自动播放取决于音乐 App 对深链的处理。
