package dev.gyro.core.model

/**
 * 一个可跳过的区间，语义为半开区间 `[startMs, endMs)`。
 *
 * 片头不一定从 0 开始（冷开场、先 recap 再 OP），片尾也不一定到时长为止（ED 之后还有下集预告），
 * 因此配置必须存两个端点。旧实现只存"长度"，等于把「跳过哪一段」偷换成了「跳过多少秒」。
 */
data class SkipRange(
    val startMs: Long,
    val endMs: Long,
) {
    /** 只有正向且起点非负的区间才生效；`endMs <= startMs` 视为未设置。 */
    val isValid: Boolean
        get() = startMs >= 0L && endMs > startMs

    val lengthMs: Long
        get() = if (isValid) endMs - startMs else 0L

    fun contains(positionMs: Long): Boolean = isValid && positionMs in startMs until endMs

    companion object {
        /** 两个端点都合法的区间，否则返回 null——调用方不需要再判断。 */
        fun of(startMs: Long, endMs: Long): SkipRange? =
            SkipRange(startMs, endMs).takeIf { it.isValid }
    }
}

/** 区间从哪来：用户标定，还是采纳了章节标题的识别结果。 */
enum class SkipSource { MANUAL, ADOPTED_CHAPTER }

/**
 * 一次标定的完整记录。两个区间相互独立，各自可为空。
 */
data class SkipProfile(
    val scopeKey: String,
    val intro: SkipRange? = null,
    val outro: SkipRange? = null,
    val source: SkipSource = SkipSource.MANUAL,
    val updatedAtEpochMs: Long = 0L,
) {
    val hasAnyRange: Boolean
        get() = intro?.isValid == true || outro?.isValid == true
}

/**
 * 作用域 key 的推导规则。
 *
 * 剧集以「父容器」聚合：番剧几乎都是一季一个文件夹，而标题里混着字幕组标记、分辨率与编码，
 * 稳定性远不如目录。拿不到父容器时退回目录名，再拿不到才算无剧集作用域。
 *
 * key 只用于相等比较，不做展示，因此保留 URI 的百分号编码——它本身就是稳定且单射的标识，
 * 解码反而会引入 '+' 与多字节字符的歧义。唯一需要还原的是被编码的分隔符 `%2F`，
 * 否则一整个路径会被当成一段，导致每集都算出不同的「父目录」。
 */
object SkipScopeKeys {

    private const val SERIES_PREFIX = "series:"
    private const val DOCUMENT_MARKER = "/document/"
    private const val TREE_MARKER = "/tree/"
    private const val ENCODED_SLASH = "%2f"
    private const val FILE_SCHEME = "file://"

    /**
     * MediaStore 的 uri 形如 `content://media/external/video/media/123`，末段是行 id 而非文件名，
     * 推导父路径会得到「所有媒体库视频共用的虚拟目录」——直接返回空串，让调用方退回目录名。
     */
    private const val MEDIA_STORE_PREFIX = "content://media/"

    /**
     * 标定作用域只有一层：**所在文件夹**。
     *
     * 用户的文件组织本身就是「一季一个文件夹」，不需要理解更抽象的作用域；逐集标定既少见，
     * 又会和文件夹层互相覆盖。拿不到任何可用的文件夹标识时返回 null —— 该媒体不参与剧集标定，
     * 直接回落到章节识别与全局默认，而不是退化成一个共享的空 key。
     */
    fun series(uriString: String, folderName: String, folderKey: String? = null): String? {
        // 数据源给出的标识最可靠：MediaStore 的 RELATIVE_PATH 能区分同名子目录，uri 推导做不到。
        val explicit = folderKey?.trim().orEmpty()
        if (explicit.isNotEmpty()) return SERIES_PREFIX + explicit

        val parent = parentPath(uriString).trimEnd('/')
        if (parent.isNotBlank()) return SERIES_PREFIX + parent
        val folder = folderName.trim()
        return if (folder.isBlank()) null else SERIES_PREFIX + "folder:" + folder
    }

    /** 从 URI 里尽力取出父容器；取不到返回空串，由调用方降级。 */
    internal fun parentPath(uriString: String): String {
        val trimmed = uriString.trim().substringBefore('?')
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith(MEDIA_STORE_PREFIX, ignoreCase = true)) return ""

        val marker = when {
            trimmed.contains(DOCUMENT_MARKER) -> DOCUMENT_MARKER
            trimmed.contains(TREE_MARKER) -> TREE_MARKER
            else -> null
        }
        val raw = if (marker != null) {
            trimmed.substringAfterLast(marker).replace(ENCODED_SLASH, "/", ignoreCase = true)
        } else {
            trimmed.removePrefix(FILE_SCHEME)
        }
        // 结尾带斜杠表示它本身就是目录，父容器就是它自己。
        val isFolder = raw.endsWith("/")
        val withoutTrailing = raw.trimEnd('/')
        val parent = if (isFolder) {
            withoutTrailing
        } else {
            withoutTrailing.substringBeforeLast('/', missingDelimiterValue = "")
        }
        return parent.trimEnd('/')
    }
}
