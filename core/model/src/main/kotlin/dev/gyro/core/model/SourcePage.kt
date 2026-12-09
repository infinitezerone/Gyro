package dev.gyro.core.model

/**
 * 分页请求。用 offset/limit 表达，page 型服务端由实现自行换算。
 *
 * 放在 `:core:model` 而不是网络层：`Page` 会出现在 domain 用例的返回值里，被 feature 消费，
 * 而 feature 只依赖 model/domain，不能依赖 `:core:network`。
 */
data class PageRequest(
    val offset: Int = 0,
    val limit: Int = DEFAULT_PAGE_SIZE,
) {
    companion object {
        const val DEFAULT_PAGE_SIZE = 100
    }
}

/** 一页结果。[nextOffset] 为 null 表示没有更多。 */
data class Page<T>(
    val items: List<T>,
    val nextOffset: Int?,
    /** 仅当来源能廉价给出总数时才非空。 */
    val totalCount: Int? = null,
)

/**
 * 来源的分页能力。必须显式声明，否则调用方会以为翻页一定省流量：
 * SMB / WebDAV 的目录枚举本身一次返回全部，切片只省内存。
 */
enum class PagingMode {
    NONE,
    CLIENT_SLICE,
    SERVER,
}
