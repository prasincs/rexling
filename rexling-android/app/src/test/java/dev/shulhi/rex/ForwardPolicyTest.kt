package dev.shulhi.rex

import org.junit.Assert.*
import org.junit.Test

class ForwardPolicyTest {
    @Test fun loopbackLinksPreservePathsQueriesAndFragmentsWithoutDoubleEncoding() {
        val link=ForwardLink.parse("http://localhost:5173/a%2Fb?q=hello%20world#section")!!
        assertEquals("127.0.0.1",link.host);assertEquals(5173,link.port)
        assertEquals("http://127.0.0.1:45173/a%2Fb?q=hello%20world#section",link.forwarded("127.0.0.1:45173"))
        assertEquals(443,ForwardLink.parse("https://127.0.0.1")!!.port)
        assertEquals("::1",ForwardLink.parse("http://[::1]:8080/")!!.host)
    }
    private val endpoint="ssh://user@rex.example:2222/socket"
    private fun route(url: String)=ForwardLink.parse(url)!!.tapRoute(endpoint,false)

    @Test fun localAndBindAddressesUseTheServerLoopback() {
        for(name in listOf("localhost","127.0.0.1","0.0.0.0","[::1]","[::]")) {
            val link=ForwardLink.parse("http://$name:8000")!!
            assertEquals(LinkRoute.FORWARD,link.tapRoute(endpoint,false))
            assertEquals(if(':' in name) "::1" else "127.0.0.1",link.host)
        }
    }

    @Test fun nonstandardPortsOnTheExactServerHostUseLocalhost() {
        val link=ForwardLink.parse("http://REX.example:5173/p?q=%2f#dir")!!
        assertEquals(LinkRoute.SERVER_LOCAL,link.tapRoute(endpoint,false))
        assertEquals("127.0.0.1",link.serverLocal().host)
        assertEquals("http://127.0.0.1:41234/p?q=%2f#dir",link.serverLocal().forwarded("127.0.0.1:41234"))
        assertEquals(LinkRoute.ASK,route("http://rex.example.evil.test:5173"))
        assertEquals(LinkRoute.ASK,route("http://localhost.evil.test:3000"))
        assertEquals(LinkRoute.SERVER_LOCAL,ForwardLink.parse("http://[fd00::1]:8000")!!.tapRoute("https://[fd00::1]",false))
    }

    @Test fun otherTargetsAskOnceAndKeepTheLinkHost() {
        for(host in listOf("worker","worker.lan","192.168.1.1","[fd00::123]")) {
            val link=ForwardLink.parse("https://$host:8443/path%2Fname?token=a%2Bb#part")!!
            assertEquals(LinkRoute.ASK,link.tapRoute(endpoint,false))
            assertEquals(host.removeSurrounding("[","]"),link.host)
            assertEquals(LinkRoute.FORWARD,link.tapRoute(endpoint,true))
            assertEquals("https://127.0.0.1:4321/path%2Fname?token=a%2Bb#part",link.forwarded("127.0.0.1:4321"))
        }
    }

    @Test fun standardWebLinksOpenDirectlyUnlessAlreadyForwarded() {
        for(url in listOf("https://example.com","http://example.com:80","https://rex.example:443","http://worker")) {
            assertEquals(LinkRoute.BROWSER,route(url))
            assertEquals(LinkRoute.FORWARD,ForwardLink.parse(url)!!.tapRoute(endpoint,true))
        }
    }

    @Test fun onlyRunningForwardsOnTheSameServerHostAndPortOverrideTheBrowser() {
        val link=ForwardLink.parse("https://worker/path")!!
        val entry=PortForward("test","server","WORKER",443,"active","127.0.0.1:42000",endpoint=endpoint)
        PortForwards.items.add(entry)
        try {
            assertEquals(LinkRoute.BROWSER,PortForwards.tapRoute("ssh://user@another",link))
            assertEquals(LinkRoute.BROWSER,PortForwards.tapRoute(endpoint,ForwardLink.parse("https://other/path")!!))
            assertEquals(LinkRoute.BROWSER,PortForwards.tapRoute(endpoint,ForwardLink.parse("http://worker/path")!!))
            assertEquals(LinkRoute.FORWARD,PortForwards.tapRoute(endpoint,link))
            PortForwards.update(entry.copy(phase="stopped"))
            assertEquals(LinkRoute.BROWSER,PortForwards.tapRoute(endpoint,link))
        } finally {PortForwards.items.removeAll {it.id==entry.id}}
    }

    @Test fun unsafeOrInvalidTargetsAreExcluded() {
        for(url in listOf("file://localhost/a","ftp://worker:21","http://user:secret@worker:3000/","http://:3000","http://localhost:0/","http://localhost:65536/")) assertNull(url,ForwardLink.parse(url))
    }

    @Test fun unknownConflictPolicyAsks() {
        assertEquals(PortConflictPolicy.ASK,PortConflictPolicy.decode(null))
        assertEquals(PortConflictPolicy.ASK,PortConflictPolicy.decode("unknown"))
    }
}
