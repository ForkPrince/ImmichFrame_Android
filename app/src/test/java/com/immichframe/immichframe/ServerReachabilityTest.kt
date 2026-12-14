package com.immichframe.immichframe

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

class ServerReachabilityTest {

    @Test
    fun isServerReachable_trueOnlyWhileServerAnswers() {
        val serverSocket = ServerSocket(0)
        val serverThread = Thread {
            try {
                while (!serverSocket.isClosed) {
                    serverSocket.accept().use { socket ->
                        socket.getInputStream().read(ByteArray(1024))
                        socket.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray()
                        )
                    }
                }
            } catch (_: Exception) {
                // Socket closed - stop serving
            }
        }
        serverThread.isDaemon = true
        serverThread.start()
        val url = "http://127.0.0.1:${serverSocket.localPort}/"

        try {
            assertTrue(Helpers.isServerReachable(url))
        } finally {
            serverSocket.close()
        }

        assertFalse(Helpers.isServerReachable(url))
    }
}
