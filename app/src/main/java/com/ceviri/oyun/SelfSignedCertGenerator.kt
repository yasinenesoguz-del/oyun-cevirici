package com.ceviri.oyun

import java.math.BigInteger
import java.security.PrivateKey
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal
import sun.security.x509.*

object SelfSignedCertGenerator {
    fun generate(privateKey: PrivateKey, publicKey: PublicKey): X509Certificate {
        val info = X509CertInfo()
        val from = Date()
        val to = Date(from.time + 3650L * 86400000L) // 10 yıl geçerli
        val interval = CertificateValidity(from, to)
        val owner = X500Name("CN=OyunCevirici, O=Android, C=TR")

        info.set(X509CertInfo.VALIDITY, interval)
        info.set(X509CertInfo.SERIAL_NUMBER, CertificateSerialNumber(BigInteger.valueOf(System.currentTimeMillis())))
        info.set(X509CertInfo.SUBJECT, owner)
        info.set(X509CertInfo.ISSUER, owner)
        info.set(X509CertInfo.KEY, CertificateX509Key(publicKey))
        info.set(X509CertInfo.VERSION, CertificateVersion(CertificateVersion.V3))
        val algo = AlgorithmId(AlgorithmId.sha256WithRSAEncryption_oid)
        info.set(X509CertInfo.ALGORITHM_ID, CertificateAlgorithmId(algo))

        val cert = X509CertImpl(info)
        cert.sign(privateKey, "SHA256withRSA")
        return cert
    }
}
