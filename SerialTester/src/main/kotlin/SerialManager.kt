import com.fazecast.jSerialComm.SerialPort
import java.nio.charset.Charset

class SerialManager {

    private var serialPort: SerialPort? = null

    fun listPorts(): List<String> {
        return SerialPort.getCommPorts().map { it.systemPortName }
    }

    fun openPort(
        portName: String,
        baudRate: Int,
        dataBits: Int,
        stopBits: Int,
        parity: Int
    ): Boolean {

        val port = SerialPort.getCommPort(portName)

        port.setComPortParameters(baudRate, dataBits, stopBits, parity)
        port.setComPortTimeouts(
            SerialPort.TIMEOUT_NONBLOCKING,
            0,
            0
        )

        val opened = port.openPort()

        if (opened) {
            serialPort = port
        }

        return opened
    }

    fun closePort() {
        serialPort?.closePort()
        serialPort = null
    }

    fun isOpen(): Boolean {
        return serialPort?.isOpen == true
    }

    fun sendHex(hex: String) {

        val cleanHex = hex.replace(" ", "")
        val bytes = cleanHex.chunked(2)
            .map { it.toInt(16).toByte() }
            .toByteArray()

        serialPort?.writeBytes(bytes, bytes.size)
    }

    fun sendAscii(text: String) {
        val bytes = text.toByteArray(Charset.defaultCharset())
        serialPort?.writeBytes(bytes, bytes.size)
    }

    fun readAvailable(): ByteArray? {

        val port = serialPort ?: return null

        val available = port.bytesAvailable()
        if (available <= 0) return null

        val buffer = ByteArray(available)
        val read = port.readBytes(buffer, buffer.size)

        return if (read > 0) buffer else null
    }
}