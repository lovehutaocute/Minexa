package com.mineserve.ai.runtime.search

import java.util.Locale

/**
 * 借鉴 Mozilla Readability 与 Jina Reader 的轻量级 HTML 正文提炼与 Markdown 转换器（纯标准库，零外部依赖）：
 * 1. 先抽取页面元数据（title / og:title / description / published_time）；
 * 2. 彻底剥离注释、script/style/noscript/svg/template（含因字节上限截断的未闭合标签）；
 * 3. 基于「文本密度 vs 链接密度（Link Density）」与语义容器（main/article）剔除导航栏、页脚、侧边栏与广告噪声；
 * 4. 保留标题层级、代码块（```）、行内代码、表格、列表与引用，输出紧凑高信噪比 Markdown；
 * 5. 自动识别需要 JS 渲染的 SPA 空壳或反爬挑战页，触发 Jina Reader 回退。
 */
internal object ReadabilityExtractor {

    data class ExtractionResult(
        val title: String,
        val description: String,
        val publishedAt: String,
        val markdown: String,
        val isSpaShellSuspected: Boolean
    )

    private val TITLE_RE = Regex("""(?is)<title[^>]*>(.*?)</title>""")
    private val OG_TITLE_RE = Regex("""(?is)<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""")
    private val DESC_RE = Regex("""(?is)<meta[^>]+name=["']description["'][^>]+content=["']([^"']+)["']""")
    private val PUB_TIME_RE = Regex("""(?is)<meta[^>]+property=["']article:published_time["'][^>]+content=["']([^"']+)["']""")
    private val BODY_RE = Regex("""(?is)<body[^>]*>(.*?)</body>""")
    private val BODY_OPEN_RE = Regex("""(?is)<body[^>]*>(.*)$""")

    private val NOISE_PAIRED_RE = Regex(
        """(?is)<!--.*?-->|<(script|style|noscript|svg|template|iframe|canvas|video|audio)\b[^>]*>.*?</\1>"""
    )
    private val UNCLOSED_NOISE_TAIL_RE = Regex(
        """(?is)<(script|style|noscript|svg|template)\b[^>]*>.*$"""
    )
    private val CHROME_LANDMARK_RE = Regex(
        """(?is)<(nav|header|footer|aside|form)\b[^>]*>.*?</\1>"""
    )
    private val MAIN_ARTICLE_RE = Regex(
        """(?is)<(main|article)\b[^>]*>(.*?)</\1>"""
    )
    private val BOILERPLATE_ATTR_RE = Regex(
        """(?i)(sidebar|navbar|nav-bar|breadcrumb|cookie|consent|advert|promo|social-share|share-bar|comment-list|related-posts)"""
    )
    private val SPA_ROOT_RE = Regex(
        """(?is)<div[^>]+id=["'](__next|app|root|__nuxt)["'][^>]*>\s*</div>"""
    )
    private val PRE_CODE_RE = Regex(
        """(?is)<pre[^>]*>\s*(?:<code(?:\s+class=["'][^"']*language-([a-z0-9_+-]+)[^"']*["'])?[^>]*>)?(.*?)(?:</code>\s*)?</pre>"""
    )
    private val INLINE_CODE_RE = Regex("""(?is)<code[^>]*>(.*?)</code>""")
    private val HEADING_RE = Regex("""(?is)<h([1-6])[^>]*>(.*?)</h\1>""")
    private val LINK_RE = Regex("""(?is)<a\b[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""")
    private val TABLE_RE = Regex("""(?is)<table\b[^>]*>(.*?)</table>""")
    private val TR_RE = Regex("""(?is)<tr\b[^>]*>(.*?)</tr>""")
    private val CELL_RE = Regex("""(?is)<(th|td)\b[^>]*>(.*?)</\1>""")
    private val BLOCKQUOTE_RE = Regex("""(?is)<blockquote[^>]*>(.*?)</blockquote>""")
    private val LIST_ITEM_RE = Regex("""(?is)<li[^>]*>(.*?)</li>""")
    private val PARAGRAPH_BREAK_RE = Regex("""(?is)</?(p|div|section|article|ul|ol|dl|dt|dd|figure|figcaption|tr|br|hr)\b[^>]*>""")
    private val ANY_TAG_RE = Regex("""<[^>]+>""")

    fun extract(rawHtml: String, pageUrl: String = ""): ExtractionResult {
        val rawTitle = decodeEntities(
            (TITLE_RE.find(rawHtml)?.groupValues?.getOrNull(1)
                ?: OG_TITLE_RE.find(rawHtml)?.groupValues?.getOrNull(1))
                .orEmpty()
                .replace(ANY_TAG_RE, "")
                .trim()
        )
        val desc = decodeEntities(DESC_RE.find(rawHtml)?.groupValues?.getOrNull(1).orEmpty().trim())
        val pub = PUB_TIME_RE.find(rawHtml)?.groupValues?.getOrNull(1).orEmpty().trim()

        val bodySlice = BODY_RE.find(rawHtml)?.groupValues?.getOrNull(1)
            ?: BODY_OPEN_RE.find(rawHtml)?.groupValues?.getOrNull(1)
            ?: if ("<head" in rawHtml.lowercase(Locale.ROOT) && "<body" !in rawHtml.lowercase(Locale.ROOT)) "" else rawHtml

        val withoutNoise = stripNoiseTags(bodySlice)
        val bodyPlainCheck = withoutNoise.replace(ANY_TAG_RE, " ").replace(Regex("""\s+"""), " ").trim()
        val spaSuspected = isLikelySpaOrChallenge(rawHtml, bodyPlainCheck)

        if (withoutNoise.isBlank()) {
            val fallbackMd = buildString {
                if (rawTitle.isNotBlank()) appendLine("# $rawTitle")
                if (desc.isNotBlank()) appendLine("> $desc")
                append("（页面正文为空，可能为纯前端 SPA 渲染页或动态脚本加载页面）")
            }.trim()
            return ExtractionResult(
                title = rawTitle,
                description = desc,
                publishedAt = pub,
                markdown = fallbackMd,
                isSpaShellSuspected = true
            )
        }

        // 优先尝试提取 <main> / <article> 高权重主体容器，否则回退清洗后的 body
        val primaryHtml = selectMainContainer(withoutNoise)
        val markdownBody = htmlFragmentToMarkdown(primaryHtml, pageUrl)

        val finalMd = buildString {
            if (rawTitle.isNotBlank() && !markdownBody.startsWith("# $rawTitle")) {
                appendLine("# $rawTitle")
                appendLine()
            }
            if (desc.isNotBlank() && desc.length > 20 && !markdownBody.contains(desc.take(30))) {
                appendLine("> $desc")
                appendLine()
            }
            append(markdownBody)
        }.trim()

        return ExtractionResult(
            title = rawTitle,
            description = desc,
            publishedAt = pub,
            markdown = finalMd,
            isSpaShellSuspected = spaSuspected || markdownBody.length < 120
        )
    }

    internal fun stripNoiseTags(fragment: String): String {
        var cleaned = NOISE_PAIRED_RE.replace(fragment, " ")
        cleaned = UNCLOSED_NOISE_TAIL_RE.replace(cleaned, " ")
        cleaned = CHROME_LANDMARK_RE.replace(cleaned, " ")
        return cleaned
    }

    private fun selectMainContainer(cleanedBody: String): String {
        val candidates = MAIN_ARTICLE_RE.findAll(cleanedBody)
            .map { it.groupValues[2] }
            .filter { it.isNotBlank() }
            .toList()
        if (candidates.isEmpty()) return cleanedBody

        val totalBodyTextLen = cleanedBody.replace(ANY_TAG_RE, " ").trim().length.coerceAtLeast(1)
        val scored = candidates.map { frag ->
            val plain = frag.replace(ANY_TAG_RE, " ").replace(Regex("""\s+"""), " ").trim()
            val linkTextLen = LINK_RE.findAll(frag)
                .sumOf { it.groupValues[2].replace(ANY_TAG_RE, "").trim().length }
            val linkDensity = linkTextLen.toDouble() / plain.length.coerceAtLeast(1).toDouble()
            val score = if (linkDensity > 0.6) plain.length * 0.25 else plain.length.toDouble()
            Triple(frag, plain.length, score)
        }.maxByOrNull { it.third } ?: return cleanedBody

        return if (scored.second >= 160 && scored.second >= totalBodyTextLen * 0.22) {
            scored.first
        } else {
            cleanedBody
        }
    }

    internal fun htmlFragmentToMarkdown(fragment: String, baseUrl: String = ""): String {
        // 用占位符保护 <pre> 代码块与 <table> 表格，避免段落折行破坏格式
        val codeBlocks = mutableListOf<String>()
        var working = PRE_CODE_RE.replace(fragment) { m ->
            val lang = m.groupValues[1].trim()
            val rawCode = decodeEntities(m.groupValues[2].replace(ANY_TAG_RE, ""))
                .replace("\r\n", "\n")
                .trim('\n')
            val idx = codeBlocks.size
            codeBlocks += "\n```$lang\n$rawCode\n```\n"
            "\n@@CODE_BLOCK_${idx}@@\n"
        }

        val tables = mutableListOf<String>()
        working = TABLE_RE.replace(working) { m ->
            val mdTable = convertTableToMarkdown(m.groupValues[1])
            if (mdTable.isBlank()) {
                " "
            } else {
                val idx = tables.size
                tables += "\n$mdTable\n"
                "\n@@TABLE_BLOCK_${idx}@@\n"
            }
        }

        working = BLOCKQUOTE_RE.replace(working) { m ->
            val text = cleanInlineText(m.groupValues[1])
            if (text.isBlank()) "" else "\n> ${text.replace("\n", "\n> ")}\n"
        }

        working = HEADING_RE.replace(working) { m ->
            val level = (m.groupValues[1].toIntOrNull() ?: 2).coerceIn(1, 6)
            val title = cleanInlineText(m.groupValues[2])
            if (title.isBlank()) "\n" else "\n${"#".repeat(level)} $title\n"
        }

        working = LIST_ITEM_RE.replace(working) { m ->
            val itemText = convertInlineLinksAndCode(m.groupValues[1], baseUrl)
            if (itemText.isBlank()) "\n" else "\n- $itemText\n"
        }

        working = convertInlineLinksAndCode(working, baseUrl)
        working = PARAGRAPH_BREAK_RE.replace(working, "\n")
        working = ANY_TAG_RE.replace(working, "")
        working = decodeEntities(working)

        // 逐行清理空白、CSS 噪声与低质量导航链接簇（Readability 链接密度启发式）
        val lines = working.lines().mapNotNull { rawLine ->
            val line = rawLine.replace(Regex("""[ \t]+"""), " ").trim()
            when {
                line.isEmpty() -> ""
                looksLikeCssOrScriptNoise(line) -> null
                isBoilerplateNavLine(line) -> null
                else -> line
            }
        }

        var result = lines.joinToString("\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()

        codeBlocks.forEachIndexed { i, block ->
            result = result.replace("@@CODE_BLOCK_${i}@@", block.trim())
        }
        tables.forEachIndexed { i, tbl ->
            result = result.replace("@@TABLE_BLOCK_${i}@@", tbl.trim())
        }
        return result.replace(Regex("""\n{3,}"""), "\n\n").trim()
    }

    private fun convertInlineLinksAndCode(html: String, baseUrl: String): String {
        var s = INLINE_CODE_RE.replace(html) { m ->
            val inner = decodeEntities(m.groupValues[1].replace(ANY_TAG_RE, "")).trim()
            if (inner.isEmpty()) "" else "`$inner`"
        }
        s = LINK_RE.replace(s) { m ->
            val href = m.groupValues[1].trim()
            val label = decodeEntities(m.groupValues[2].replace(ANY_TAG_RE, ""))
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (label.isEmpty()) {
                ""
            } else if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:", true)) {
                label
            } else {
                val resolved = resolveSafeHref(baseUrl, href)
                if (resolved.length > 160) label else "[$label]($resolved)"
            }
        }
        return s
    }

    private fun convertTableToMarkdown(tableInnerHtml: String): String {
        val rows = TR_RE.findAll(tableInnerHtml).map { tr ->
            CELL_RE.findAll(tr.groupValues[1]).map { cell ->
                cleanInlineText(cell.groupValues[2]).replace("|", "\\|").replace("\n", " ")
            }.toList()
        }.filter { it.isNotEmpty() }.toList()
        if (rows.isEmpty()) return ""
        val colCount = rows.maxOf { it.size }.coerceAtMost(8)
        if (colCount == 0) return ""
        val padded = rows.map { row ->
            (0 until colCount).map { idx -> row.getOrElse(idx) { "" } }
        }
        return buildString {
            appendLine("| " + padded.first().joinToString(" | ") + " |")
            appendLine("| " + (0 until colCount).joinToString(" | ") { "---" } + " |")
            padded.drop(1).take(40).forEach { r ->
                appendLine("| " + r.joinToString(" | ") + " |")
            }
        }.trim()
    }

    private fun cleanInlineText(html: String): String =
        decodeEntities(ANY_TAG_RE.replace(html, " "))
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun resolveSafeHref(baseUrl: String, href: String): String {
        if (href.startsWith("http://", true) || href.startsWith("https://", true)) return href
        if (baseUrl.isBlank()) return href
        return runCatching { java.net.URI(baseUrl).resolve(href).toString() }.getOrDefault(href)
    }

    private fun isLikelySpaOrChallenge(rawHtml: String, plainText: String): Boolean {
        val lower = rawHtml.lowercase(Locale.ROOT)
        if ("just a moment..." in lower && "cloudflare" in lower) return true
        if ("enable javascript" in lower && plainText.length < 300) return true
        if (SPA_ROOT_RE.containsMatchIn(rawHtml) && plainText.length < 220) return true
        return false
    }

    private fun looksLikeCssOrScriptNoise(line: String): Boolean {
        if (line.length < 24) return false
        val braceCount = line.count { it == '{' || it == '}' }
        if (braceCount >= 4 && (":" in line || ";" in line)) return true
        if (line.startsWith("@media") || line.startsWith("@keyframes") || line.startsWith("window.__")) return true
        return false
    }

    private fun isBoilerplateNavLine(line: String): Boolean {
        // 识别纯短链接堆砌行（如 "[首页](...) [关于](...) [隐私政策](...)"）
        val linkMatches = Regex("""\[[^\]]{1,20}]\([^)]+\)""").findAll(line).count()
        if (linkMatches >= 4 && line.length < 260) {
            val stripped = line.replace(Regex("""\[[^\]]+]\([^)]+\)"""), "").trim()
            if (stripped.length < 20) return true
        }
        return BOILERPLATE_ATTR_RE.matches(line)
    }

    fun decodeEntities(input: String): String {
        if ('&' !in input) return input
        var s = input
            .replace("&nbsp;", " ")
            .replace("&ensp;", " ")
            .replace("&emsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&middot;", "·")
        s = Regex("""&#x([0-9a-fA-F]{1,6});""").replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.let { code ->
                if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
            } ?: m.value
        }
        s = Regex("""&#(\d{1,7});""").replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.let { code ->
                if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
            } ?: m.value
        }
        return s
    }
}
