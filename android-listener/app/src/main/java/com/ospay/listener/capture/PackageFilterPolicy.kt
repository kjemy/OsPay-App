package com.ospay.listener.capture

import java.util.Locale

/**
 * Dynamic allowlist policy for wallet & banking notifications (e.g. InstaPay).
 * Ignores unrelated apps, ongoing foreground notifications, group summaries, and empty texts.
 */
object PackageFilterPolicy {
    val DEFAULT_ALLOWED_PACKAGES: Set<String> = setOf(
        "com.egyptianbanks.instapay",
        "com.vodafone.cash",
        "com.orange.eg.orangecash",
        "com.etisalat.cash",
        "com.stcpay.wallet",
        "com.zain.wallet",
        "com.cliq.jo",
    )

    fun effectiveAllowlist(dynamicPackages: Set<String>): Set<String> {
        if (dynamicPackages.isEmpty()) {
            return DEFAULT_ALLOWED_PACKAGES
        }
        return buildSet {
            addAll(DEFAULT_ALLOWED_PACKAGES)
            dynamicPackages.forEach { pkg ->
                val clean = pkg.trim().lowercase(Locale.ROOT)
                if (clean.isNotEmpty()) {
                    add(clean)
                }
            }
        }
    }

    fun shouldCapture(
        packageName: String?,
        bodyText: String?,
        isOngoing: Boolean,
        isGroupSummary: Boolean,
        dynamicPackages: Set<String> = emptySet(),
    ): Boolean {
        if (isOngoing || isGroupSummary) {
            return false
        }
        val cleanPkg = packageName?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val cleanBody = bodyText?.trim().orEmpty()
        if (cleanPkg.isEmpty() || cleanBody.isEmpty()) {
            return false
        }
        return effectiveAllowlist(dynamicPackages).contains(cleanPkg)
    }
}
