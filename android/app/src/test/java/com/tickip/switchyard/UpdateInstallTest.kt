package com.tickip.switchyard

import com.tickip.switchyard.UpdateInstall.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateInstallTest {
    private val pkg = "com.tickip.switchyard"
    private val key = setOf("ac0135ec1d7dbd7efe2ddc814335e7c341022e018b97f010cad79904da5dbaed")
    private val otherKey = setOf("0000000000000000000000000000000000000000000000000000000000000000")

    private fun verdict(apkPackage: String? = pkg, apkCode: Long = 5, apkCerts: Set<String> = key, installedCerts: Set<String> = key) =
        UpdateInstall.verdict(pkg, installedCode = 4, installedCerts = installedCerts, apkPackage = apkPackage, apkCode = apkCode, apkCerts = apkCerts)

    @Test fun sha256OfCertificateBytes() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", UpdateInstall.sha256Hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdateInstall.sha256Hex("abc".toByteArray()))
    }

    @Test fun signersMustMatchExactly() {
        assertTrue(UpdateInstall.sameSigners(key, key))
        assertFalse(UpdateInstall.sameSigners(key, otherKey))
        assertFalse(UpdateInstall.sameSigners(key, key + otherKey))
        assertFalse(UpdateInstall.sameSigners(key, emptySet()))
        // Unknown installed signer: never matches, not even another empty set.
        assertFalse(UpdateInstall.sameSigners(emptySet(), emptySet()))
    }

    @Test fun acceptsANewerBuildOfThisAppWithTheSameKey() {
        assertEquals(Verdict.OK, verdict())
        assertEquals(Verdict.OK, verdict(apkCode = 50))
    }

    @Test fun rejectsEverythingElse() {
        assertEquals(Verdict.UNREADABLE, verdict(apkPackage = null))
        assertEquals(Verdict.WRONG_PACKAGE, verdict(apkPackage = "com.example.other"))
        assertEquals(Verdict.NOT_NEWER, verdict(apkCode = 4))
        assertEquals(Verdict.NOT_NEWER, verdict(apkCode = 3))
        assertEquals(Verdict.WRONG_SIGNER, verdict(apkCerts = otherKey))
        assertEquals(Verdict.WRONG_SIGNER, verdict(apkCerts = emptySet()))
        assertEquals(Verdict.WRONG_SIGNER, verdict(installedCerts = emptySet(), apkCerts = emptySet()))
    }

    @Test fun progressPercent() {
        assertEquals(-1, UpdateInstall.percent(10, -1))
        assertEquals(-1, UpdateInstall.percent(10, 0))
        assertEquals(0, UpdateInstall.percent(0, 200))
        assertEquals(45, UpdateInstall.percent(90, 200))
        assertEquals(100, UpdateInstall.percent(200, 200))
        assertEquals(100, UpdateInstall.percent(300, 200))
    }
}
