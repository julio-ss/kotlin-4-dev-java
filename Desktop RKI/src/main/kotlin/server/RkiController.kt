package server

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import crypto.CryptoService
import crypto.TerminalRegistry
import log.LogStore
import org.json.JSONObject
import java.nio.charset.StandardCharsets

class RkiController : HttpHandler {

    override fun handle(exchange: HttpExchange) {

        val clientIp = exchange.remoteAddress.address.hostAddress

        try {
            LogStore.add("Conexão recebida de $clientIp")

            if (exchange.requestMethod != "POST") {
                LogStore.add("Método inválido de $clientIp")
                exchange.sendResponseHeaders(405, -1)
                return
            }

            val body = exchange.requestBody.readBytes()
                .toString(StandardCharsets.UTF_8)

            val json = JSONObject(body)

            val terminalId = json.getString("terminalId")
            val serial = json.getString("serialNumber")

            LogStore.add("Request RKI | terminal=$terminalId | serial=$serial")

            if (!TerminalRegistry.isAuthorized(terminalId)) {
                LogStore.add("Terminal NÃO autorizado: $terminalId")
                exchange.sendResponseHeaders(403, -1)
                return
            }

            val response = CryptoService.generateKeys(terminalId)
            val responseBytes = response.toString().toByteArray()

            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, responseBytes.size.toLong())

            exchange.responseBody.use { it.write(responseBytes) }

            LogStore.add("Resposta RKI enviada para $terminalId")

        } catch (e: Exception) {
            LogStore.add("Erro na conexão $clientIp | ${e.message}")
        }
    }
}
