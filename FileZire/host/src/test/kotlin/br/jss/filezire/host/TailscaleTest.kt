package br.jss.filezire.host

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TailscaleTest {
    private val status = """
        {"Version":"1.80.2","BackendState":"Running","AuthURL":"",
         "Self":{"ID":"n1","HostName":"PC-JULIO","DNSName":"pc-julio.tail1234.ts.net.","Online":true},
         "MagicDNSSuffix":"tail1234.ts.net"}
    """.trimIndent()

    @Test
    fun `reads backend state and public name`() {
        val s = TailscaleCli.parseStatus(status)
        assertTrue(s.loggedIn)
        assertEquals("pc-julio.tail1234.ts.net", s.dnsName)
        assertEquals("https://pc-julio.tail1234.ts.net", s.publicUrl)
        assertFalse(TailscaleCli.parseStatus("""{"BackendState":"NeedsLogin","Self":{"DNSName":""}}""").loggedIn)
    }

    @Test
    fun `reads funnel target only when funnel is allowed`() {
        val funnel = """
            {"TCP":{"443":{"HTTPS":true}},
             "Web":{"pc-julio.tail1234.ts.net:443":{"Handlers":{"/":{"Proxy":"http://127.0.0.1:18080"}}}},
             "AllowFunnel":{"pc-julio.tail1234.ts.net:443":true}}
        """.trimIndent()
        val target = TailscaleCli.parseFunnelTarget(funnel, "pc-julio.tail1234.ts.net")
        assertEquals("http://127.0.0.1:18080", target)
        assertTrue(TailscaleStatus(true, "Running", "x", target).publishes(18080))
        assertFalse(TailscaleStatus(true, "Running", "x", target).publishes(18081))
        assertNull(TailscaleCli.parseFunnelTarget(funnel.replace("true}}", "false}}"), "pc-julio.tail1234.ts.net"))
        assertNull(TailscaleCli.parseFunnelTarget("{}", "pc-julio.tail1234.ts.net"))
    }

    @Test
    fun `finds the approval link printed by the CLI`() {
        val out = "Funnel is not enabled on your tailnet.\nTo enable, visit:\n\n         https://login.tailscale.com/f/funnel?node=nXyZ123\n"
        assertEquals("https://login.tailscale.com/f/funnel?node=nXyZ123", TailscaleCli.approvalUrl(out))
        assertNull(TailscaleCli.approvalUrl("Available on the internet:\nhttps://pc-julio.tail1234.ts.net/"))
    }

    @Test
    fun `accepts only DNS-safe machine names`() {
        listOf("filezire", "filezire-2", "a", "pc01").forEach { assertTrue(isValidHostname(it), it) }
        listOf("", "-filezire", "filezire-", "FileZire", "file zire", "file.zire", "a".repeat(64)).forEach { assertFalse(isValidHostname(it), it) }
        assertEquals("pc-julio", TailscaleStatus(true, "Running", "pc-julio.tail1234.ts.net").machineName)
    }
}
