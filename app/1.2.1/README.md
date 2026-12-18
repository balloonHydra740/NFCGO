# NFCGO v1.2.1（测试版）

versionCode 12，签名证书 CN=balloonHydra740（与 1.2 一致，可直接覆盖升级）。

## 本版改动

- 卡片详情页新增「格式化目标卡（初始状态 / 救砖）」：M1 数据块清零、尾块恢复出厂
  密钥 `FFFFFFFFFFFF` + 合法访问位 `FF078069`（UID 保留），NDEF 格式化空白；
  门禁卡改过密钥也能格式化，格式化后可重新写入其它数据。
- 访问位写坏导致认证失败的卡，先用 Gen1a 后门（40/43）解锁绕过认证重写，实现救砖。
- 详情页把「完整复制到新卡（UID + 数据 + 密钥）」提为首个主按钮，一次贴卡完成全镜像克隆。
- 写卡全路径防砖加固：写尾块前校验访问位取反关系（非法拒绝/回退），
  写块 0 前按 UID 重算 BCC。见 `nfc/MifareSafety.kt`。

## 文件

- `NFCGO-v1.2.1.apk` —— release 签名包
- `SHA256SUMS.txt` —— 校验和

## 安装

```bash
adb install -r NFCGO-v1.2.1.apk
```

## 校验

```bash
sha256sum -c SHA256SUMS.txt
```
