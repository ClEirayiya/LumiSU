package me.weishu.claudsu.data.keybox

import java.io.ByteArrayInputStream
import java.security.KeyFactory
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Checks a keybox before it is allowed anywhere near the keystore.
 *
 * Two shapes exist in the wild and both are accepted:
 *
 *  - `<AndroidAttestation><NumberOfKeyboxes>1</NumberOfKeyboxes><Keybox DeviceID="…">`
 *    with `<Key algorithm="…"><PrivateKey format="pem">…</PrivateKey>
 *    <CertificateChain><NumberOfCertificates>N</NumberOfCertificates>
 *    <Certificate format="pem">…</Certificate>…</CertificateChain>`.
 *    This is what Tricky Store and OhMyKeymint actually read.
 *  - the older `<KeyBox><Key algorithm="…"><PrivateKeyFormat>…` +
 *    `<CertificateFormat>…`, whose bodies are bare base64 PKCS#8 and DER.
 *
 * The PEM bodies are *not* PKCS#8: `BEGIN RSA PRIVATE KEY` is PKCS#1 and
 * `BEGIN EC PRIVATE KEY` is SEC1 (RFC 5915). `KeyFactory` only accepts PKCS#8, so
 * both are wrapped here — the RSA wrapper is a fixed prefix, and the EC one has to
 * carry the curve OID over from the SEC1 body, which is why there is a tiny DER
 * reader below. Everything else is standard JCA: parse the chain, check every
 * validity window, verify each certificate against its issuer, and finally prove
 * the key and the leaf belong together by signing a probe and verifying it with
 * the leaf's public key.
 *
 * What this cannot tell you is whether the keybox has been revoked. Google's
 * revocation list is a server-side secret and there is no offline copy of it, so
 * a structurally perfect keybox may still be dead.
 */
object KeyboxValidator {

    data class Report(
        val keys: Int,
        val algorithms: List<String>,
        val notAfter: Long?,
        val problems: List<String>,
        val warnings: List<String>,
    ) {
        val ok: Boolean get() = problems.isEmpty()
    }

    private const val PROBE = "claudsu keybox probe"

    private val RSA_OID = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x01)
    private val EC_OID = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x02, 0x01)

    fun validate(xml: String): Report {
        val problems = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val algorithms = linkedSetOf<String>()
        var notAfter: Long? = null

        val document = try {
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                // A keybox is untrusted input; refuse doctypes outright so the
                // parser cannot be talked into fetching anything.
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        } catch (e: Exception) {
            return Report(0, emptyList(), null, listOf("not valid XML: ${e.message}"), emptyList())
        }

        val keys = document.getElementsByTagName("Key")
        if (keys.length == 0) {
            return Report(0, emptyList(), null, listOf("no <Key> element"), emptyList())
        }

        for (index in 0 until keys.length) {
            val element = keys.item(index) as? Element ?: continue
            val privateText = element.childText("PrivateKey") ?: element.childText("PrivateKeyFormat")
            val declared = element.getAttribute("algorithm").ifEmpty { null }
            val algorithm = declared ?: algorithmOf(privateText)
            algorithms += algorithm

            if (privateText.isNullOrBlank()) {
                problems += "key #${index + 1}: no <PrivateKey> element"
                continue
            }

            val certificateTexts = element.certificateTexts()
            if (certificateTexts.isEmpty()) {
                problems += "key #${index + 1}: no <Certificate> element"
                continue
            }

            val privateKey = try {
                readPrivateKey(privateText, algorithm)
            } catch (e: Exception) {
                problems += "key #${index + 1}: private key does not parse (${e.message})"
                null
            }

            val chain = try {
                readChain(certificateTexts)
            } catch (e: Exception) {
                problems += "key #${index + 1}: certificate chain does not parse (${e.message})"
                null
            }

            if (privateKey == null || chain == null) continue
            if (chain.isEmpty()) {
                problems += "key #${index + 1}: empty certificate chain"
                continue
            }

            chain.forEachIndexed { position, certificate ->
                try {
                    certificate.checkValidity()
                } catch (e: Exception) {
                    problems += "key #${index + 1}: certificate ${position + 1} is not valid now (${e.message})"
                }
            }

            for (position in 0 until chain.size - 1) {
                try {
                    chain[position].verify(chain[position + 1].publicKey)
                } catch (e: Exception) {
                    problems += "key #${index + 1}: certificate ${position + 1} is not signed by ${position + 2} (${e.message})"
                }
            }

            val root = chain.last()
            try {
                root.verify(root.publicKey)
            } catch (_: Exception) {
                warnings += "key #${index + 1}: chain does not end at a self-signed root"
            }

            try {
                val signature = Signature.getInstance(signatureAlgorithm(algorithm))
                signature.initSign(privateKey)
                signature.update(PROBE.toByteArray())
                val signed = signature.sign()
                signature.initVerify(chain.first().publicKey)
                signature.update(PROBE.toByteArray())
                if (!signature.verify(signed)) {
                    problems += "key #${index + 1}: private key does not match the leaf certificate"
                }
            } catch (e: Exception) {
                problems += "key #${index + 1}: key/certificate pair could not be checked (${e.message})"
            }

            val leafExpiry = chain.first().notAfter.time
            notAfter = notAfter?.let { minOf(it, leafExpiry) } ?: leafExpiry
        }

        return Report(keys.length, algorithms.toList(), notAfter, problems, warnings)
    }

    /** `<PrivateKey>` in the current dialect, `<PrivateKeyFormat>` in the old one. */
    private fun Element.childText(tag: String): String? =
        (getElementsByTagName(tag).item(0) as? Element)?.textContent

    /**
     * Every `<Certificate>` of this key. The old dialect keeps the whole chain in
     * one `<CertificateFormat>` blob instead, so that is the fallback.
     */
    private fun Element.certificateTexts(): List<String> {
        val chain = getElementsByTagName("Certificate")
        if (chain.length > 0) {
            return (0 until chain.length).mapNotNull { position ->
                (chain.item(position) as? Element)?.textContent
            }
        }
        return listOfNotNull(childText("CertificateFormat"))
    }

    private fun algorithmOf(privateText: String?): String =
        if (privateText?.contains("RSA PRIVATE KEY") == true) "rsa" else "ecdsa"

    private fun readPrivateKey(text: String, algorithm: String) =
        KeyFactory.getInstance(if (algorithm.equals("rsa", ignoreCase = true)) "RSA" else "EC")
            .generatePrivate(PKCS8EncodedKeySpec(pkcs8(text)))

    /** PKCS#8 bytes, wrapping PKCS#1 or SEC1 when that is what the file carries. */
    private fun pkcs8(text: String): ByteArray {
        val pem = pemBlock(text.trimIndentPerLine()) ?: return decode(text)
        return when (pem.first) {
            "PRIVATE KEY" -> pem.second
            "RSA PRIVATE KEY" -> wrapRsa(pem.second)
            "EC PRIVATE KEY" -> wrapEc(pem.second)
            else -> throw IllegalArgumentException("unsupported PEM block ${pem.first}")
        }
    }

    private fun readChain(texts: List<String>): List<X509Certificate> {
        val joined = texts.joinToString("\n").trimIndentPerLine()
        val der = if (joined.contains("BEGIN CERTIFICATE")) joined.toByteArray() else decode(joined)
        return CertificateFactory.getInstance("X.509")
            .generateCertificates(ByteArrayInputStream(der))
            .map { it as X509Certificate }
    }

    /**
     * Keyboxes are written by hand, so every PEM line inside an element is indented
     * by whatever the author felt like. The X.509 PEM reader matches `-----BEGIN
     * CERTIFICATE-----` from the first byte of a line and gives up on the whole
     * stream otherwise ("No certificate data found"), while base64 decoders silently
     * ignore the spaces — which is why an indented file looked half valid.
     */
    private fun String.trimIndentPerLine(): String =
        lineSequence().joinToString("\n") { it.trim() }

    /** `(label, der)` of the first PEM block, or null when the text is bare base64. */
    private fun pemBlock(text: String): Pair<String, ByteArray>? {
        val begin = Regex("-----BEGIN ([A-Z0-9 ]+)-----").find(text) ?: return null
        val label = begin.groupValues[1]
        val end = text.indexOf("-----END $label-----")
        if (end < 0) return null
        val body = text.substring(begin.range.last + 1, end)
        return label to decode(body)
    }

    private fun decode(text: String): ByteArray =
        Base64.getMimeDecoder().decode(text.filterNot { it.isWhitespace() })

    private fun signatureAlgorithm(algorithm: String) =
        if (algorithm.equals("rsa", ignoreCase = true)) "SHA256withRSA" else "SHA256withECDSA"

    // ---- the smallest DER writer that gets a PKCS#8 envelope around a raw key ----

    private fun tlv(tag: Int, content: ByteArray): ByteArray =
        byteArrayOf(tag.toByte()) + derLength(content.size) + content

    private fun sequence(vararg parts: ByteArray): ByteArray =
        tlv(0x30, parts.fold(ByteArray(0)) { acc, part -> acc + part })

    private fun derLength(length: Int): ByteArray = when {
        length < 0x80 -> byteArrayOf(length.toByte())
        length < 0x100 -> byteArrayOf(0x81.toByte(), length.toByte())
        length < 0x10000 -> byteArrayOf(0x82.toByte(), (length shr 8).toByte(), length.toByte())
        else -> byteArrayOf(0x83.toByte(), (length shr 16).toByte(), (length shr 8).toByte(), length.toByte())
    }

    /** `PrivateKeyInfo ::= SEQUENCE { INTEGER 0, AlgorithmIdentifier, OCTET STRING pkcs1 }`. */
    private fun wrapRsa(pkcs1: ByteArray): ByteArray = sequence(
        tlv(0x02, byteArrayOf(0x00)),
        sequence(tlv(0x06, RSA_OID), byteArrayOf(0x05, 0x00)),
        tlv(0x04, pkcs1),
    )

    /**
     * SEC1 keeps the curve in `[0]`; PKCS#8 wants it inside the algorithm
     * identifier. The `[0]` content *is* the encoded OID, so it moves verbatim.
     */
    private fun wrapEc(sec1: ByteArray): ByteArray {
        val parameters = ecParameters(sec1)
            ?: throw IllegalArgumentException("EC key does not name its curve")
        return sequence(
            tlv(0x02, byteArrayOf(0x00)),
            sequence(tlv(0x06, EC_OID), parameters),
            tlv(0x04, sec1),
        )
    }

    private fun ecParameters(sec1: ByteArray): ByteArray? {
        val outer = readTlv(sec1, 0) ?: return null
        if (outer.tag != 0x30) return null
        var position = outer.contentStart
        while (position < outer.contentEnd) {
            val item = readTlv(sec1, position) ?: return null
            if (item.tag == 0xA0) return sec1.copyOfRange(item.contentStart, item.contentEnd)
            position = item.end
        }
        return null
    }

    private class Tlv(
        val tag: Int,
        val contentStart: Int,
        val contentEnd: Int,
        val end: Int,
    )

    private fun readTlv(bytes: ByteArray, offset: Int): Tlv? {
        if (offset + 2 > bytes.size) return null
        val tag = bytes[offset].toInt() and 0xFF
        var position = offset + 1
        var length = bytes[position++].toInt() and 0xFF
        if (length and 0x80 != 0) {
            val count = length and 0x7F
            if (count == 0 || count > 3 || position + count > bytes.size) return null
            length = 0
            repeat(count) { length = (length shl 8) or (bytes[position++].toInt() and 0xFF) }
        }
        if (position + length > bytes.size) return null
        return Tlv(tag, position, position + length, position + length)
    }
}
