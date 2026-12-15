package io.github.jpbaking.smsgateway.updater

/**
 * Semantic version parser and comparator following SemVer 2.0.0 precedence.
 *
 * Accepts an optional leading `v`/`V` and ignores `+build` metadata, so GitHub tags like
 * `v1.2.3` and Gradle version names like `1.2.3`, `0.1.0-dev`, and `0.1.0-dev-debug` can be
 * compared directly.
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: List<String> = emptyList(),
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        // A normal release has higher precedence than a pre-release of the same core version.
        if (preRelease.isEmpty() && other.preRelease.isEmpty()) return 0
        if (preRelease.isEmpty()) return 1
        if (other.preRelease.isEmpty()) return -1

        val count = minOf(preRelease.size, other.preRelease.size)
        for (i in 0 until count) {
            val a = preRelease[i]
            val b = other.preRelease[i]
            if (a == b) continue
            val aNum = a.toLongOrNull()
            val bNum = b.toLongOrNull()
            return when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // Numeric identifiers always have lower precedence than non-numeric.
                bNum != null -> 1
                else -> a.compareTo(b)
            }
        }
        return preRelease.size.compareTo(other.preRelease.size)
    }

    override fun toString(): String = buildString {
        append("$major.$minor.$patch")
        if (preRelease.isNotEmpty()) {
            append('-')
            append(preRelease.joinToString("."))
        }
    }

    companion object {
        private val PATTERN = Regex("""^[vV]?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$""")

        fun parseOrNull(raw: String): SemVer? {
            val match = PATTERN.matchEntire(raw.trim()) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            val pre = match.groupValues[4]
                .takeIf { it.isNotEmpty() }
                ?.split('.')
                ?.also { parts -> if (parts.any { it.isEmpty() }) return null }
                ?: emptyList()
            return SemVer(major, minor, patch, pre)
        }

        /**
         * Returns true if [candidate] is newer than [current].
         *
         * When both parse as SemVer, uses SemVer 2.0.0 precedence. Otherwise falls back to
         * inequality of the trimmed, `v`-stripped strings.
         */
        fun isNewer(candidate: String, current: String): Boolean {
            val cand = parseOrNull(candidate)
            val curr = parseOrNull(current)
            if (cand != null && curr != null) return cand > curr
            return candidate.trim().removePrefix("v").removePrefix("V") !=
                current.trim().removePrefix("v").removePrefix("V")
        }

        /**
         * Returns true if [candidate] is a major version bump over [current] (e.g. `1.x.x` -> `2.0.0`
         * or `0.x.x` -> `1.0.0`). If either version cannot be parsed as SemVer, conservatively
         * returns true so automatic updates never proceed without manual user confirmation.
         */
        fun isMajorUpgrade(candidate: String, current: String): Boolean {
            val cand = parseOrNull(candidate) ?: return true
            val curr = parseOrNull(current) ?: return true
            return cand > curr && cand.major > curr.major
        }
    }
}
