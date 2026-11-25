package ru.ecuev.cityrayfloatingclock

/** A symptom, not proof of operator policy. Unknown results never assert a whitelist. */
internal class WhitelistEvidence {
    enum class Probe { EXPECTED, UNREACHABLE, UNEXPECTED }
    companion object {
        // 200 alone is insufficient: a proxy or login page can return HTML.
        // Local control URLs point to favicons, so require an image MIME type.
        fun classifyHttp(external: Boolean, code: Int, contentType: String?): Probe {
            val mime = contentType.orEmpty().substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
            return when {
                external && code == 204 -> Probe.EXPECTED
                !external && code == 200 && mime.startsWith("image/") -> Probe.EXPECTED
                external && code == 451 -> Probe.UNREACHABLE
                else -> Probe.UNEXPECTED
            }
        }
    }
    private var consecutive = 0
    var suspected = false
        private set

    fun record(local: List<Probe>, external: List<Probe>): Boolean {
        val matches = local.size == 2 && external.size == 2 &&
            local.all { it == Probe.EXPECTED } && external.all { it == Probe.UNREACHABLE }
        consecutive = if (matches) (consecutive + 1).coerceAtMost(2) else 0
        suspected = consecutive >= 2
        return suspected
    }
    fun reset() { consecutive = 0; suspected = false }
}
