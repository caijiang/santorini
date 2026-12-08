package io.santorini.easydomain

import org.junit.jupiter.api.Assertions.assertEquals
import kotlin.test.Test

/**
 * @author CJ
 */
class CertificateSummaryTest {

    @Test
    fun toLongCertId() {
        val certId = "29029014-cn-hangzhou"
        val summary = CertificateSummary(certId, "")
        assertEquals(29029014, summary.toLongCertId())
    }

}