package io.santorini.easydomain

import com.aliyun.auth.credentials.Credential
import com.aliyun.auth.credentials.ICredential
import com.aliyun.auth.credentials.provider.DefaultCredentialProvider
import com.aliyun.auth.credentials.provider.ICredentialProvider
import com.aliyun.sdk.service.alb20200616.AsyncClient
import com.aliyun.sdk.service.alb20200616.models.AssociateAdditionalCertificatesWithListenerRequest
import com.aliyun.sdk.service.alb20200616.models.DissociateAdditionalCertificatesFromListenerRequest
import com.aliyun.sdk.service.alb20200616.models.GetListenerAttributeRequest
import com.aliyun.sdk.service.alb20200616.models.ListListenerCertificatesRequest
import com.aliyun.sdk.service.cas20200407.models.DeleteUserCertificateRequest
import com.aliyun.sdk.service.cas20200407.models.GetUserCertificateDetailRequest
import com.aliyun.sdk.service.cdn20180510.models.DescribeDomainCertificateInfoRequest
import darabonba.core.EndpointType
import darabonba.core.client.ClientOverrideConfiguration
import io.github.oshai.kotlinlogging.KotlinLogging
import io.santorini.easydomain.aliyun.*
import kotlinx.coroutines.future.await
import java.io.Closeable
import java.security.MessageDigest
import java.security.cert.CertificateFactory

private val logger = KotlinLogging.logger {}

/**
 * 阿里云 ALB 证书池的上传抽象。
 *
 * ALB 自身不保存证书文件：第三方证书必须先上传到数字证书管理服务（CAS，cas 2020-04-07
 * 的 UploadUserCertificate），ALB 再从证书池引用——这是 ALB 官方唯一路径。
 */
interface CertificateUploader : Closeable {
    /**
     * @param domain 证书绑定的域名
     * @return 该域名已上传证书的指纹集合（SHA-256，大写 HEX，无分隔符）
     */
    suspend fun listUploadedFingerprints(domain: String, dest: CertificateDest): Set<CertificateSummary>

    /**
     * 上传一张证书到证书池
     *
     * @return CAS 侧的证书 ID
     * @param existing 当前域名已上传的证书指纹集合
     */
    suspend fun upload(
        name: String,
        certPem: String,
        privateKeyPem: String,
        domain: String,
        dest: CertificateDest,
        existing: Set<CertificateSummary> = emptySet()
    ): Long

    /**
     * @return 获取 alb-id
     */
    suspend fun loadBalancerId(): String?

    /**
     * @return 获取cdn的域名的 cname 列表
     */
    suspend fun cdnDomainCNames(): List<Pair<String, String>>
}

/**
 * 基于官方 SDK [com.aliyun] 的实现。
 *
 * ALB / CAS / CDN 三个 client 都按 [networkKind] 选接入点，但机制各不相同
 * （ALB 用 `endpointType`，CAS 与 CDN 必须显式 override，且 CDN 只有部分地域有内网接入点），
 * 原因写在三处 `by lazy` 的注释里。
 *
 * 关联 api有:
 * - https://next.api.aliyun.com/document/Alb/2020-06-16/ListListenerCertificates
 * - https://next.api.aliyun.com/api/cas/2020-04-07/GetUserCertificateDetail
 * - https://next.api.aliyun.com/api/cas/2020-04-07/ListUserCertificateOrder
 * - https://next.api.aliyun.com/api/cas/2020-04-07/UploadUserCertificate
 * - https://next.api.aliyun.com/document/Alb/2020-06-16/AssociateAdditionalCertificatesWithListener
 * - https://api.aliyun.com/api/Cdn/2018-05-10/DescribeUserDomains?spm=a2c4g.11186623.0.0.5d9511bcByL8iV&RegionId=cn-hangzhou&tab=DEBUG
 * - https://api.aliyun.com/api/Cdn/2018-05-10/SetCdnDomainSSLCertificate?tab=DOC
 * - https://api.aliyun.com/api/Cdn/2018-05-10/DescribeDomainCertificateInfo
 */
class AliCertificateUploader(
    accessKeyId: String,
    accessKeySecret: String,
    private val region: String,
    private val listenerId: String,
    /**
     * 走公网接入点还是 VPC 接入点。
     *
     * 由装配方按当前网络环境决定（见 [io.santorini.easydomain.certSyncService]），默认公网。
     * 选错是连不上，不是慢——所以这个值不接受"猜"，只接受探测结果或显式配置。
     */
    private val networkKind: AliyunNetworkKind = AliyunNetworkKind.PUBLIC,
) : CertificateUploader, Closeable {

    private val provider = DefaultCredentialProvider.builder()
        .addCustomizeProviders(
            object : ICredentialProvider {
                override fun getCredentials(): ICredential {
                    return Credential.builder()
                        .accessKeyId(accessKeyId)
                        .accessKeySecret(accessKeySecret)
                        .build()
                }

                override fun close() {
                }
            }
        )
        .build()

    private val vpc = networkKind == AliyunNetworkKind.VPC

    private val albClient by lazy {
        val builder = AsyncClient.builder()
            .region(region)
            .credentialsProvider(provider)
        if (vpc) {
            // 交给 SDK 按官方规则拼 `alb-vpc.<region>.aliyuncs.com`：
            // 它自带 endpointMap 例外（如华东 1 金融云 cn-hangzhou-finance 没有 VPC 接入点，
            // 会退回公网），比我们自己抄一份表可靠。
            builder.overrideConfiguration(
                ClientOverrideConfiguration.create().setEndpointType(EndpointType.VPC)
            )
        }
        builder.build()
    }

    private val casClient by lazy {
        val builder = com.aliyun.sdk.service.cas20200407.AsyncClient.builder()
            .region(region)
            .credentialsProvider(provider)
        if (vpc) {
            // CAS 只能显式覆盖：它内置的 endpointMap 把**所有** region 都指向公网的
            // `cas.aliyuncs.com`，而 endpointMap 的优先级高于 endpointType，
            // 光设 endpointType 是无效的。
            builder.overrideConfiguration(
                ClientOverrideConfiguration.create().setEndpointOverride(casVpcEndpoint(region))
            )
        }
        builder.build()
    }

    private val cdnClient by lazy {
        val builder = com.aliyun.sdk.service.cdn20180510.AsyncClient.builder()
            .region(region)
            .credentialsProvider(provider)
        if (vpc) {
            // 不能设 endpointType=VPC：CDN 的 endpointRule 是 `central`，SDK 会拼出
            // `cdn-vpc.aliyuncs.com`（没有 region，这个域名也不存在）。
            // 它唯一的内网接入点是 `cdn.vpc-proxy.aliyuncs.com`，且只有部分地域开放；
            // 不支持的地域只能回退公网，硬指过去就是连不上。
            val endpoint = cdnVpcEndpoint(region)
            if (endpoint == null) {
                logger.info { "region=$region 没有 CDN VPC 接入点，CDN 客户端走公网 cdn.aliyuncs.com" }
            } else {
                builder.overrideConfiguration(
                    ClientOverrideConfiguration.create().setEndpointOverride(endpoint)
                )
            }
        }
        builder.build()
    }

    override suspend fun listUploadedFingerprints(domain: String, dest: CertificateDest): Set<CertificateSummary> {
        // 结构要修改一下，返回当前域名关联的 fingerprint 以及 id(应该有 2 个 id)
        if (dest == CertificateDest.CDN) {
            val certsInCdn = cdnClient.describeDomainCertificateInfo(
                DescribeDomainCertificateInfoRequest.builder()
                    .domainName(domain)
                    .build()
            ).await().body?.certInfos?.certInfo
            logger.debug { "CDN $domain 上证书${certsInCdn?.size}张证书" }
            return certsInCdn?.mapNotNull {
                it.certId to it?.certId?.toLongOrNull()
            }?.mapNotNull { (sid, id) ->
                if (id == null) null
                else casClient.getUserCertificateDetail(
                    GetUserCertificateDetailRequest.builder()
                        .certId(id)
                        .build()
                ).await().body?.fingerprint?.let {
                    CertificateSummary(sid, it)
                }
            }?.toSet() ?: emptySet()
        }
        // 要确保即在 alb 也在 cas
        val certsInAlb = albClient.listAllListenerCertificates(
            ListListenerCertificatesRequest.builder()
                .certificateType("Server")
                .listenerId(listenerId)
        )

        logger.debug { "ALB $listenerId 上证书${certsInAlb.size}张证书" }

        return certsInAlb.mapNotNull { cert ->
            val x = casClient.getUserCertificateDetail(cert.toUserCertificateDetailRequest())
                .await().body
            if (x.supportDomain(domain)) {
                x.fingerprint?.let {
                    CertificateSummary(cert.certificateId, it)
                }
            } else
                null
        }.toSet()
    }

    override suspend fun upload(
        name: String,
        certPem: String,
        privateKeyPem: String,
        domain: String,
        dest: CertificateDest,
        existing: Set<CertificateSummary>
    ): Long {
        // 上传要稍微复杂一些, 先在 cas 上过一道(幂等),然后再在 alb 上过一道.
        val id = casClient.uploadUserCertificateIfNotExist(name, certPem, privateKeyPem)
        logger.debug { "计划分配证书${id}" }

        when (dest) {
            CertificateDest.CDN -> {
                cdnClient.setCdnDomainSSLCertificateIfAbsent(domain, region, id)
            }

            CertificateDest.ALB -> {
                val result = albClient.associateAdditionalCertificatesWithListener(
                    AssociateAdditionalCertificatesWithListenerRequest.builder()
                        .listenerId(listenerId)
                        .certificates(
                            listOf(
                                AssociateAdditionalCertificatesWithListenerRequest.Certificates.builder()
                                    .certificateId("$id-$region")
                                    .build()
                            )
                        )
                        .build()
                ).await()

                logger.info {
                    "ALB分配证书结果:${result.body.requestId} ${result.body.jobId}"
                }

                result?.body?.jobId?.let { jobId ->
                    albClient.awaitForJobSuccess(jobId)
                }

                // 移除掉 除了 id 之外的同 alias 证书
                existing.forEach { summary ->
                    logger.info { "移除已存在的证书: $summary" }
                    val rs1 = albClient.dissociateAdditionalCertificatesFromListener(
                        DissociateAdditionalCertificatesFromListenerRequest.builder()
                            .listenerId(listenerId)
                            .certificates(
                                listOf(
                                    DissociateAdditionalCertificatesFromListenerRequest.Certificates.builder()
                                        .certificateId(summary.certId)
                                        .build()
                                )
                            )
                            .build()
                    ).await()
                    logger.debug {
                        "dissociateAdditionalCertificatesFromListener 结果:${rs1.statusCode}, ${rs1.body?.requestId}, ${rs1.body?.jobId}"
                    }

                    rs1.body?.jobId?.let { jobId ->
                        albClient.awaitForJobSuccess(jobId)
                    }

                    val rs2 = casClient.deleteUserCertificate(
                        DeleteUserCertificateRequest.builder()
                            .certId(summary.toLongCertId())
                            .build()
                    ).await()
                    logger.debug {
                        "deleteUserCertificate 结果:${rs2.statusCode}, ${rs2.body?.requestId}"
                    }
                }
            }
        }


        return id
    }

    override suspend fun loadBalancerId(): String? {
        return albClient.getListenerAttribute(
            GetListenerAttributeRequest.builder()
                .listenerId(listenerId)
                .build()
        ).await()?.body?.loadBalancerId
    }

    override suspend fun cdnDomainCNames(): List<Pair<String, String>> {
        return cdnClient.describeAllUserDomains().map {
            Pair(it.domainName, it.cname)
        }
    }

    override fun close() {
        albClient.close()
        casClient.close()
        cdnClient.close()
    }
}

/**
 * 计算证书 PEM 的 SHA-256 指纹（大写 HEX，无分隔符），与 CAS 列表返回的 `Sha2` 对齐。
 */
fun certificateSha256Fingerprint(certPem: String): String {
    val leaf = CertificateFactory.getInstance("X.509")
        .generateCertificates(certPem.byteInputStream())
        .first()
    return MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
        .joinToString("") { "%02X".format(it) }
}

fun certificateSha1Fingerprint(certPem: String): String {
    val leaf = CertificateFactory.getInstance("X.509")
        .generateCertificates(certPem.byteInputStream())
        .first()
    return MessageDigest.getInstance("SHA-1").digest(leaf.encoded)
        .joinToString("") { "%02X".format(it) }
}
