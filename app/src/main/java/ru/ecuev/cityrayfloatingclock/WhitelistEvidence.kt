package ru.ecuev.cityrayfloatingclock

/** Detects selective reachability, not the identity or policy of an operator. */
internal class WhitelistEvidence {
    enum class Probe { EXPECTED, UNREACHABLE, UNEXPECTED }
    enum class Status(val label: String) {
        NORMAL("Обычный интернет"),
        FILTERED("Вероятная фильтрация трафика"),
        OFFLINE("Нет доступных контрольных ресурсов"),
        UNKNOWN("Неопределённое состояние")
    }
    companion object {
        fun classifyQuick(google: Probe?, yandex: Probe?): Status = when {
            google == null -> Status.UNKNOWN
            google == Probe.EXPECTED -> Status.NORMAL
            yandex == null -> Status.UNKNOWN
            yandex == Probe.EXPECTED -> Status.FILTERED
            else -> Status.OFFLINE
        }
        fun offlineDelay(ms: Long): Long = when {
            ms >= 600_000L -> 120_000L
            ms >= 120_000L -> 60_000L
            else -> 15_000L
        }
        fun classify(local: List<Probe>, external: List<Probe>, captive: Boolean = false): Status {
            val l = local.count { it == Probe.EXPECTED }
            val e = external.count { it == Probe.EXPECTED }
            val blocked = external.count { it == Probe.UNREACHABLE }
            val failures = (local + external).count { it == Probe.UNREACHABLE }
            if (captive && l < 2) return Status.UNKNOWN
            return when {
                l >= 2 && blocked >= 2 && blocked > e * 2 && (!captive || (l >= 2 && blocked >= 3 && e == 0)) -> Status.FILTERED
                l >= 2 && e >= 2 && e >= blocked -> Status.NORMAL
                l == 0 && e == 0 && failures >= 4 && !captive -> Status.OFFLINE
                else -> Status.UNKNOWN
            }
        }
    }
    var status = Status.UNKNOWN
        private set
    private var pending = Status.UNKNOWN
    private var count = 0

    fun record(raw: Status): Status {
        if (raw == status) {
            pending = raw
            count = 0
            return status
        }
        if (raw == pending) count++ else { pending = raw; count = 1 }
        // Two independent rounds to assert or clear selective filtering. One ambiguous
        // sample cannot erase a confirmed restriction. Other definite states update promptly.
        val required = if (raw == Status.FILTERED || status == Status.FILTERED) 2 else 1
        if (count >= required) { status = raw; count = 0 }
        return status
    }

    fun reset() { status = Status.UNKNOWN; pending = Status.UNKNOWN; count = 0 }
}
