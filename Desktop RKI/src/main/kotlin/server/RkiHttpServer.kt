package server

import java.net.InetAddress
import java.net.InetSocketAddress
import com.sun.net.httpserver.HttpServer
import log.LogStore

object RkiHttpServer {

    private const val PORT = 8443
    private const val PATH = "/rki/request"

    val endpoint: String
        get() = "https://${getLocalIp()}:$PORT$PATH"

    fun start() {
        val server = HttpServer.create(InetSocketAddress(PORT), 0)
        server.createContext(PATH, RkiController())
        server.executor = null
        server.start()

        LogStore.add("Servidor iniciado em $endpoint")
    }

    private fun getLocalIp(): String {
        return InetAddress.getLocalHost().hostAddress
    }
}
