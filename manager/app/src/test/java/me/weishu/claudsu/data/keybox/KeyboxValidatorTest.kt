package me.weishu.claudsu.data.keybox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The validator has to read what the keystore spoofers actually ship, not what an
 * older template happened to look like.
 *
 * The fixtures below are a real 2048-bit RSA key and a real P-256 key, each with a
 * self-signed certificate. They were generated with OpenSSL and are worthless as
 * attestation keys — they exist so the PEM wrapping (PKCS#1 and SEC1 into PKCS#8)
 * and the `<AndroidAttestation>` element names are exercised by a real crypto
 * stack instead of by a guess.
 */
class KeyboxValidatorTest {

    @Test
    fun the_attestation_dialect_with_an_rsa_key_validates() {
        val report = KeyboxValidator.validate(attestation(RSA_PEM, RSA_CERT, "rsa"))
        assertTrue(report.problems.toString(), report.ok)
        assertEquals(1, report.keys)
        assertEquals(listOf("rsa"), report.algorithms)
    }

    /**
     * Every keybox found in the wild is hand-formatted: the PEM lines sit behind the
     * same indentation as the element they live in. The X.509 PEM reader matches
     * `-----BEGIN CERTIFICATE-----` from the first byte of a line and reports "No
     * certificate data found" for the whole stream otherwise, so the validator has to
     * strip that indentation itself.
     */
    @Test
    fun a_pem_indented_like_a_real_keybox_still_validates() {
        val report = KeyboxValidator.validate(
            attestation(RSA_PEM.indented(), RSA_CERT.indented(), "rsa"),
        )
        assertTrue(report.problems.toString(), report.ok)
        assertEquals(1, report.keys)
    }

    private fun String.indented(): String = lines().joinToString("\n") { "            $it" }

    @Test
    fun a_sec1_ec_key_is_wrapped_with_its_curve() {
        val report = KeyboxValidator.validate(attestation(EC_PEM, EC_CERT, "ecdsa"))
        assertTrue(report.problems.toString(), report.ok)
        assertEquals(listOf("ecdsa"), report.algorithms)
    }

    @Test
    fun the_old_dialect_with_bare_base64_pkcs8_still_validates() {
        val xml = "<?xml version=\"1.0\"?>\n" +
            "<KeyBox>\n" +
            "  <DeviceID>1234567890</DeviceID>\n" +
            "  <Key algorithm=\"ecdsa\">\n" +
            "    <PrivateKeyFormat>$EC_PKCS8_BASE64</PrivateKeyFormat>\n" +
            "    <CertificateFormat>\n" +
            EC_CERT + "\n" +
            "    </CertificateFormat>\n" +
            "  </Key>\n" +
            "</KeyBox>\n"
        val report = KeyboxValidator.validate(xml)
        assertTrue(report.problems.toString(), report.ok)
        assertEquals(listOf("ecdsa"), report.algorithms)
    }

    @Test
    fun a_key_from_a_different_certificate_is_rejected() {
        // RSA key, EC leaf: both parse, the probe signature cannot verify.
        val report = KeyboxValidator.validate(attestation(RSA_PEM, EC_CERT, "rsa"))
        assertFalse(report.ok)
        assertTrue(report.problems.toString(), report.problems.any { it.contains("could not be checked") || it.contains("does not match") })
    }

    @Test
    fun a_file_without_keys_is_not_a_keybox() {
        val report = KeyboxValidator.validate("""<?xml version="1.0"?><KeyBox><DeviceID>x</DeviceID></KeyBox>""")
        assertFalse(report.ok)
        assertEquals(0, report.keys)
    }

    /**
     * The document Tricky Store and OhMyKeymint read. Built by concatenation on
     * purpose: a raw string with an interpolated PEM body has no common indent to
     * strip, which leaves `<?xml` off the first byte and the parser rightly
     * refuses a processing instruction named `xml`.
     */
    private fun attestation(key: String, certificate: String, algorithm: String) =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<AndroidAttestation>\n" +
            "  <NumberOfKeyboxes>1</NumberOfKeyboxes>\n" +
            "  <Keybox DeviceID=\"9307822e6c6f88cd2f1ab20c37afeb1\">\n" +
            "    <Key algorithm=\"$algorithm\">\n" +
            "      <PrivateKey format=\"pem\">\n" +
            key + "\n" +
            "      </PrivateKey>\n" +
            "      <CertificateChain>\n" +
            "        <NumberOfCertificates>1</NumberOfCertificates>\n" +
            "        <Certificate format=\"pem\">\n" +
            certificate + "\n" +
            "        </Certificate>\n" +
            "      </CertificateChain>\n" +
            "    </Key>\n" +
            "  </Keybox>\n" +
            "</AndroidAttestation>\n"

    private companion object {
        val RSA_PEM = """
-----BEGIN RSA PRIVATE KEY-----
MIIEpAIBAAKCAQEAvt1NguXje4r7IYHcLFrdN65sL6hyeWO8U+ThsBNHi5+EvSyr
jPx9Ef6FAUE6mZsWC59z0xhnencYhPIgsI63eFs7QVjU51QrJJRxfwMooQJ/8qX3
h7SM8WntF/WuyU9H3ofOTD+j1BKwKIabgTvu5bQdAedkz1j5HvoH1A5aB/3hVoNY
rU050tnZJ7inRnQs4/clzYSC7R+uAPuj2sK7a4K+/RW3rNZqm9r5gjBryMS9iCnR
a9GWtO6BfgXz5bePKygYf/V5LGtCkBCbm8R/vVUHDQyj8bRsCCPYvRk6tsrV+/k6
9voOzdnVUbqDRyZ2GFL6n+YvoE9m0rWfNdYFbwIDAQABAoIBACyornbG4KPrIJi2
AHT2a9WX/+Nk2Cg0IIBGyVIAKNjwIch718Yc3AzmT2u8PgBsC8v7asgFaUz76eZN
mz2En0RPoH1JUkOwa4nbG/VaoVqPMa3ujI0Zv3LLVLkq+NNMtCXLBAfOSkCYgNRy
rpceFWd07eagpHNpv5yyZzuEgidlJiXsEgfq0/eFAwAJg18DTdAke+qcP9KNOZUl
xHQhVMxZnpCfl2iHBNiXPx1bhGUmO6kOPREyA5K+uys7q0nDxRzJtdss5yf+OtAg
EDrKOQLQVpd8A3xjYtCmphHmBaaNWULpxN7xeCjGfvWttuTHiWbLjFH2vYCcd4ho
J/fjQs0CgYEA4yMYMWggcLRySvLQ6W/zM9niWufygkumuKlsaJcCEPvMbUyhFIII
sNzjlE5dUe4LJODd9wHLBb4rBJ3SWVOgniP3mSqOtQXP5W+QHGlDkXT8MKnYBRt9
iTDsS7tm321cqknXLVNxZln8ETMlvIuJWbymbz83B9y1+rBFvnr51o0CgYEA1x48
89XEcHc+eGUGzZBGpUJvvhlUF6wdR2fH1QWJRmaOg0R9jThvkCIlaxXhi7c0ntE3
s3V8KDGqJ89mwUk53CAxNn1Ufzz2aw1wY6MmV5CravQrYW+88mp6jvFATt+SQBeN
BrC94udlq888+rX/SZPgYOpR7RX2KEP/d+Ny2usCgYBZSDU9ToHZ64Q1o8asy92c
VxwbwarYvqX1VluPrTQZuvB7UjDLH+YMp3cpl7gk+V4WC/IUIvdL9ZlxQhwqEq5D
Gz47Tbg0vekfdb/++v2dUo/DDTAlqc2pvLpVdn+UeaeAJHBZl8AujFaB6EoAGBVQ
WdBOUFnwVDiQJvPzUOGeDQKBgQC5UTldLcjewjs06INlz2ass4EkGRnSktleTE9g
ejZ6SZt4BibK49VoK6JkkCMPg7J3JvF/TjS5Q5+8T/XLiVOpCKqcsHd8bX4zVw59
J22+fcjOiK5ecC4sAAK45ahqyjtpr2A0ZUoQERwLWKrFqMfWEOh5VSNixUqcAYgx
NeYaJQKBgQDFJgeu7V7bZElKJJf7RTSBB29e4Q/c7WZi5ASsI2Hr3rxcNksAbtAL
yo0iVoLabm+xk+V52EB7/+9EN5xK++unxM0AvSlGUdQMg/SqLDLj3H1INrJlS32/
wogYigucEQilBIGcGJG59y5iRd9erqmkYSae0ikO/LSmTeqVGD/LgA==
-----END RSA PRIVATE KEY-----
""".trim()

        val RSA_CERT = """
-----BEGIN CERTIFICATE-----
MIIDFzCCAf+gAwIBAgIUcrL9MikFaAXIYXjrQ6BhSnB1jYswDQYJKoZIhvcNAQEL
BQAwGzEZMBcGA1UEAwwQY2xhdWRzdSB0ZXN0IHJzYTAeFw0yNjExMjExNjI3MjVa
Fw0zNjExMTgxNjI3MjVaMBsxGTAXBgNVBAMMEGNsYXVkc3UgdGVzdCByc2EwggEi
MA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQC+3U2C5eN7ivshgdwsWt03rmwv
qHJ5Y7xT5OGwE0eLn4S9LKuM/H0R/oUBQTqZmxYLn3PTGGd6dxiE8iCwjrd4WztB
WNTnVCsklHF/AyihAn/ypfeHtIzxae0X9a7JT0feh85MP6PUErAohpuBO+7ltB0B
52TPWPke+gfUDloH/eFWg1itTTnS2dknuKdGdCzj9yXNhILtH64A+6Pawrtrgr79
Fbes1mqb2vmCMGvIxL2IKdFr0Za07oF+BfPlt48rKBh/9Xksa0KQEJubxH+9VQcN
DKPxtGwII9i9GTq2ytX7+Tr2+g7N2dVRuoNHJnYYUvqf5i+gT2bStZ811gVvAgMB
AAGjUzBRMB0GA1UdDgQWBBRk0tEOuqFxH7zvdTez8VQwVHziOTAfBgNVHSMEGDAW
gBRk0tEOuqFxH7zvdTez8VQwVHziOTAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3
DQEBCwUAA4IBAQBYEL1hgVTO88hsRU6bTD92sMUYoVl80PiBkStMfBDEgpdVA7Az
Plf8M2duCL13cv3fxRy+oRD9F9k78SNpd03EtfuoodqtGsRrmHgsvp8/odc37pSK
DdIdWcXhSs3YnYG4OzeJz2+D65qsoIzGZNdnr0I+4jgCftHLLdtjQsiw2gVFB04m
Lae6mI4POohSkr+VBBwdmpUeVG90vmUxz2cgGLuTi4MDLLsCMiwzW+phn6dvIMeO
Oat9NXSv+gSoXylXWCW+WgWMNo1zE+6Ca8Akv7z03M0atK79+CXbiYyHThqjxO3Z
D5k7WssnCEN7FhJpiNfL0sv3/YnDL0yYnXnZ
-----END CERTIFICATE-----
""".trim()

        val EC_PEM = """
-----BEGIN EC PRIVATE KEY-----
MHcCAQEEICubipj2s6Mwok4U8q3I9G9MgqD9QwvJiLCSmWwocuhUoAoGCCqGSM49
AwEHoUQDQgAEhjDwjyFpik8/6JX1a+cgUrGg+EzZGgfw/u2WAeKXrD2rpcK3GEv0
+i8okmfCMtNfFdfmJVPvcBkAeESN0o246A==
-----END EC PRIVATE KEY-----
""".trim()

        val EC_CERT = """
-----BEGIN CERTIFICATE-----
MIIBiDCCAS+gAwIBAgIUY/jORktR3tnL/8yU6uM3+KPSpYwwCgYIKoZIzj0EAwIw
GjEYMBYGA1UEAwwPY2xhdWRzdSB0ZXN0IGVjMB4XDTI2MTEyMTE2MjcyNVoXDTM2
MTExODE2MjcyNVowGjEYMBYGA1UEAwwPY2xhdWRzdSB0ZXN0IGVjMFkwEwYHKoZI
zj0CAQYIKoZIzj0DAQcDQgAEhjDwjyFpik8/6JX1a+cgUrGg+EzZGgfw/u2WAeKX
rD2rpcK3GEv0+i8okmfCMtNfFdfmJVPvcBkAeESN0o246KNTMFEwHQYDVR0OBBYE
FE9cBmcVAqTRFzYKgAVEud6eErTOMB8GA1UdIwQYMBaAFE9cBmcVAqTRFzYKgAVE
ud6eErTOMA8GA1UdEwEB/wQFMAMBAf8wCgYIKoZIzj0EAwIDRwAwRAIgdJow36Rs
yIVeYugNJnORpLs1cWLZE5xHz5daFErWSUACIG/n8N2PMIGvy6nu+/1OTqikrlpI
/FIL8aBP4AlvQNKr
-----END CERTIFICATE-----
""".trim()

        const val EC_PKCS8_BASE64 =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgK5uKmPazozCiThTyrcj0b0yCoP1DC8mIsJKZbChy6FShRANCAASGMPCPIWmKTz/olfVr5yBSsaD4TNkaB/D+7ZYB4pesPaulwrcYS/T6LyiSZ8Iy018V1+YlU+9wGQB4RI3Sjbjo"
    }
}
