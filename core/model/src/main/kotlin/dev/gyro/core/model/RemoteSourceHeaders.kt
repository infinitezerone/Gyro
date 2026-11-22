package dev.gyro.core.model

/**
 * WebDAV 自定义请求头的解析与校验。原始格式：每行一条 `Name: value`。
 *
 * mpv 的 loadfile 选项串以逗号分隔条目（值可用引号包裹）；为不依赖引号行为的兜底，
 * 名称与值都禁止包含逗号 —— 保存时校验，解析时兜底丢弃含逗号的条目。
 */
object RemoteSourceHeaders {

    /** 解析 [raw]；格式不合法或含逗号的行被丢弃。返回 (名称, 值) 对。 */
    fun parse(raw: String): List<Pair<String, String>> = raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { line ->
            val idx = line.indexOf(':')
            if (idx <= 0) return@mapNotNull null
            val name = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim()
            if (name.isEmpty() || value.isEmpty() || name.contains(',') || value.contains(',')) {
                null
            } else {
                name to value
            }
        }
        .toList()

    /** 校验 [raw]；不合法时返回错误类别，合法（含空输入）返回 null。 */
    fun validate(raw: String): HeaderError? {
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return null
        for (line in lines) {
            val idx = line.indexOf(':')
            if (idx <= 0) return HeaderError.FORMAT
            val name = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim()
            if (name.isEmpty() || value.isEmpty()) return HeaderError.FORMAT
            if (name.contains(',') || value.contains(',')) return HeaderError.CONTAINS_COMMA
        }
        return null
    }

    enum class HeaderError { FORMAT, CONTAINS_COMMA }
}
