package com.mineserve.ai.runtime.search

import java.util.Locale
import kotlin.math.ln

/**
 * 借鉴 GPT Researcher / RAGFlow 的 Markdown 语义分块器与 BM25 + MMR 相关性重排器：
 * - 切分时保留 Markdown 标题面包屑（headingPath）与完整代码块/表格边界；
 * - 支持 `focus_query`（BM25 + MMR 多样性抽取最相关段落）；
 * - 支持 `search`（精准关键词上下文窗口跳转）与 `offset`（字符区间翻页）。
 */
internal object DocumentChunker {

    private val HEADING_LINE_RE = Regex("""^(#{1,6})\s+(.+)$""")

    fun chunkMarkdown(
        markdown: String,
        maxChunkChars: Int = 1000
    ): List<DocumentChunk> {
        if (markdown.isBlank()) return emptyList()
        val lines = markdown.lines()
        val headingStack = ArrayDeque<Pair<Int, String>>()
        val chunks = mutableListOf<DocumentChunk>()
        val buf = StringBuilder()
        var inCodeFence = false
        var currentHeadingPath = ""

        fun flushChunk() {
            val content = buf.toString().trim()
            buf.setLength(0)
            if (content.isNotEmpty()) {
                chunks += DocumentChunk(
                    index = chunks.size,
                    headingPath = currentHeadingPath,
                    text = content
                )
            }
        }

        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("```")) {
                inCodeFence = !inCodeFence
            }
            if (!inCodeFence) {
                val hm = HEADING_LINE_RE.matchEntire(trimmed)
                if (hm != null) {
                    val existing = buf.toString().trim()
                    val hasBodyContent = existing.lines().any { l ->
                        val t = l.trim()
                        t.isNotEmpty() && !HEADING_LINE_RE.matches(t)
                    }
                    if (hasBodyContent || buf.length >= 80) {
                        flushChunk()
                    }
                    val level = hm.groupValues[1].length
                    val headingText = hm.groupValues[2].trim()
                    while (headingStack.isNotEmpty() && headingStack.last().first >= level) {
                        headingStack.removeLast()
                    }
                    headingStack.addLast(level to headingText)
                    currentHeadingPath = headingStack.joinToString(" > ") { it.second }
                }
            }

            if (buf.isNotEmpty()) buf.append('\n')
            buf.append(line)

            if (!inCodeFence && trimmed.isEmpty() && buf.length >= maxChunkChars) {
                flushChunk()
            } else if (!inCodeFence && buf.length >= (maxChunkChars * 1.45).toInt()) {
                flushChunk()
            }
        }
        flushChunk()
        return chunks
    }

    /**
     * 使用 BM25 + 标题匹配加权 + Maximal Marginal Relevance (MMR) 对分块去重并重排，
     * 避免返回内容高度重复的相邻段落。
     */
    fun rankChunksMmr(
        query: String,
        chunks: List<DocumentChunk>,
        topK: Int = 4,
        lambda: Double = 0.72
    ): List<DocumentChunk> {
        if (chunks.isEmpty() || query.isBlank()) return chunks.take(topK)
        val qTokens = SearchQueryPlanner.tokenize(query).distinct()
        if (qTokens.isEmpty()) return chunks.take(topK)

        val chunkTokens = chunks.map { c ->
            SearchQueryPlanner.tokenize("${c.headingPath}\n${c.text}")
        }
        val docFreq = HashMap<String, Int>()
        for (tokens in chunkTokens) {
            for (t in tokens.distinct()) {
                docFreq[t] = (docFreq[t] ?: 0) + 1
            }
        }
        val avgDl = chunkTokens.map { it.size }.average().coerceAtLeast(1.0)
        val totalDocs = chunks.size.toDouble()
        val k1 = 1.4
        val b = 0.75
        val lowerQuery = query.trim().lowercase(Locale.ROOT)

        val scored = chunks.mapIndexed { idx, chunk ->
            val tokens = chunkTokens[idx]
            val dl = tokens.size.coerceAtLeast(1).toDouble()
            val tfMap = HashMap<String, Int>()
            for (t in tokens) tfMap[t] = (tfMap[t] ?: 0) + 1

            var bm25 = 0.0
            for (qt in qTokens) {
                val tf = (tfMap[qt] ?: 0).toDouble()
                if (tf <= 0.0) continue
                val df = (docFreq[qt] ?: 0).toDouble()
                val idf = ln(1.0 + (totalDocs - df + 0.5) / (df + 0.5))
                bm25 += idf * ((tf * (k1 + 1.0)) / (tf + k1 * (1.0 - b + b * (dl / avgDl))))
            }
            val headingLow = chunk.headingPath.lowercase(Locale.ROOT)
            val headingHits = qTokens.count { it in headingLow }
            val exactBonus = if (lowerQuery.length >= 4 && lowerQuery in chunk.text.lowercase(Locale.ROOT)) 3.5 else 0.0
            val total = bm25 + headingHits * 1.4 + exactBonus
            chunk.copy(score = total)
        }

        val candidates = scored.filter { it.score > 0.0 }.ifEmpty { scored.take(topK) }.toMutableList()
        val maxRel = candidates.maxOf { it.score }.coerceAtLeast(1e-6)
        val selected = mutableListOf<DocumentChunk>()
        val selectedTokenSets = mutableListOf<Set<String>>()

        while (selected.size < topK && candidates.isNotEmpty()) {
            var bestIdx = 0
            var bestMmr = Double.NEGATIVE_INFINITY
            for (i in candidates.indices) {
                val cand = candidates[i]
                val candTokens = SearchQueryPlanner.tokenize(cand.text).toSet()
                val rel = cand.score / maxRel
                val maxSim = if (selectedTokenSets.isEmpty()) 0.0 else {
                    selectedTokenSets.maxOf { jaccard(candTokens, it) }
                }
                val mmr = lambda * rel - (1.0 - lambda) * maxSim
                if (mmr > bestMmr) {
                    bestMmr = mmr
                    bestIdx = i
                }
            }
            val chosen = candidates.removeAt(bestIdx)
            selected += chosen
            selectedTokenSets += SearchQueryPlanner.tokenize(chosen.text).toSet()
        }
        return selected
    }

    fun sliceForToolOutput(
        doc: ExtractedDocument,
        maxChars: Int,
        offset: Int = 0,
        searchKeyword: String = "",
        focusQuery: String = ""
    ): String {
        val text = doc.markdown
        val totalLen = text.length
        val header = buildString {
            appendLine("来源 URL: ${doc.finalUrl}")
            if (doc.title.isNotBlank()) appendLine("标题: ${doc.title}")
            if (doc.publishedAt.isNotBlank()) appendLine("发布时间: ${doc.publishedAt}")
            val flags = buildList {
                if (doc.fromCache) add("缓存命中")
                if (doc.usedReaderFallback) add("Jina Reader 提炼")
                if (doc.isSpaShellSuspected && !doc.usedReaderFallback) add("疑似 SPA 动态页")
            }
            if (flags.isNotEmpty()) appendLine("抓取状态: ${flags.joinToString(" · ")}")
            appendLine("正文总长度: $totalLen 字符")
        }.trimEnd()

        if (focusQuery.isNotBlank()) {
            val chunks = chunkMarkdown(text, maxChunkChars = 950)
            val topChunks = rankChunksMmr(focusQuery, chunks, topK = 5)
            return buildString {
                appendLine(header)
                appendLine("--- 按主题「$focusQuery」BM25+MMR 提炼高相关段落（${topChunks.size}/${chunks.size} 块） ---")
                var used = 0
                for (c in topChunks) {
                    val section = buildString {
                        if (c.headingPath.isNotBlank()) appendLine("### [${c.headingPath}]")
                        appendLine(c.text)
                    }.trim()
                    if (used + section.length > maxChars && used > 0) break
                    appendLine(section)
                    appendLine()
                    used += section.length
                }
            }.trimEnd()
        }

        if (searchKeyword.isNotBlank()) {
            val ranges = findKeywordWindows(text, searchKeyword, maxWindows = 4, totalBudget = maxChars)
            if (ranges.isEmpty()) {
                return buildString {
                    appendLine(header)
                    if (doc.fromCache) {
                        append(
                            "--- 未在全文（共 $totalLen 字符）中找到关键词 \"$searchKeyword\"（缓存命中，已省略重复正文）。" +
                                "该文档内容固定，严禁继续枚举或猜测 search 关键词；如需阅读其余内容请改传 offset 翻页，或直接更换数据源/使用原生工具。 ---"
                        )
                    } else if (totalLen <= maxChars) {
                        appendLine("--- 未找到关键词 \"$searchKeyword\"，已返回完整正文（全文共 $totalLen 字符，确认不包含该词，请勿重复搜索此 URL） ---")
                        append(text)
                    } else {
                        val previewLimit = minOf(maxChars, 1_500)
                        val preview = text.take(previewLimit)
                        appendLine("--- 未找到关键词 \"$searchKeyword\"，仅展示前 ${preview.length}/$totalLen 字符预览（请勿反复猜测关键词；可传 offset=${preview.length} 翻页或换 focus_query） ---")
                        append(preview)
                    }
                }.trimEnd()
            }
            return buildString {
                appendLine(header)
                appendLine("--- 定位到关键词 \"$searchKeyword\"（共 ${ranges.size} 处上下文片段） ---")
                ranges.forEachIndexed { idx, r ->
                    appendLine("[片段 ${idx + 1} @ ${r.first}..${r.last}]")
                    appendLine(text.substring(r.first, r.last + 1))
                    appendLine()
                }
            }.trimEnd()
        }

        val safeOffset = offset.coerceIn(0, (totalLen - 1).coerceAtLeast(0))
        val endOffset = (safeOffset + maxChars).coerceAtMost(totalLen)
        val slice = if (totalLen == 0) "" else text.substring(safeOffset, endOffset)
        return buildString {
            appendLine(header)
            if (safeOffset == 0 && endOffset >= totalLen) {
                appendLine("--- 完整正文 ---")
                append(slice)
            } else {
                appendLine("--- 正文区间 $safeOffset..$endOffset / $totalLen 字符 ---")
                appendLine(slice)
                if (endOffset < totalLen) {
                    append("--- 后续仍有 ${totalLen - endOffset} 字符，可传 offset=$endOffset 翻页，或传 focus_query / search 精确提取 ---")
                }
            }
        }.trimEnd()
    }

    private fun findKeywordWindows(
        text: String,
        keyword: String,
        maxWindows: Int,
        totalBudget: Int
    ): List<IntRange> {
        val lowerText = text.lowercase(Locale.ROOT)
        val lowerKey = keyword.trim().lowercase(Locale.ROOT)
        if (lowerKey.isEmpty()) return emptyList()

        val hits = mutableListOf<Int>()
        var idx = lowerText.indexOf(lowerKey)
        while (idx >= 0 && hits.size < 12) {
            hits += idx
            idx = lowerText.indexOf(lowerKey, idx + lowerKey.length)
        }
        if (hits.isEmpty()) return emptyList()

        val windowSpan = (totalBudget / minOf(hits.size, maxWindows)).coerceIn(450, 2600)
        val half = windowSpan / 2
        val merged = mutableListOf<IntRange>()
        for (pos in hits) {
            val start = (pos - half).coerceAtLeast(0)
            val end = (pos + lowerKey.length + half).coerceAtMost(text.length - 1)
            if (merged.isNotEmpty() && start <= merged.last().last + 80) {
                val prev = merged.removeAt(merged.lastIndex)
                merged += prev.first..maxOf(prev.last, end)
            } else {
                merged += start..end
            }
            if (merged.size >= maxWindows) break
        }
        return merged
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.count { it in b }
        if (inter == 0) return 0.0
        return inter.toDouble() / (a.size + b.size - inter).toDouble()
    }
}
