package io.santorini.easydomain

/**
 * 当前证书
 * @author CJ
 */
data class CertificateSummary(
    /**
     * 比如 29029014-cn-hangzhou
     */
    val certId: String,
    val fingerprint: String,
) {
    fun toLongCertId(): Long {
        return certId.toLongOrNull() ?: certId.substring(0, certId.indexOf("-")).toLong()
    }
}
