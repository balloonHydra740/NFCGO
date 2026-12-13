package com.nfcgo.app.ui.write

/**
 * 写入内容类型。类型选择页用它渲染卡片，编辑页用它决定展示哪个专用表单。
 *
 * 单独放在这里，是因为导航层（AppRoot）与编辑页（WriterScreen）都要引用。
 */
enum class WriteKind(
    val label: String,
    val desc: String,
    val glyph: String,
    val picker: String? = null,
) {
    Text("文本", "纯文本 + 语言码", "文"),
    Website("网址", "打开网页 / 自定义链接", "网"),
    Phone("电话", "拨号盘直接拨出", "话"),
    Sms("短信", "预填号码与内容", "信"),
    Email("邮件", "收件人 / 主题 / 正文", "邮"),
    Wifi("Wi-Fi", "扫码即连的 WSC 格式", "Wi"),
    Bluetooth("蓝牙", "配对信息（OOB）", "BT"),
    App("启动应用", "包名可手填或选已安装", "应"),
    Shortcut("应用捷径", "深链 + 应用直达", "链"),
    Music("音乐", "粘贴链接，唤起并播放", "乐"),
    MediaLink("主流媒体", "B站/抖音/小红书/YouTube等", "媒"),
    Contact("名片", "vCard 联系人信息", "名"),
    Image("图片", "压缩后写入标签", "图", "image/*"),
    Audio("音频", "转 AAC 后写入", "音", "audio/*"),
    File("文件", "任意 MIME 内容", "件", "*/*");

    val isMedia: Boolean get() = this == Image || this == Audio || this == File
}
