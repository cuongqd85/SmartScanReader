package com.smartscan.reader.domain.update

data class SemanticVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null
) : Comparable<SemanticVersion> {

    override fun compareTo(other: SemanticVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)

        // Release chính thức luôn mới hơn bản pre-release cùng số phiên bản
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> comparePreRelease(preRelease, other.preRelease)
        }
    }

    private fun comparePreRelease(a: String, b: String): Int {
        val partsA = a.split('.')
        val partsB = b.split('.')
        val maxLen = maxOf(partsA.size, partsB.size)
        for (i in 0 until maxLen) {
            val pa = partsA.getOrNull(i) ?: return -1
            val pb = partsB.getOrNull(i) ?: return 1
            val numA = pa.toIntOrNull()
            val numB = pb.toIntOrNull()
            val cmp = when {
                numA != null && numB != null -> numA.compareTo(numB)
                numA != null -> -1
                numB != null -> 1
                else -> pa.compareTo(pb, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}

/**
 * So sánh phiên bản theo chuẩn Semantic Versioning (hỗ trợ tiền tố 'v', 'V', và pre-release).
 */
object AppVersionComparator {
    private val VERSION_REGEX = Regex(
        """^\s*[vV]?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.\-]+))?(?:\+[0-9A-Za-z.\-]+)?\s*$"""
    )

    fun parse(raw: String?): SemanticVersion? {
        if (raw.isNullOrBlank()) return null
        val match = VERSION_REGEX.matchEntire(raw) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val patch = match.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val preRelease = match.groupValues[4].takeIf { it.isNotEmpty() }
        return SemanticVersion(major, minor, patch, preRelease)
    }

    fun compare(versionA: String, versionB: String): Int {
        val parsedA = parse(versionA)
        val parsedB = parse(versionB)
        return when {
            parsedA != null && parsedB != null -> parsedA.compareTo(parsedB)
            else -> versionA.trim().removePrefix("v").removePrefix("V")
                .compareTo(versionB.trim().removePrefix("v").removePrefix("V"), ignoreCase = true)
        }
    }

    fun isNewer(latestTag: String, currentVersion: String): Boolean {
        val latest = parse(latestTag) ?: return false
        val current = parse(currentVersion) ?: return false
        return latest > current
    }

    fun normalizeVersionLabel(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }
}
