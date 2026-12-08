package br.jss.filezire.shared

/**
 * Número de versão no formato SemVer estendido: 1 a 4 componentes numéricos,
 * prefixo opcional "v", pré-release opcional ("-rc.1") e build metadata ignorado ("+build").
 *
 * Números que não seguem o formato não são comparáveis: [compare] retorna null e
 * quem ordena deve usar outro critério (ex.: data de publicação).
 */
class SemVer private constructor(
    private val numbers: List<Long>,
    private val preRelease: List<String>,
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        val size = maxOf(numbers.size, other.numbers.size)
        for (i in 0 until size) {
            val c = numbers.getOrElse(i) { 0L }.compareTo(other.numbers.getOrElse(i) { 0L })
            if (c != 0) return c
        }
        return comparePreRelease(preRelease, other.preRelease)
    }

    override fun equals(other: Any?): Boolean = other is SemVer && compareTo(other) == 0

    override fun hashCode(): Int = numbers.dropLastWhile { it == 0L }.hashCode() * 31 + preRelease.hashCode()

    companion object {
        private val PATTERN = Regex(
            """^[vV]?(\d+(?:\.\d+){0,3})(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?$"""
        )

        fun parse(text: String): SemVer? {
            val match = PATTERN.matchEntire(text.trim()) ?: return null
            val numbers = match.groupValues[1].split('.').map { it.toLongOrNull() ?: return null }
            val pre = match.groupValues[2].takeIf { it.isNotEmpty() }?.split('.') ?: emptyList()
            return SemVer(numbers, pre)
        }

        /** Compara dois números de versão; null se algum não for SemVer. */
        fun compare(a: String, b: String): Int? {
            val va = parse(a) ?: return null
            val vb = parse(b) ?: return null
            return va.compareTo(vb)
        }

        private fun comparePreRelease(a: List<String>, b: List<String>): Int {
            if (a.isEmpty() && b.isEmpty()) return 0
            if (a.isEmpty()) return 1   // release > pré-release
            if (b.isEmpty()) return -1
            for (i in 0 until minOf(a.size, b.size)) {
                val c = compareIdentifier(a[i], b[i])
                if (c != 0) return c
            }
            return a.size.compareTo(b.size)
        }

        private fun compareIdentifier(a: String, b: String): Int {
            val na = a.toLongOrNull()
            val nb = b.toLongOrNull()
            return when {
                na != null && nb != null -> na.compareTo(nb)
                na != null -> -1        // numérico < alfanumérico
                nb != null -> 1
                else -> a.compareTo(b)
            }
        }
    }
}
