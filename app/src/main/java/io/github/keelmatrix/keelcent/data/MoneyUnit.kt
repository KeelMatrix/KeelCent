package io.github.keelmatrix.keelcent.data

import java.io.Serializable
import java.math.BigDecimal

/** Monetary entries with a defined minor unit from SIX ISO 4217 List One, 2026-09-17.
 * Persist precision with each amount. Never use the handset's potentially older currency list as a gate.
 */
class MoneyUnit private constructor(val name: String, val scale: Int) : Serializable {
    private val pattern = Regex("-?[0-9]{1,12}" + if (scale == 0) "" else "([.,][0-9]{1,$scale})?")
    internal val maximum = BigDecimal.TEN.pow(12 + scale).longValueExact() - 1

    fun parse(text: String, signed: Boolean = false): Long? {
        val raw = text.trim()
        if (!pattern.matches(raw) || !signed && raw.startsWith('-')) return null
        return BigDecimal(raw.replace(',', '.')).movePointRight(scale).longValueExact()
    }

    fun decimal(amount: Long): String = BigDecimal.valueOf(amount, scale).toPlainString()
    override fun equals(other: Any?) = other is MoneyUnit && name == other.name && scale == other.scale
    override fun hashCode() = name.hashCode() * 31 + scale
    override fun toString() = name

    companion object {
        private val registry = buildList<MoneyUnit> {
            fun codes(scale: Int, names: String) = names.split(' ').forEach { add(MoneyUnit(it, scale)) }
            codes(0, "BIF CLP DJF GNF ISK JPY KMF KRW PYG RWF UGX UYI VND VUV XAF XOF XPF")
            codes(2, "AED AFN ALL AMD AOA ARS AUD AWG AZN BAM BBD BDT BMD BND BOB BOV BRL BSD BTN BWP BYN BZD")
            codes(2, "CAD CDF CHE CHF CHW CNY COP COU CRC CUP CVE CZK DKK DOP DZD EGP ERN ETB EUR FJD FKP GBP")
            codes(2, "GEL GHS GIP GMD GTQ GYD HKD HNL HTG HUF IDR ILS INR IRR JMD KES KGS KHR KPW KYD KZT LAK")
            codes(2, "LBP LKR LRD LSL MAD MDL MGA MKD MMK MNT MOP MRU MUR MVR MWK MXN MXV MYR MZN NAD NGN NIO")
            codes(2, "NOK NPR NZD PAB PEN PGK PHP PKR PLN QAR RON RSD RUB SAR SBD SCR SDG SEK SGD SHP SLE SOS")
            codes(2, "SRD SSP STN SVC SYP SZL THB TJS TMT TOP TRY TTD TWD TZS UAH USD USN UYU UZS VED VES WST")
            codes(2, "XAD XCD XCG YER ZAR ZMW ZWG")
            codes(3, "BHD IQD JOD KWD LYD OMR TND")
            codes(4, "CLF UYW")
        }.associateBy { it.name }

        val entries = registry.values.sortedBy { it.name }
        fun valueOf(name: String) = requireNotNull(registry[name]) { "Unsupported monetary code" }

        fun valueOf(name: String, scale: Int): MoneyUnit {
            val current = valueOf(name)
            require(scale in 0..4)
            return if (current.scale == scale) current else MoneyUnit(name, scale)
        }

        val USD = valueOf("USD")
        val KZT = valueOf("KZT")
        val EUR = valueOf("EUR")
        val RUB = valueOf("RUB")
        val GBP = valueOf("GBP")
        val CNY = valueOf("CNY")
        val JPY = valueOf("JPY")
        val CHF = valueOf("CHF")
        val CAD = valueOf("CAD")
        val AUD = valueOf("AUD")
        val TRY = valueOf("TRY")
        val AED = valueOf("AED")
        val KWD = valueOf("KWD")
    }
}
