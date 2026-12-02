package dev.gyro.core.designsystem

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.io.FileNotFoundException
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 术语门禁：UI 文案只说用户会说的话，不暴露实现名词。
 *
 * 用户不需要知道 `hwdec`、`deband`、`copy-back` 是什么；他们只知道「硬件解码」「色带消除」。
 * 这类漂移靠人工 review 抓不住（改一个面板就会漏一个），所以固化成测试：命中即失败，
 * 并直接给出 key 与命中词。
 *
 * 白名单只放「必须说实现名词」的位置：mpv.conf 编辑器、引擎诊断页 —— 这些是给高级用户
 * 精确配置用的，术语本身就是功能。
 */
class TerminologyTest {

    private data class TermRule(val name: String, val pattern: Regex)

    private val rules = listOf(
        TermRule("hwdec", Regex("(?i)\\bhwdec\\b")),
        TermRule("deband", Regex("(?i)\\bdeband\\b")),
        TermRule("lavfi", Regex("(?i)\\blavfi\\b")),
        TermRule("ffmpeg", Regex("(?i)\\bffmpeg\\b")),
        TermRule("alimiter", Regex("(?i)\\balimiter\\b")),
        TermRule("dynaudnorm", Regex("(?i)\\bdynaudnorm\\b")),
        TermRule("英文缩写开头", Regex("^\\s*(?:HW|SW|CPU|GPU)\\b")),
        TermRule("硬解/软解", Regex("硬解|软解")),
        TermRule("回写", Regex("回写")),
        TermRule("软增益", Regex("软增益")),
        TermRule("源码透传", Regex("源码透传")),
        TermRule("去色带", Regex("去色带")),
    )

    /** key 前缀白名单：面向高级用户的配置与诊断入口。 */
    private val allowedKeyPrefixes = listOf(
        "mpv_config_",
        "settings_mpv_",
        "settings_engine_",
        "stats_",
        "page_stats_",
        "shader_import_glsl",
        "hwdec_badge_",
    )

    private fun findStringsFile(resDirName: String): File {
        val relative = "src/main/res/$resDirName/strings.xml"

        val direct = File(relative)
        if (direct.exists()) return direct

        val fromRoot = File("core/designsystem", relative)
        if (fromRoot.exists()) return fromRoot

        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null && dir.exists()) {
            val candidate = File(dir, "core/designsystem/$relative")
            if (candidate.exists()) return candidate
            val candidateDirect = File(dir, relative)
            if (candidateDirect.exists()) return candidateDirect
            dir = dir.parentFile
        }

        throw FileNotFoundException("Could not locate $relative from ${System.getProperty("user.dir")}")
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        doc.documentElement.normalize()
        val nodes = doc.getElementsByTagName("string")
        val values = linkedMapOf<String, String>()
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element) {
                val name = node.getAttribute("name").trim()
                if (name.isNotEmpty()) values[name] = node.textContent?.trim().orEmpty()
            }
        }
        return values
    }

    private fun isAllowed(key: String): Boolean =
        allowedKeyPrefixes.any { key == it || key.startsWith(it) }

    @Test
    fun `ui copy must not expose implementation jargon`() {
        val violations = mutableListOf<String>()

        listOf("values", "values-en").forEach { resDir ->
            val strings = parseStrings(findStringsFile(resDir))
            strings.forEach { (key, value) ->
                if (isAllowed(key)) return@forEach
                rules.forEach { rule ->
                    if (rule.pattern.containsMatchIn(value)) {
                        violations += "$resDir/$key 命中「${rule.name}」：$value"
                    }
                }
            }
        }

        assertTrue(
            buildString {
                appendLine("以下文案暴露了实现名词，请改成用户词汇（或把 key 加入白名单）：")
                violations.sorted().forEach { appendLine("  - $it") }
            },
            violations.isEmpty(),
        )
    }

    @Test
    fun `decode mode keys keep both locales`() {
        val zh = parseStrings(findStringsFile("values"))
        val en = parseStrings(findStringsFile("values-en"))
        val decodeKeys = zh.keys.filter { it.startsWith("hwdec_") || it.startsWith("settings_hwdec") }

        assertTrue("解码模式相关文案不应为空", decodeKeys.isNotEmpty())
        val missing = decodeKeys.filterNot { en.containsKey(it) }
        assertTrue("英文侧缺少解码模式文案：$missing", missing.isEmpty())
    }
}
