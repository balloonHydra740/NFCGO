package com.nfcgo.app.data

/**
 * 关于页与首次启动协议共用的文案/链接。
 *
 * 许可：GNU GPL v3.0-or-later（源码仓库里的 LICENSE 为 GPL-3.0 全文）。
 */
object LegalText {

    const val APP_NAME = "NFCGO"
    const val AUTHOR_CN = "荣荣"
    const val AUTHOR_EN = "balloonHydra740"
    const val GITHUB_URL = "https://github.com/balloonHydra740/NFCGO"
    const val LICENSE_NAME = "GNU GPL v3.0-or-later"
    const val LICENSE_URL = "https://www.gnu.org/licenses/gpl-3.0.html"

    val terms: List<Pair<String, String>> = listOf(
        "使用范围" to
            "本应用用于 NFC 学习、个人卡片管理，以及在自有设备或已获得书面授权的环境中进行安全测试。" +
            "请勿将本应用用于他人门禁、支付、身份识别等系统，或任何未经授权的访问。",
        "数据与隐私" to
            "卡片转储、密钥、表单内容全部保存在本机应用私有目录，不会上传到任何服务器。" +
            "仅音乐页解析短链时会向短链服务发起一次网络请求，不上传表单内容。" +
            "应用内打开 GitHub / 许可证链接时会调用系统浏览器。",
        "权限说明" to
            "NFC：读取与写入卡片；相机：扫描 Wi-Fi 二维码；位置：读取当前 Wi-Fi 名称（Android 限制）；" +
            "蓝牙：读取已配对设备信息；网络：仅在音乐页主动点「解析链接」时展开短链。" +
            "权限只在对应功能使用时申请。",
        "许可证" to
            "本应用以 GNU General Public License v3.0 or later 发布。" +
            "你可以自由使用、修改与再分发，但需保留同样的许可证与版权声明。",
        "免责声明" to
            "本应用按“现状”提供，不附带任何担保；使用本应用造成的任何数据丢失、设备损坏或法律风险，" +
            "由使用者自行承担。完整条款见 GPL-3.0 第 15、16 条。",
        "安全提醒" to
            "伪造门禁卡、复制他人卡片可能违反法律或服务条款。请在合法、授权的范围内使用，" +
            "并对自己的行为负责。",
    )
}
