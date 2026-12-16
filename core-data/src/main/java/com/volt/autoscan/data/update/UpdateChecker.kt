package com.volt.autoscan.data.update

/**
 * Semantic version comparison and update metadata parsing for the manual, user-initiated GitHub
 * Releases check. There is no auto-update and no silent download.
 */
data class UpdateInfo(
    val latestVersion: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val apkAssetUrl: String?,
    val publishedAt: String?,
) {
    fun isNewerThan(currentVersion: String): Boolean = VersionCompare.isNewer(latestVersion, currentVersion)
}

object VersionCompare {
    /** Parses "v1.2.3", "1.2.3-beta+4", "1.2.3.4" into numeric components; missing parts are zero. */
    fun parse(version: String): List<Int> {
        val cleaned = version.trim().removePrefix("v").removePrefix("V")
        val core = cleaned.substringBefore('-').substringBefore('+')
        val parts = core.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        return if (parts.isEmpty()) listOf(0) else parts
    }

    /** Returns negative if a < b, zero if equal, positive if a > b. */
    fun compare(a: String, b: String): Int {
        val pa = parse(a)
        val pb = parse(b)
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        // A prerelease (a-b) sorts before the same stable version.
        val aPre = a.trim().removePrefix("v").substringBefore('+').contains('-')
        val bPre = b.trim().removePrefix("v").substringBefore('+').contains('-')
        return when {
            aPre && !bPre -> -1
            !aPre && bPre -> 1
            else -> 0
        }
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    fun isSupportedReleaseTag(tag: String): Boolean = parse(tag).any { it > 0 }
}

object ReleaseJsonParser {
    /**
     * Parses the GitHub "latest release" JSON object. The APK asset is selected by name ending in
     * ".apk" (preferring release, never debug). Returns null when the payload is unusable.
     */
    fun parse(json: String): UpdateInfo? {
        return try {
            val root = org.json.JSONObject(json)
            if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) return null
            val tag = root.optString("tag_name", "").trim()
            if (tag.isEmpty()) return null
            var apkUrl: String? = null
            val assets = root.optJSONArray("assets")
            if (assets != null) {
                var fallback: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    val url = asset.optString("browser_download_url", "")
                    if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                    if (name.contains("debug", ignoreCase = true)) continue
                    if (name.contains("release", ignoreCase = true) || name.contains("signed", ignoreCase = true)) {
                        apkUrl = url
                        break
                    }
                    if (fallback == null) fallback = url
                }
                if (apkUrl == null) apkUrl = fallback
            }
            UpdateInfo(
                latestVersion = tag.removePrefix("v").removePrefix("V"),
                releaseNotes = root.optString("body", "").take(4000),
                releaseUrl = root.optString("html_url", ""),
                apkAssetUrl = apkUrl,
                publishedAt = root.optString("published_at", "").takeIf { it.isNotBlank() },
            )
        } catch (e: Exception) {
            null
        }
    }
}
