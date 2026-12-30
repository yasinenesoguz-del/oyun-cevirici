package com.ceviri.oyun

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.PrivateKey
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date

object SelfSignedCertGenerator {
    fun generate(privateKey: PrivateKey, publicKey: PublicKey): X509Certificate {
        val from = Date()
        val to = Date(from.time + 3650L * 86400000L) // 10 yıl geçerli
        val owner = X500Name("CN=RedGameTranslate, O=Android, C=TR")
        val serial = BigInteger.valueOf(System.currentTimeMillis())

        val builder = JcaX509v3CertificateBuilder(
            owner,
            serial,
            from,
            to,
            owner,
            publicKey
        )

        val signer = JcaContentSignerBuilder("SHA256withRSA").build(privateKey)
        return JcaX509CertificateConverter().getCertificate(builder.build(signer))
    }
}
