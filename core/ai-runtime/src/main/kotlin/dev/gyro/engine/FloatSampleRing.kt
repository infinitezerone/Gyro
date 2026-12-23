package dev.gyro.engine

/** Bounded sample history indexed from the last VAD reset. */
internal class FloatSampleRing(capacity: Int) {
    private val samples = FloatArray(capacity.also { require(it > 0) })
    private var head = 0
    private var size = 0
    var endSample: Long = 0L
        private set
    val startSample: Long get() = endSample - size

    fun append(input: FloatArray) {
        if (input.isEmpty()) return
        endSample += input.size
        if (input.size >= samples.size) {
            System.arraycopy(input, input.size - samples.size, samples, 0, samples.size)
            head = 0
            size = samples.size
            return
        }
        val dropped = (size + input.size - samples.size).coerceAtLeast(0)
        head = (head + dropped) % samples.size
        size -= dropped
        val tail = (head + size) % samples.size
        val first = minOf(input.size, samples.size - tail)
        System.arraycopy(input, 0, samples, tail, first)
        if (first < input.size) {
            System.arraycopy(input, first, samples, 0, input.size - first)
        }
        size += input.size
    }

    fun copyRange(from: Long, until: Long): FloatArray? {
        if (from < startSample || until > endSample || until <= from) return null
        val count = (until - from).toInt()
        val offset = (head + (from - startSample).toInt()) % samples.size
        val first = minOf(count, samples.size - offset)
        return FloatArray(count).also { out ->
            System.arraycopy(samples, offset, out, 0, first)
            if (first < count) System.arraycopy(samples, 0, out, first, count - first)
        }
    }

    fun clear() {
        head = 0
        size = 0
        endSample = 0L
    }
}
