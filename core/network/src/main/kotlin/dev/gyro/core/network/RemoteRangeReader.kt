package dev.gyro.core.network

import dev.gyro.core.model.RemoteSource
import java.io.IOException
import java.io.OutputStream

/** One probe result: total size plus an opaque revision token used to detect remote changes. */
data class RemoteRangeProbe(
    val sizeBytes: Long,
    val version: String? = null,
)

/**
 * 下游输出流写失败（如播放器 Seek 主动关闭本地 HTTP 连接），
 * 供上层区分「远端 SMB 故障」与「本地客户端断开」，避免误清连接与缓存。
 */
internal class ClientWriteAbortedException(cause: IOException) : IOException(cause)

/** 上游 HTTP 探测或读流返回非 2xx 状态码，供中继向 mpv 透传准确的错误状态。 */
internal class UpstreamHttpException(
    val statusCode: Int,
    message: String,
) : IOException(message)

/**
 * 本地中继按偏移读取远端文件的统一接口（目前 SMB），
 * 让「mpv 无法直连」的协议复用同一条 Range 中继链路，为将来扩展协议预留。
 */
interface RemoteRangeReader {

    /** [path]（相对来源根）的字节数；不可得或不存在时返回 <=0。 */
    fun fileSize(source: RemoteSource, path: String): Long

    /**
     * Size and optional revision token (for example an HTTP ETag) for resume bookkeeping.
     * Protocols without a validator use the default: size only, version = null.
     */
    fun probe(source: RemoteSource, path: String): RemoteRangeProbe =
        RemoteRangeProbe(sizeBytes = fileSize(source, path), version = null)

    /**
     * 从 [start] 起向 [output] 写入 [source] 上 [path] 的至多 [length] 字节，返回实际写入数。
     * 传输层失败抛异常，由中继统一处理（连接关闭、mpv 自行重试）。
     */
    fun streamRange(source: RemoteSource, path: String, start: Long, length: Long, output: OutputStream): Long
}
