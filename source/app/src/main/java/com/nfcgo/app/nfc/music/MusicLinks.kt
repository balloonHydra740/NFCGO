package com.nfcgo.app.nfc.music

import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL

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

    /** 常见分享短链域名：命中即展开；其余未知域名在 detect 失败时也会尝试展开。 */
    private val shortLinkHosts = listOf(
        "163cn.tv", "t.cn", "url.cn", "b23.tv", "dwz.cn", "sourl.cn", "s.id",
        "spotify.link", "t.kugou.com", "t.kuwo.cn", "v.douyin.com", "m.tb.cn",
    )

    /** 从整段口令里抠出第一个 http(s) 链接，忽略前面的介绍文案与后面的来源后缀。 */
    private val urlInText = Regex(
        """https?://[^\s<>"'（）【】《》，。；！？、]+""",
        RegexOption.IGNORE_CASE,
    )

    val services: List<MusicService> = listOf(
        MusicService(
            name = "网易云音乐",
            pkg = "com.netease.cloudmusic",
            hosts = listOf("music.163.com", "y.music.163.com"),
            idPatterns = listOf(
                Regex("[?&]id=(\\d+)"),
                Regex("/song/(\\d+)"),
                Regex("/m/song/(\\d+)"),
                Regex("\"songId\"\\s*:\\s*(\\d+)"),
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
                Regex("\"songmid\"\\s*:\\s*\"([A-Za-z0-9]+)\""),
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
                Regex("\"hash\"\\s*:\\s*\"([A-Fa-f0-9]+)\""),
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
            idPatterns = listOf(Regex("[?&]track_id=(\\d+)")),
            buildDeepLink = { id, _ -> "https://music.douyin.com/qishui/share/track?track_id=$id" },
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

    /** 用指定服务识别（不展开），用于判断链接里是否已有曲目 ID。 */
    fun detect(rawUrl: String, service: MusicService?): Resolved? =
        if (service != null) resolve(rawUrl, service) else detect(rawUrl)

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

    /** 从整段分享口令里提取链接；没有链接时返回 null。 */
    fun extractUrl(raw: String): String? = urlInText.find(raw)?.value
        ?.trimEnd(')', ']', '}', '.', ',', ';', '!', '?', '）', '】', '》', '"', '\'')

    /**
     * 是否需要展开链接。判断依据是「当前链接里有没有可识别的曲目 ID」，而不是域名是否认识：
     * 很多分享短链挂在自家域名下（c6.y.qq.com / t1.kugou.com / m.kugou.com/share），
     * 只看域名会误判为已识别而错过展开。
     */
    fun shouldExpand(url: String, service: MusicService? = null): Boolean {
        val host = runCatching {
            Uri.parse(normalize(url)).host?.lowercase()?.removePrefix("www.")
        }.getOrNull() ?: return false
        if (shortLinkHosts.any { host == it || host.endsWith(".$it") }) return true
        // 已知服务域名下，若解析不出曲目 ID 也可能是带分享码的短链，同样展开试试
        val svc = service ?: services.firstOrNull { s ->
            s.hosts.any { h -> host == h.removePrefix("www.") || host.endsWith("." + h.removePrefix("www.")) }
        }
        return if (svc != null) resolve(url, svc).songId == null
        else true
    }

    /**
     * 跟随 301/302 展开短链。系统 HttpURLConnection 足够，不需要浏览器内核；
     * 只读响应头不下载正文。需在 IO 线程调用。
     */
    fun expandShortLink(url: String): Result<String> = runCatching {
        val conn = URL(normalize(url)).openConnection() as HttpURLConnection
        try {
            conn.apply {
                instanceFollowRedirects = true
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("User-Agent", BROWSER_UA)
            }
            val code = conn.responseCode
            check(code in 200..399) { "短链返回 HTTP $code" }
            conn.url.toString()
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 有些分享页不靠 302，而是把曲目 ID 写进 HTML（如酷狗 chain= 分享页）。
     * 抓一小段页面文本，按各服务的 ID 正则找，找到就补成可解析的完整链接。
     * 需在 IO 线程调用；失败返回 null。
     */
    fun probePageForId(url: String): String? {
        val html = runCatching {
            val conn = URL(normalize(url)).openConnection() as HttpURLConnection
            try {
                conn.apply {
                    instanceFollowRedirects = true
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", BROWSER_UA)
                }
                if (conn.responseCode !in 200..399) return null
                conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < MAX_PROBE_BYTES) {
                        val n = input.read(buf, 0, minOf(buf.size, MAX_PROBE_BYTES - total))
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.toString("UTF-8")
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull() ?: return null

        for (svc in services) {
            for (re in svc.idPatterns) {
                val m = re.find(html) ?: continue
                val id = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() } ?: continue
                return when (svc.name) {
                    "网易云音乐" -> "https://music.163.com/#/song?id=$id"
                    "QQ 音乐" -> "https://y.qq.com/n/ryqq/songDetail/$id"
                    "酷狗音乐" -> "https://www.kugou.com/song/#hash=$id"
                    "酷我音乐" -> "https://www.kuwo.cn/play_detail/$id"
                    "汽水音乐" -> "https://music.douyin.com/qishui/share/track?track_id=$id"
                    else -> svc.buildDeepLink(id, url)
                }
            }
        }
        return null
    }

    private const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
    private const val MAX_PROBE_BYTES = 512 * 1024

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
