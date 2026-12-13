package com.nfcgo.app.nfc.media

import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL

/**
 * 主流媒体解析：把分享口令 / 短链 / 深链变成能写入 NFC 标签的规范链接。
 *
 * 与 [com.nfcgo.app.nfc.music.MusicLinks] 完全独立：音乐走 App 深链播放曲目，
 * 这里走「网页链接 + 可选 App 深链 + 自动 AAR」，覆盖视频、帖子、个人主页与代码仓库。
 *
 * 支持：
 *  1. 整段分享口令 → 抠出其中的 http(s) 链接；
 *  2. 短链（b23.tv / xhslink.com / v.douyin.com / youtu.be …）→ 跟随 301/302 展开；
 *  3. 长链 / 深链 → 按域名与路径正则识别平台、内容类型与 ID；
 *  4. 规范化输出（保留小红书 xsec_token 等必要参数）+ 可选 App 深链。
 */

/** 媒体内容类型，决定深链格式与界面提示。 */
enum class MediaEntryType(val label: String) {
    VIDEO("视频"),
    POST("帖子"),
    PROFILE("个人主页"),
    REPOSITORY("代码仓库"),
    LINK("链接"),
}

data class MediaHit(val type: MediaEntryType, val id: String)

data class MediaService(
    val name: String,
    val pkg: String,
    val hosts: List<String>,
    val shortHosts: List<String> = emptyList(),
    val patterns: List<Pair<Regex, MediaEntryType>> = emptyList(),
    val custom: ((String, Uri) -> MediaHit?)? = null,
    val buildUri: (MediaHit, Uri) -> String = { _, uri -> uri.toString() },
    val buildDeepLink: (MediaHit, Uri) -> String? = { _, _ -> null },
)

object MediaLinks {

    val services: List<MediaService> = listOf(
        MediaService(
            name = "YouTube",
            pkg = "com.google.android.youtube",
            hosts = listOf("youtube.com", "m.youtube.com", "youtu.be"),
            shortHosts = listOf("youtu.be"),
            patterns = listOf(
                Regex("""[?&]v=([A-Za-z0-9_-]{11})""") to MediaEntryType.VIDEO,
                Regex("""youtu\.be/([A-Za-z0-9_-]{11})""") to MediaEntryType.VIDEO,
                Regex("""/channel/(UC[A-Za-z0-9_-]+)""") to MediaEntryType.PROFILE,
                Regex("""/c/([^/?#]+)""") to MediaEntryType.PROFILE,
                Regex("""/@([A-Za-z0-9._-]+)""") to MediaEntryType.PROFILE,
                Regex("""vnd\.youtube://([A-Za-z0-9_-]{11})""") to MediaEntryType.VIDEO,
            ),
            buildUri = { hit, uri ->
                when (hit.type) {
                    MediaEntryType.VIDEO -> "https://www.youtube.com/watch?v=${hit.id}"
                    MediaEntryType.PROFILE ->
                        if (hit.id.startsWith("UC")) "https://www.youtube.com/channel/${hit.id}"
                        else "https://www.youtube.com/@${hit.id}"
                    else -> uri.toString()
                }
            },
            // 官方 scheme，供「强制进 App」模式使用；标准模式仍走 https
            buildDeepLink = { hit, _ ->
                if (hit.type == MediaEntryType.VIDEO) "vnd.youtube://${hit.id}" else null
            },
        ),
        MediaService(
            name = "GitHub",
            pkg = "com.github.android",
            hosts = listOf("github.com"),
            custom = { _, uri ->
                val segs = uri.pathSegments.filter { it.isNotBlank() }
                when (segs.size) {
                    1 -> MediaHit(MediaEntryType.PROFILE, segs[0])
                    2 -> MediaHit(MediaEntryType.REPOSITORY, "${segs[0]}/${segs[1]}")
                    else -> null
                }
            },
            buildUri = { hit, _ -> "https://github.com/${hit.id}" },
        ),
        MediaService(
            name = "X",
            pkg = "com.twitter.android",
            hosts = listOf("x.com", "twitter.com", "mobile.twitter.com"),
            custom = { _, uri ->
                val segs = uri.pathSegments.filter { it.isNotBlank() }
                // 深链形式 twitter://status?id=xxx / twitter://user?screen_name=xxx
                val statusId = uri.getQueryParameter("id")
                val screenName = uri.getQueryParameter("screen_name")
                when {
                    statusId != null && segs.firstOrNull() == "status" ->
                        MediaHit(MediaEntryType.POST, statusId)
                    screenName != null && segs.firstOrNull() == "user" ->
                        MediaHit(MediaEntryType.PROFILE, screenName)
                    segs.size >= 3 && segs[1] == "status" -> MediaHit(MediaEntryType.POST, segs[2])
                    segs.size == 1 && segs[0] != "i" -> MediaHit(MediaEntryType.PROFILE, segs[0])
                    else -> null
                }
            },
            // 不生成 twitter:// 私有 scheme：新版 X App 对它支持不稳（常见症状是只打开 App
            // 却停在首页，不跳到帖子）。改为保留原始 https 路径，交给 X 的 App Links 接管，
            // 实测这是 Android 上落到具体帖子 / 主页最可靠的方式。
            buildUri = { hit, uri ->
                when (hit.type) {
                    MediaEntryType.POST -> {
                        val segs = uri.pathSegments.filter { it.isNotBlank() }
                        val user = segs.getOrNull(0)
                            ?.takeIf { it != "i" && it != "status" && it != "user" }
                        if (user != null && segs.getOrNull(1) == "status") {
                            "https://x.com/$user/status/${hit.id}"
                        } else {
                            "https://x.com/i/status/${hit.id}"
                        }
                    }
                    else -> "https://x.com/${hit.id}"
                }
            },
            buildDeepLink = { hit, _ ->
                when (hit.type) {
                    MediaEntryType.POST -> "twitter://status?id=${hit.id}"
                    MediaEntryType.PROFILE -> "twitter://user?screen_name=${hit.id}"
                    else -> null
                }
            },
        ),
        MediaService(
            name = "哔哩哔哩",
            pkg = "tv.danmaku.bili",
            hosts = listOf("bilibili.com", "space.bilibili.com", "m.bilibili.com"),
            shortHosts = listOf("b23.tv", "bili2233.cn"),
            patterns = listOf(
                Regex("""/video/(BV[0-9A-Za-z]{10})""") to MediaEntryType.VIDEO,
                Regex("""/video/(av\d+)""") to MediaEntryType.VIDEO,
                Regex("""space\.bilibili\.com/(\d+)""") to MediaEntryType.PROFILE,
            ),
            buildUri = { hit, _ ->
                when (hit.type) {
                    MediaEntryType.VIDEO -> "https://www.bilibili.com/video/${hit.id}"
                    MediaEntryType.PROFILE -> "https://space.bilibili.com/${hit.id}"
                    else -> "https://www.bilibili.com"
                }
            },
            buildDeepLink = { hit, _ ->
                when (hit.type) {
                    MediaEntryType.VIDEO -> "bilibili://video/${hit.id}"
                    MediaEntryType.PROFILE -> "bilibili://space/${hit.id}"
                    else -> null
                }
            },
        ),
        MediaService(
            name = "小红书",
            pkg = "com.xingin.xhs",
            hosts = listOf("xiaohongshu.com"),
            shortHosts = listOf("xhslink.com"),
            patterns = listOf(
                Regex("""/explore/([0-9a-fA-F]{24})""") to MediaEntryType.POST,
                Regex("""/discovery/item/([0-9a-fA-F]{24})""") to MediaEntryType.POST,
                Regex("""/user/profile/([0-9a-fA-F]{24})""") to MediaEntryType.PROFILE,
            ),
            // 小红书笔记必须带 xsec_token 才能打开，规范化时保留原 query
            buildUri = { hit, uri ->
                val path = when (hit.type) {
                    MediaEntryType.POST -> "explore/${hit.id}"
                    MediaEntryType.PROFILE -> "user/profile/${hit.id}"
                    else -> return@MediaService uri.toString()
                }
                val q = uri.query?.takeIf { it.isNotBlank() }?.let { "?$it" } ?: ""
                "https://www.xiaohongshu.com/$path$q"
            },
            buildDeepLink = { hit, _ ->
                when (hit.type) {
                    // 小红书 Android 端 scheme 是 xhsdiscovery（不是 iOS 的 xhsdiscover）
                    MediaEntryType.POST -> "xhsdiscovery://item?id=${hit.id}"
                    MediaEntryType.PROFILE -> "xhsdiscovery://user/profile?id=${hit.id}"
                    else -> null
                }
            },
        ),
        MediaService(
            name = "抖音",
            pkg = "com.ss.android.ugc.aweme",
            hosts = listOf("douyin.com", "iesdouyin.com"),
            shortHosts = listOf("v.douyin.com"),
            patterns = listOf(
                Regex("""modal_id=(\d+)""") to MediaEntryType.VIDEO,
                Regex("""/video/(\d+)""") to MediaEntryType.VIDEO,
                Regex("""/share/slides/(\d+)""") to MediaEntryType.VIDEO,
                Regex("""/share/video/(\d+)""") to MediaEntryType.VIDEO,
                Regex("""/user/(MS4w[A-Za-z0-9_-]+)""") to MediaEntryType.PROFILE,
                Regex("""/share/user/([^/?]+)""") to MediaEntryType.PROFILE,
            ),
            buildUri = { hit, _ ->
                when (hit.type) {
                    MediaEntryType.VIDEO -> "https://www.douyin.com/video/${hit.id}"
                    MediaEntryType.PROFILE -> "https://www.douyin.com/user/${hit.id}"
                    else -> "https://www.douyin.com"
                }
            },
            buildDeepLink = { hit, _ ->
                when (hit.type) {
                    // 抖音官方 scheme 是 snssdk1128（不是 aweme）
                    MediaEntryType.VIDEO -> "snssdk1128://aweme/detail/${hit.id}"
                    MediaEntryType.PROFILE -> "snssdk1128://user/profile/${hit.id}"
                    else -> null
                }
            },
        ),
    )

    data class Resolved(
        val service: MediaService,
        val type: MediaEntryType,
        val id: String?,
        val uri: String,
        val deepLink: String?,
        val note: String,
    )

    /** 从整段分享口令里抠出第一个链接：既支持 http(s)，也支持 App 深链 scheme。 */
    private val urlInText = Regex(
        """[A-Za-z][A-Za-z0-9+.-]*://[^\s<>"'（）【】《》，。；！？、]+""",
        RegexOption.IGNORE_CASE,
    )

    fun extractUrl(raw: String): String? = urlInText.find(raw)?.value
        ?.trimEnd(')', ']', '}', '.', ',', ';', '!', '?', '）', '】', '》', '"', '\'')

    fun normalize(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return t
        return if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(t)) t else "https://$t"
    }

    private fun hostOf(url: String): String? =
        runCatching { Uri.parse(normalize(url)).host?.lowercase()?.removePrefix("www.") }.getOrNull()

    private fun matchesHost(host: String, list: List<String>): Boolean =
        list.any { h -> host == h.removePrefix("www.") || host.endsWith("." + h.removePrefix("www.")) }

    /** 是否为已知短链域名。 */
    fun isShortLink(url: String): Boolean {
        val host = hostOf(url) ?: return false
        return services.any { matchesHost(host, it.shortHosts) }
    }

    /** 深链 scheme → 服务（vnd.youtube / twitter / bilibili / xhsdiscover / aweme）。 */
    private val schemeServices = mapOf(
        "vnd.youtube" to "YouTube",
        "twitter" to "X",
        "bilibili" to "哔哩哔哩",
        "xhsdiscover" to "小红书",
        "aweme" to "抖音",
    )

    /** 按域名或深链 scheme 找服务。 */
    fun serviceOf(url: String): MediaService? {
        val scheme = runCatching { Uri.parse(normalize(url)).scheme?.lowercase() }.getOrNull()
        schemeServices[scheme]?.let { name -> serviceByName(name)?.let { return it } }
        val host = hostOf(url) ?: return null
        return services.firstOrNull { matchesHost(host, it.hosts) || matchesHost(host, it.shortHosts) }
    }

    /** 解析链接；不认识的平台返回 null。 */
    fun detect(rawUrl: String, service: MediaService? = null): Resolved? {
        val url = normalize(rawUrl)
        val svc = service ?: serviceOf(url)
            ?: run {
                val host = hostOf(url) ?: return null
                services.firstOrNull { matchesHost(host, it.hosts) || matchesHost(host, it.shortHosts) }
                    // 深链兜底：用正则认平台
                    ?: services.firstOrNull { s -> s.patterns.any { (re, _) -> re.containsMatchIn(url) } }
            } ?: return null
        return resolve(url, svc)
    }

    /** 用指定服务解析：找内容类型与 ID，生成规范链接和可选深链。 */
    fun resolve(rawUrl: String, service: MediaService): Resolved {
        val url = normalize(rawUrl)
        val uri = runCatching { Uri.parse(url) }.getOrNull()
        val fromCustom = uri?.let { service.custom?.invoke(url, it) }
        val hit = fromCustom ?: service.patterns.firstNotNullOfOrNull { (re, type) ->
            re.find(url)?.groupValues?.getOrNull(1)
                ?.takeIf { it.isNotBlank() }
                ?.let { MediaHit(type, it) }
        }

        if (hit == null) {
            return Resolved(
                service, MediaEntryType.LINK, null, url, null,
                "未识别到${service.name}具体内容，写入原链接",
            )
        }
        val canonical = if (uri != null) service.buildUri(hit, uri) else url
        val deep = if (uri != null) service.buildDeepLink(hit, uri) else null
        return Resolved(
            service, hit.type, hit.id, canonical, deep,
            "已识别${service.name}·${hit.type.label}（${hit.id}）",
        )
    }

    /** 跟随 301/302 展开短链。系统 HttpURLConnection 足够，需在 IO 线程调用。 */
    fun expandShortLink(url: String): Result<String> = runCatching {
        val conn = URL(normalize(url)).openConnection() as HttpURLConnection
        try {
            conn.apply {
                instanceFollowRedirects = true
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36",
                )
            }
            val code = conn.responseCode
            check(code in 200..399) { "短链返回 HTTP $code" }
            conn.url.toString()
        } finally {
            conn.disconnect()
        }
    }

    fun serviceByName(name: String): MediaService? = services.firstOrNull { it.name == name }

    /** 供 UI 判断深链能否在本机打开。 */
    fun canOpenLocally(context: android.content.Context, uri: String): Boolean = runCatching {
        val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(uri))
        intent.resolveActivity(context.packageManager) != null
    }.getOrDefault(false)
}
