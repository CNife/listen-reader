package com.cnife.listenreader.model

import java.net.URI

object SourceLabels {

    const val TEXT = "粘贴文本"
    const val FILE = "文件"

    fun of(kind: SourceKind, url: String?): String = when (kind) {
        SourceKind.TEXT -> TEXT
        SourceKind.FILE -> FILE
        SourceKind.URL -> fromUrl(url.orEmpty())
    }

    private val sites = mapOf(
        "xueqiu.com" to "雪球",
        "zhuanlan.zhihu.com" to "知乎专栏",
        "zhihu.com" to "知乎",
        "mp.weixin.qq.com" to "微信公众号",
        "sspai.com" to "少数派",
        "juejin.cn" to "稀土掘金",
        "github.com" to "GitHub",
        "medium.com" to "Medium",
        "36kr.com" to "36氪",
        "substack.com" to "Substack",
        "x.com" to "X",
        "twitter.com" to "X",
        "bilibili.com" to "哔哩哔哩",
        "v2ex.com" to "V2EX",
        "jianshu.com" to "简书",
        "cnblogs.com" to "博客园",
        "csdn.net" to "CSDN",
    )

    fun fromUrl(url: String): String {
        val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return "网页"
        var domain = host
        while ('.' in domain) {
            sites[domain]?.let { return it }
            domain = domain.substringAfter('.')
        }
        return host.removePrefix("www.")
    }
}
