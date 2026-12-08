package io.santorini.easydomain.aliyun

import com.aliyun.sdk.service.alb20200616.AsyncClient
import com.aliyun.sdk.service.alb20200616.models.ListAsynJobsRequest
import com.aliyun.sdk.service.alb20200616.models.ListListenerCertificatesRequest
import com.aliyun.sdk.service.alb20200616.models.ListListenerCertificatesResponseBody
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds


private val logger = KotlinLogging.logger {}

/**
 * 等待异步任务的完成
 */
suspend fun AsyncClient.awaitForJobSuccess(jobId: String, timeout: Duration = 5.minutes) {
    withTimeout(timeout) {
        while (true) {
            logger.debug { "校验异步任务完成：$jobId" }
            val rs2 = listAsynJobs(
                ListAsynJobsRequest.builder()
                    .jobIds(listOf(jobId))
                    .build()
            ).await()
            if (rs2.body?.jobs?.any { it.status == "Succeeded" } == true) {
                break
            }
            delay(3.seconds)
//            withContext(Dispatchers.IO) {
//                Thread.sleep(3000L)
//            }
        }
    }
}

suspend fun AsyncClient.listAllListenerCertificates(builder: ListListenerCertificatesRequest.Builder):
        List<ListListenerCertificatesResponseBody.Certificates> {
    var next: String? = null
    val list = mutableListOf<ListListenerCertificatesResponseBody.Certificates>()
    while (true) {
        val request = builder
            .nextToken(next)
            .build()
        val response = listListenerCertificates(request).await().body
        next = response.nextToken

        if (response.certificates.isNullOrEmpty()) {
            return list
        }
        list.addAll(response.certificates)
        if (list.size >= response.totalCount) {
            return list
        }
    }
}