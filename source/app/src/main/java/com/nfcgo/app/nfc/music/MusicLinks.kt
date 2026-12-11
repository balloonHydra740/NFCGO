package com.nfcgo.app.nfc.music

import android.net.Uri

/**
 * 音乐深链：把用户从 App 里“复制出来的歌曲链接”变成能直接打开音乐 App 的 URI。
 *
 * 两类处理：
 *  1. 已知服务：识别分享链接里的歌曲 ID，生成该 App 的深链（如 Spotify `spotify:track:<id>`、
 *     网易云 `orpheus://song/<id>`），NDEF 里再附一条 AAR 指向包名；
 *  2. 未知服务：原样写入 https 链接，由 App Links 接管，仍可附加 AAR。
 *
 * 说明：具体是否“自动播放”由各音乐 App 的深链行为决定，播放器侧不可控；
 * 已知深链会尽量带上曲目 ID，让 App 直接落到播放页。
 */
data class MusicService(
    val name: String,
    val pkg: String,
    val hosts: List<String>,
    val idPatterns: List<Regex> = emptyList(),
    val buildDeepLink: (id: String, original: String) -> String = { _, original -> original },
    val deepLinkScheme: String? = null,
)

object MusicLinks {

    val services: List<MusicService> = listOf(
        MusicService(
            name = "网易云音乐",
            pkg = "com.netease.cloudmusic",
            hosts = listOf("music.163.com", "y.music.163.com"),
            idPatterns = listOf(
                Regex("[?&]id=(\\d+)"),
                Regex("/song/(\\d+)"),
                Regex("/m/song/(\\d+)"),
            ),
            buildDeepLink = { id, _ -> "orpheus://song/$id" },
            deepLinkScheme = "orpheus",
        ),
        MusicService(
            name = "QQ 音乐",
            pkg = "com.tencent.qqmusic",
            hosts = listOf("y.qq.com", "i.y.qq.com", "c6.y.qq.com"),
            idPatterns = listOf(
                Regex("/songDetail/([A-Za-z0-9]+)"),
                Regex("[?&]songmid=([A-Za-z0-9]+)"),
                Regex("[?&]songid=(\\d+)"),
                Regex("/song/([A-Za-z0-9]+)"),
            ),
            buildDeepLink = { id, original ->
                if (original.contains("/songDetail/")) original
                else "https://y.qq.com/n/ryqq/songDetail/$id"
            },
        ),
        MusicService(
            name = "酷狗音乐",
            pkg = "com.kugou.android",
            hosts = listOf("kugou.com", "m.kugou.com", "www.kugou.com"),
            idPatterns = listOf(
                Regex("[?&#]hash=([A-Fa-f0-9]+)"),
                Regex("/song/#hash=([A-Fa-f0-9]+)"),
            ),
            buildDeepLink = { id, _ -> "https://www.kugou.com/song/#hash=$id" },
        ),
        MusicService(
            name = "酷我音乐",
            pkg = "cn.kuwo.player",
            hosts = listOf("kuwo.cn", "m.kuwo.cn", "www.kuwo.cn"),
            idPatterns = listOf(
                Regex("/play_detail/(\\d+)"),
                Regex("[?&]rid=(\\d+)"),
            ),
            buildDeepLink = { id, _ -> "https://www.kuwo.cn/play_detail/$id" },
        ),
        MusicService(
            name = "Spotify",
            pkg = "com.spotify.music",
            hosts = listOf("open.spotify.com"),
            idPatterns = listOf(Regex("/track/([A-Za-z0-9]+)")),
            buildDeepLink = { id, _ -> "spotify:track:$id" },
            deepLinkScheme = "spotify",
        ),
        MusicService(
            name = "YouTube Music",
            pkg = "com.google.android.apps.youtube.music",
            hosts = listOf("music.youtube.com", "youtube.com", "youtu.be"),
            idPatterns = listOf(
                Regex("[?&]v=([A-Za-z0-9_-]+)"),
                Regex("youtu\\.be/([A-Za-z0-9_-]+)"),
            ),
            buildDeepLink = { id, _ -> "https://music.youtube.com/watch?v=$id" },
        ),
        MusicService(
            name = "Apple Music",
            pkg = "com.apple.android.music",
            hosts = listOf("music.apple.com"),
            idPatterns = listOf(Regex("/song/[^/]+/(\\d+)")),
            buildDeepLink = { _, original -> original },
        ),
        MusicService(
            name = "咪咕音乐",
            pkg = "cmccwm.mobilemusic",
            hosts = listOf("music.migu.cn", "h5.nf.migu.cn"),
            idPatterns = listOf(Regex("/song/(\\d+)"), Regex("[?&]sid=(\\d+)")),
            buildDeepLink = { id, _ -> "https://music.migu.cn/v3/music/song/$id" },
        ),
        MusicService(
            name = "汽水音乐",
            pkg = "com.luna.music",
            hosts = listOf("qishui.douyin.com", "music.douyin.com"),
        ),
    )

    data class Resolved(
        val service: MusicService,
        val songId: String?,
        val uri: String,
        val note: String,
    )

    /** 自动识别链接属于哪个服务，并生成可写入的 URI。 */
    fun detect(rawUrl: String): Resolved? {
        val url = normalize(rawUrl)
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val service = services.firstOrNull { s ->
            s.hosts.any { h -> host == h.removePrefix("www.") || host.endsWith("." + h.removePrefix("www.")) }
        } ?: return null
        return resolve(url, service)
    }

    /** 用指定服务解析；链接与所选服务不一致时仍按所选服务写入原链接。 */
    fun resolve(rawUrl: String, service: MusicService): Resolved {
        val url = normalize(rawUrl)
        val id = service.idPatterns.firstNotNullOfOrNull { re ->
            re.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        }
        if (id == null) {
            return Resolved(
                service = service,
                songId = null,
                uri = url,
                note = "未识别到曲目 ID，写入原链接（由 App Links 打开 ${service.name}）",
            )
        }
        val deep = service.buildDeepLink(id, url)
        val note = if (deep != url) {
            "已解析曲目 ID：$id → ${service.name} 深链"
        } else {
            "已解析曲目 ID：$id（使用原链接打开 ${service.name}）"
        }
        return Resolved(service, id, deep, note)
    }

    /** 用户选了“其他应用”时只保留原链接。 */
    fun passthrough(rawUrl: String, service: MusicService): Resolved = Resolved(
        service = service,
        songId = null,
        uri = normalize(rawUrl),
        note = "写入原链接，由 ${service.name} 的 App Links 接管",
    )

    fun normalize(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return t
        val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)
        return if (hasScheme) t else "https://$t"
    }

    fun serviceByName(name: String): MusicService? = services.firstOrNull { it.name == name }

    /** 供 UI 显示：深链是否能在本机打开。 */
    fun canOpenLocally(context: android.content.Context, uri: String): Boolean = runCatching {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(uri))
        intent.resolveActivity(context.packageManager) != null
    }.getOrDefault(false)
}
