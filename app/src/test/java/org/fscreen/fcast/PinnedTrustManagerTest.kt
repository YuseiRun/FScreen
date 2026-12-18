package org.fscreen.fcast

import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

class PinnedTrustManagerTest {
    @Test
    fun acceptsCertificateMatchingThePin() {
        val cert = certificate()
        val pin = Base64.getEncoder()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded))
        FcastV4Client.PinnedTrustManager(pin).checkServerTrusted(arrayOf(cert), "RSA")
    }

    @Test
    fun rejectsCertificateWithAnotherPin() {
        assertThrows(CertificateException::class.java) {
            FcastV4Client.PinnedTrustManager("not-the-pin")
                .checkServerTrusted(arrayOf(certificate()), "RSA")
        }
    }

    @Test
    fun rejectsEmptyChain() {
        assertThrows(CertificateException::class.java) {
            FcastV4Client.PinnedTrustManager("anything")
                .checkServerTrusted(emptyArray(), "RSA")
        }
    }

    private fun certificate(): X509Certificate =
        javaClass.getResourceAsStream("/test_cert.pem")!!.use { stream ->
            CertificateFactory.getInstance("X.509").generateCertificate(stream) as X509Certificate
        }
}
