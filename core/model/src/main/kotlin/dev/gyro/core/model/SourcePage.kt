package dev.gyro.core.model

/**
 * Paging request, expressed as offset/limit; page-based servers convert it in their implementation.
 *
 * Lives in `:core:model` rather than the network layer: `Page` appears in domain use case results consumed by features,
 * and features depend only on model/domain, never on `:core:network`.
 */
data class PageRequest(
    val offset: Int = 0,
    val limit: Int = DEFAULT_PAGE_SIZE,
) {
    companion object {
        const val DEFAULT_PAGE_SIZE = 100
    }
}

/** One page of results. [nextOffset] null means there are no more. */
data class Page<T>(
    val items: List<T>,
    val nextOffset: Int?,
    /** Non-null only when the source can provide a total count cheaply. */
    val totalCount: Int? = null,
)

/**
 * Paging capability of the source. Must be declared explicitly, otherwise callers assume paging always saves traffic:
 * SMB / WebDAV directory enumeration returns everything at once anyway, so slicing only saves memory.
 */
enum class PagingMode {
    NONE,
    CLIENT_SLICE,
    SERVER,
}
