package dev.arc.launcher.unit

import dev.arc.launcher.data.ai.AiError
import dev.arc.launcher.data.ai.AiSettings
import dev.arc.launcher.data.ai.SecureStore
import dev.arc.launcher.data.voice.CloudVoice
import dev.arc.launcher.data.voice.VoskModelStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Cloud voice address rules, the speech-model download check, and what backups may contain. */
class NetworkHardeningTest {

    // ---- Cloud voice: same address rule as the AI providers ----

    private fun rejected(url: String, key: String): AiError? =
        try { CloudVoice.requireSafeBaseUrl(url, key); null } catch (e: AiError) { e }

    @Test fun cloudVoiceSendsItsKeyOnlyOverHttps() {
        assertEquals(null, rejected(CloudVoice.OPENCODE_ZEN, "oc-key"))
        assertEquals(null, rejected("https://speech.example.com/v1", "oc-key"))
        assertTrue(rejected("http://speech.example.com/v1", "oc-key") is AiError.Insecure)
        // Even on the local network, a key never travels in cleartext.
        assertTrue(rejected("http://192.168.1.20:8880/v1", "oc-key") is AiError.Insecure)
        assertTrue(rejected("http://localhost:8880/v1", "oc-key") is AiError.Insecure)
        // A keyless server on the user's own network may use http.
        assertEquals(null, rejected("http://192.168.1.20:8880/v1", ""))
        assertEquals(null, rejected("http://127.0.0.1:8880/v1", ""))
        assertTrue(rejected("ftp://speech.example.com", "") is AiError.Insecure)
        assertTrue(rejected("not a url", "k") is AiError.Unreachable)
    }

    @Test fun insecureAddressReadsAsPlainWords() {
        val why = CloudVoice.explain(AiError.Insecure())
        assertTrue(why, why.startsWith("Plain http://"))
        assertFalse("no double full stop in the settings line", why.endsWith("."))
        assertTrue(CloudVoice.explain(CloudVoice.HttpError(301)).contains("redirects"))
    }

    // ---- Vosk model download ----

    @Test fun downloadIsHashedWhileCopied() {
        val data = "hello vosk".toByteArray()
        val out = ByteArrayOutputStream()
        var progress = 0L
        val sha = VoskModelStore.copyVerified(ByteArrayInputStream(data), out, limit = 100) { progress = it }
        assertEquals("expected SHA-256 of the input", sha256Hex(data), sha)
        assertEquals(data.size.toLong(), progress)
        assertTrue(data.contentEquals(out.toByteArray()))
    }

    @Test fun downloadStopsOnceItIsLargerThanTheModel() {
        val out = ByteArrayOutputStream()
        try {
            VoskModelStore.copyVerified(ByteArrayInputStream(ByteArray(200_000)), out, limit = 100_000)
            fail("an oversized download must stop")
        } catch (e: IllegalStateException) {
            assertTrue(out.size() <= 100_000)
        }
    }

    @Test fun pinnedModelHashLooksLikeASha256() {
        assertTrue(Regex("[0-9a-f]{64}").matches(VoskModelStore.MODEL_SHA256))
        assertEquals(41_205_931L, VoskModelStore.MODEL_BYTES)
    }

    private fun sha256Hex(b: ByteArray) =
        java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    // ---- Backup rules: personal data stays on the phone ----

    private fun xml(name: String) = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(listOf(File("src/main/res/xml/$name"), File("app/src/main/res/xml/$name")).first { it.exists() })

    private fun excludes(root: Element, section: String?): Set<String> {
        val scope = if (section == null) root else root.getElementsByTagName(section).item(0) as Element
        val nodes = scope.getElementsByTagName("exclude")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .filter { it.getAttribute("domain") == "sharedpref" }.map { it.getAttribute("path") }.toSet()
    }

    private val neverLeaves = setOf("${SecureStore.FILE}.xml", "${AiSettings.FILE}.xml", "arc_agent.xml", "arc_voice.xml")
    private val notInCloud = neverLeaves + setOf("arc_predict.xml", "arc_wellbeing.xml", "arc_focus.xml", "arc_prefs.xml")

    @Test fun cloudBackupLeavesOutKeysMemoryAndPersonalData() {
        val rules = xml("data_extraction_rules.xml").documentElement
        assertTrue(excludes(rules, "cloud-backup").containsAll(notInCloud))
        assertTrue(excludes(rules, "device-transfer").containsAll(neverLeaves))
        // Android 11 and lower: one rule set for cloud and transfer, so it must be the strict one.
        assertTrue(excludes(xml("backup_rules.xml").documentElement, null).containsAll(notInCloud))
    }

    @Test fun knownEndpointsArePinnedToHttps() {
        val cfg = xml("network_security_config.xml").documentElement
        val domainConfig = cfg.getElementsByTagName("domain-config").item(0) as Element
        assertEquals("false", domainConfig.getAttribute("cleartextTrafficPermitted"))
        val domains = domainConfig.getElementsByTagName("domain").let { n -> (0 until n.length).map { n.item(it).textContent.trim() } }
        assertTrue(domains.containsAll(listOf("anthropic.com", "openai.com", "googleapis.com", "opencode.ai", "alphacephei.com")))
    }
}
