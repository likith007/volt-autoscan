package com.volt.autoscan.obd

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class TcpAndFramingTest {

    // ---------------------------------------------------------------------------------------
    // PromptAccumulator
    // ---------------------------------------------------------------------------------------

    @Test fun promptAccumulatorFramesSplitRepliesAndPreservesTrailingBytes() {
        val acc = PromptAccumulator()
        acc.appendAscii("41 0C ")
        assertNull(acc.takeResponse())
        assertTrue(acc.size > 0)
        acc.appendAscii("1A F8\r\r")
        // Still no prompt.
        assertNull(acc.takeResponse())
        acc.appendAscii(">41 0D 32\r\r>tail")
        assertEquals("41 0C 1A F8\r\r", acc.takeResponse())
        assertEquals("41 0D 32\r\r", acc.takeResponse())
        assertNull(acc.takeResponse())
        // Trailing bytes without a prompt are retained until takeAll(), never silently discarded.
        assertEquals("tail", acc.takeAll())
        assertEquals("", acc.takeAll())
    }

    @Test fun promptAccumulatorHandlesEmptyPromptAndOffsetAppendAndClear() {
        val acc = PromptAccumulator()
        acc.appendAscii(">")
        assertEquals("", acc.takeResponse())
        val source = "xx41 00 BE 3F>rest".toByteArray(Charsets.US_ASCII)
        acc.append(source, offset = 2, length = 16)
        assertEquals("41 00 BE 3F", acc.takeResponse())
        assertEquals("rest", acc.takeAll())
        acc.appendAscii("partial")
        acc.clear()
        assertEquals(0, acc.size)
        assertNull(acc.takeResponse())
    }

    // ---------------------------------------------------------------------------------------
    // WifiEndpoint validation
    // ---------------------------------------------------------------------------------------

    @Test fun wifiEndpointAcceptsPrivateLoopbackAndLinkLocalNumericTargets() {
        for (host in listOf(
            "192.168.0.10", "10.0.0.1", "172.16.0.1", "172.31.255.254",
            "169.254.10.20", "127.0.0.1", "::1", "fc00::1", "fd12:3456::1", "fe80::1", "localhost",
        )) {
            val parsed = WifiEndpoint.parse(host, "35000", "5000").getOrThrow()
            val expectedHost = if (host == "localhost") "127.0.0.1" else host
            assertEquals(expectedHost, parsed.host)
            assertEquals(35000, parsed.port)
            assertEquals(5000, parsed.connectTimeoutMs)
            val target = parsed.toTarget()
            assertEquals(TransportKind.WIFI_TCP, target.kind)
            assertEquals("wifi:$expectedHost:35000", target.stableId)
        }
        // Boundary defaults and timeout range.
        val custom = WifiEndpoint.parse(" 192.168.1.2 ", "12345", "500").getOrThrow()
        assertEquals(12345, custom.port)
        assertEquals(500, custom.connectTimeoutMs)
        assertEquals(30000, WifiEndpoint.parse("192.168.1.2", "1", "30000").getOrThrow().connectTimeoutMs)
    }

    @Test fun wifiEndpointRejectsPublicHostnamesBroadcastAndMalformedInput() {
        for (host in listOf(
            "8.8.8.8", "172.15.0.1", "172.32.0.1", "224.0.0.1", "255.255.255.255",
            "0.0.0.0", "192.168.01.1", "example.com", "obd.local", "http://192.168.0.10",
            "192.168.0.10/24", "192.168.0. 10", "", "2001:4860:4860::8888", "::ffff:8.8.8.8",
        )) {
            assertTrue("expected reject for '$host'", WifiEndpoint.parse(host).isFailure)
        }
        assertFalse(WifiEndpoint.isAllowedLocalHost("ec2.amazonaws.com"))
        assertTrue(WifiEndpoint.parse("192.168.0.10", "0", "5000").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "65536", "5000").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "abc", "5000").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "35000", "499").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "35000", "30001").isFailure)
        assertTrue(WifiEndpoint.parse("192.168.0.10", "35000", "x").isFailure)
    }

    // ---------------------------------------------------------------------------------------
    // TcpObdTransport
    // ---------------------------------------------------------------------------------------

    private fun withServer(handler: (Socket) -> Unit, block: suspend (Int) -> Unit) {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val pool = Executors.newSingleThreadExecutor()
        val failure = AtomicReference<Throwable?>()
        val future = pool.submit {
            try {
                server.soTimeout = 5000
                server.accept().use(handler)
            } catch (e: Throwable) {
                failure.set(e)
            }
        }
        try {
            runBlocking { block(server.localPort) }
        } finally {
            runCatching { server.close() }
            pool.shutdown()
            runCatching { future.get(3, TimeUnit.SECONDS) }
        }
        val error = failure.get()
        if (error != null && error !is SocketException) throw AssertionError("loopback server failed", error)
    }

    @Test fun tcpRefusesNonLocalHostAndInvalidPortWithoutOpeningSocket() {
        var factoryCalls = 0
        val transport = TcpObdTransport(
            host = "8.8.8.8",
            port = 35000,
            socketFactory = { factoryCalls++; error("socket factory must not be invoked for public hosts") },
        )
        runBlocking {
            try {
                transport.open()
                fail("expected rejection")
            } catch (e: ObdException) {
                assertEquals(ObdErrorType.UNSUPPORTED_ADAPTER, e.error.type)
                assertEquals(ConnectionStage.TRANSPORT_CONNECTING, e.error.stage)
                assertNotNull(e.error.recovery)
            }
            val badPort = TcpObdTransport("127.0.0.1", 0, socketFactory = { factoryCalls++; error("not called") })
            try {
                badPort.open()
                fail("expected rejection")
            } catch (e: ObdException) {
                assertEquals(ObdErrorType.CONNECTION_FAILED, e.error.type)
            }
            assertFalse(transport.isOpen)
        }
        assertEquals(0, factoryCalls)
    }

    @Test fun tcpAccumulatesPartialReadsAndKeepsBackToBackReplies() = runBlocking {
        withServer({ socket ->
            val input = socket.getInputStream()
            val out = socket.getOutputStream()
            val cmd = ByteArray(32)
            val n = input.read(cmd)
            check(String(cmd, 0, n).trim() == "010C")
            out.write("41 0C".toByteArray()); out.flush()
            Thread.sleep(30)
            out.write(" 1A F8\r\r>".toByteArray()); out.flush()
            val n2 = input.read(cmd)
            check(String(cmd, 0, n2).trim() == "010D")
            // Two complete prompt-terminated replies arrive together.
            out.write("41 0D 32\r\r>41 0C 1A F8\r\r>".toByteArray()); out.flush()
        }, { port ->
            val transport = TcpObdTransport("127.0.0.1", port, connectTimeoutMs = 2000)
            try {
                transport.open()
                assertTrue(transport.isOpen)
                transport.write("010C\r".toByteArray(Charsets.US_ASCII))
                val first = transport.readUntilPrompt(2000)
                assertFalse(first.timedOut)
                assertFalse(first.eof)
                assertEquals("41 0C 1A F8\r\r", first.data)
                transport.write("010D\r".toByteArray(Charsets.US_ASCII))
                val second = transport.readUntilPrompt(2000)
                assertEquals("41 0D 32\r\r", second.data)
                // The trailing reply is preserved in the accumulator without another socket read.
                val third = transport.readUntilPrompt(200)
                assertEquals("41 0C 1A F8\r\r", third.data)
                assertFalse(third.timedOut)
            } finally {
                transport.close()
            }
        })
    }

    @Test fun tcpTimesOutPartialFrameButConnectionStaysUsableAndDrainClearsJunk() = runBlocking {
        withServer({ socket ->
            val input = socket.getInputStream()
            val out = socket.getOutputStream()
            val buf = ByteArray(32)
            // First command: send a partial frame, wait longer than the client's timeout, then stray junk.
            input.read(buf)
            out.write("41 0C".toByteArray()); out.flush()
            Thread.sleep(250)
            out.write("STRAY\r".toByteArray()); out.flush()
            // Second command after the client recovers and drains.
            input.read(buf)
            out.write("41 0D 32\r\r>".toByteArray()); out.flush()
        }, { port ->
            val transport = TcpObdTransport("127.0.0.1", port, connectTimeoutMs = 2000, pollTimeoutMs = 40)
            try {
                transport.open()
                transport.write("010C\r".toByteArray(Charsets.US_ASCII))
                val timedOut = transport.readUntilPrompt(80)
                assertTrue(timedOut.timedOut)
                assertFalse(timedOut.eof)
                assertEquals("41 0C", timedOut.data)
                assertTrue(transport.isOpen)
                // Wait for the server's stray bytes to arrive, then drain before the next command.
                Thread.sleep(250)
                transport.drain()
                transport.write("010D\r".toByteArray(Charsets.US_ASCII))
                val ok = transport.readUntilPrompt(1500)
                assertFalse(ok.timedOut)
                assertFalse(ok.eof)
                assertEquals("41 0D 32\r\r", ok.data)
            } finally {
                transport.close()
            }
        })
    }

    @Test fun tcpReportsEofWithPartialDataAndClosesSocket() = runBlocking {
        withServer({ socket ->
            socket.getInputStream().read(ByteArray(32))
            socket.getOutputStream().write("41 0C".toByteArray())
            socket.getOutputStream().flush()
            // Close without prompt.
        }, { port ->
            val transport = TcpObdTransport("127.0.0.1", port, connectTimeoutMs = 2000)
            transport.open()
            transport.write("010C\r".toByteArray(Charsets.US_ASCII))
            val result = transport.readUntilPrompt(1500)
            assertTrue(result.eof)
            assertEquals("41 0C", result.data)
            assertFalse(transport.isOpen)
            try {
                transport.write("010D\r".toByteArray(Charsets.US_ASCII))
                fail("expected disconnected error")
            } catch (e: ObdException) {
                assertEquals(ObdErrorType.DISCONNECTED, e.error.type)
                assertNotNull(e.error.recovery)
            }
        })
    }

    @Test fun tcpConnectionFailureIsTypedWithStageAndRecovery() = runBlocking {
        val probe = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val unusedPort = probe.localPort
        probe.close()
        val transport = TcpObdTransport("127.0.0.1", unusedPort, connectTimeoutMs = 400)
        try {
            transport.open()
            fail("expected connection failure")
        } catch (e: ObdException) {
            assertEquals(ObdErrorType.CONNECTION_FAILED, e.error.type)
            assertEquals(ConnectionStage.TRANSPORT_CONNECTING, e.error.stage)
            assertNotNull(e.error.recovery)
        }
        assertFalse(transport.isOpen)
    }
}
