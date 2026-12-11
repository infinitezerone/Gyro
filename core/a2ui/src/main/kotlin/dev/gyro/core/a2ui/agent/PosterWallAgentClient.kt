package dev.gyro.core.a2ui.agent

import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.VideoMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 向布局 agent 要一份版式。
 *
 * 契约很小：**发片库的形状，收一份 [PosterWallLayout]**。
 *
 * 为什么发形状而不是全部条目：
 * - 布局决策（几列、怎么分组、按什么排）只取决于片库规模与目录结构，不需要逐条标题；
 * - 上万条条目的 JSON 既慢又贵，而且把文件名发到远端本身就是隐私成本。
 *
 * 为什么收配置而不是 A2UI 消息：消息带 surface 生命周期、无法持久化、也没法让用户手改。
 * 配置落地成 `posterWallLayout` 之后，渲染仍然走本地编译器，agent 挂了墙也不会消失。
 */
object PosterWallAgentClient {

    /**
     * @param query 用户输入的自然语言描述，原样转交 —— agent 怎么理解是它的事。
     * @throws IllegalStateException 端点返回非 2xx，或响应体不是合法的版式配置。
     */
    suspend fun generate(
        endpoint: String,
        query: String,
        items: List<VideoMediaItem>,
    ): PosterWallLayout = withContext(Dispatchers.IO) {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.bufferedWriter().use { writer ->
                writer.write(requestBody(query, items))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "agent returned HTTP $code: ${body.take(180)}" }
            // agent 可能带额外字段（比如解释、置信度），这里只认版式，其余忽略。
            JSON.decodeFromString<PosterWallLayout>(body).normalized()
        } finally {
            connection.disconnect()
        }
    }

    private fun requestBody(query: String, items: List<VideoMediaItem>): String =
        buildJsonObject {
            put("schemaVersion", PosterWallLayout.CURRENT_SCHEMA_VERSION)
            put("query", query)
            putJsonObject("library") {
                put("total", items.size)
                putJsonArray("folders") {
                    items.groupBy { it.folderId }
                        .entries
                        .sortedBy { it.key }
                        .take(MAX_FOLDERS)
                        .forEach { (_, bucket) ->
                            addJsonObject {
                                put("name", bucket.first().folderName)
                                put("count", bucket.size)
                            }
                        }
                }
            }
        }.toString()

    private val JSON = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 够 agent 判断"是单目录还是多目录"即可，再多对它没有信息增量。 */
    private const val MAX_FOLDERS = 64

    /** 真 agent 可能要走一次 LLM，给足首字节时间。 */
    private const val TIMEOUT_MS = 20_000
}
